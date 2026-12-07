package app.handler;

import app.config.AppConfig;
import app.db.SqliteNative;
import app.security.AuthMiddleware;
import app.security.ImageValidator;
import app.service.ActivityLogService;
import app.util.HttpUtil;
import app.util.JsonUtil;
import app.util.MultipartParser;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Handles public item browsing/filtering, user-owned item management,
 * and authenticated item report submission with safe image upload validation.
 */
public final class ItemHandler {
    private static final Set<String> VALID_TYPES = Set.of("Lost", "Found");
    private static final Set<String> VALID_STATUSES = Set.of("Open", "Claim Pending", "Approved", "Handed Over", "Closed", "Rejected");

    private final SqliteNative db;
    private final AppConfig config;
    private final AuthMiddleware auth;
    private final ActivityLogService logs;

    public ItemHandler(SqliteNative db, AppConfig config, AuthMiddleware auth, ActivityLogService logs) {
        this.db = db;
        this.config = config;
        this.auth = auth;
        this.logs = logs;
    }

    public void handle(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        if ("/api/items".equals(path)) {
            switch (method) {
                case "GET" -> listPublicItems(exchange);
                case "POST" -> createItem(exchange);
                default -> HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            return;
        }
        if ("/api/items/mine".equals(path)) {
            if ("GET".equals(method)) {
                listMyItems(exchange);
            } else {
                HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            return;
        }
        if (path.startsWith("/api/items/")) {
            String idPart = path.substring("/api/items/".length());
            long itemId;
            try {
                itemId = Long.parseLong(idPart);
            } catch (NumberFormatException e) {
                HttpUtil.sendError(exchange, 404, "Item not found");
                return;
            }
            switch (method) {
                case "GET" -> getPublicItem(exchange, itemId);
                case "PUT", "PATCH" -> updateItem(exchange, itemId);
                case "DELETE" -> deleteItem(exchange, itemId);
                default -> HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            return;
        }
        HttpUtil.sendError(exchange, 404, "Endpoint not found");
    }

    private void listPublicItems(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.authenticate(exchange);
        Map<String, String> q = HttpUtil.parseQueryParams(exchange.getRequestURI().getRawQuery());

        StringBuilder sql = new StringBuilder("""
                SELECT i.item_id, i.user_id, i.type, i.title, i.category, i.description,
                       i.date, i.location, i.status, u.role AS reporter_role,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id) AS claim_count
                FROM items i
                JOIN users u ON u.user_id = i.user_id
                WHERE i.status != 'Rejected'
                """);
        List<Object> params = new ArrayList<>();

        String keyword = trimOrNull(q.get("q"));
        if (keyword != null) {
            String like = "%" + keyword + "%";
            sql.append(" AND (i.title LIKE ? OR i.description LIKE ? OR i.location LIKE ? OR i.category LIKE ?)");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }

        String type = trimOrNull(q.get("type"));
        if (type != null && VALID_TYPES.contains(type)) {
            sql.append(" AND i.type = ?");
            params.add(type);
        }

        String category = trimOrNull(q.get("category"));
        if (category != null) {
            sql.append(" AND i.category = ?");
            params.add(category);
        }

        String location = trimOrNull(q.get("location"));
        if (location != null) {
            sql.append(" AND i.location LIKE ?");
            params.add("%" + location + "%");
        }

        String status = trimOrNull(q.get("status"));
        if (status != null && VALID_STATUSES.contains(status)) {
            sql.append(" AND i.status = ?");
            params.add(status);
        }

        String dateFrom = trimOrNull(q.get("dateFrom"));
        if (dateFrom != null) {
            sql.append(" AND i.date >= ?");
            params.add(dateFrom);
        }

        String dateTo = trimOrNull(q.get("dateTo"));
        if (dateTo != null) {
            sql.append(" AND i.date <= ?");
            params.add(dateTo);
        }

        sql.append(" ORDER BY i.date DESC, i.item_id DESC");

        List<Map<String, Object>> rows = db.query(sql.toString(), params.toArray());
        List<Map<String, Object>> sanitized = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            sanitized.add(toPublicItemMap(row, session));
        }

        Map<String, Object> stats = db.queryOne("""
                SELECT
                    COUNT(*) AS total,
                    SUM(CASE WHEN status = 'Open' THEN 1 ELSE 0 END) AS open_count,
                    SUM(CASE WHEN status = 'Claim Pending' THEN 1 ELSE 0 END) AS claim_pending_count,
                    SUM(CASE WHEN status = 'Approved' THEN 1 ELSE 0 END) AS approved_count,
                    SUM(CASE WHEN status = 'Handed Over' THEN 1 ELSE 0 END) AS handed_over_count,
                    SUM(CASE WHEN type = 'Lost' THEN 1 ELSE 0 END) AS lost_count,
                    SUM(CASE WHEN type = 'Found' THEN 1 ELSE 0 END) AS found_count
                FROM items
                WHERE status != 'Rejected'
                """);

        List<String> categories = db.query("SELECT DISTINCT category FROM items WHERE status != 'Rejected' ORDER BY category")
                .stream().map(r -> (String) r.get("category")).toList();
        List<String> locations = db.query("SELECT DISTINCT location FROM items WHERE status != 'Rejected' ORDER BY location")
                .stream().map(r -> (String) r.get("location")).toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", sanitized);
        res.put("stats", stats);
        res.put("filters", Map.of("categories", categories, "locations", locations));
        HttpUtil.sendJson(exchange, 200, res);
    }

    private void listMyItems(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.requireAuth(exchange);
        if (session == null) return;

        List<Map<String, Object>> rows = db.query("""
                SELECT i.item_id, i.user_id, i.type, i.title, i.category, i.description,
                       i.date, i.location, i.status, u.role AS reporter_role,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id) AS claim_count,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id AND c.claim_status = 'Pending') AS pending_claim_count,
                       (SELECT c.handover_note FROM claims c WHERE c.item_id = i.item_id AND c.claim_status IN ('Approved', 'Handed Over') LIMIT 1) AS approved_handover_note
                FROM items i
                JOIN users u ON u.user_id = i.user_id
                WHERE i.user_id = ?
                ORDER BY i.item_id DESC
                """, session.userId());

        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = toPublicItemMap(row, session);
            item.put("pending_claim_count", row.get("pending_claim_count"));
            item.put("approved_handover_note", row.get("approved_handover_note"));
            result.add(item);
        }

        HttpUtil.sendJson(exchange, 200, Map.of("items", result));
    }

    private void getPublicItem(HttpExchange exchange, long itemId) throws IOException {
        AuthMiddleware.UserSession session = auth.authenticate(exchange);
        Map<String, Object> row = db.queryOne("""
                SELECT i.item_id, i.user_id, i.type, i.title, i.category, i.description,
                       i.date, i.location, i.status, u.role AS reporter_role,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id) AS claim_count
                FROM items i
                JOIN users u ON u.user_id = i.user_id
                WHERE i.item_id = ?
                """, itemId);
        if (row == null || ("Rejected".equals(row.get("status")) && (session == null || !session.isAdmin()))) {
            HttpUtil.sendError(exchange, 404, "Item not found.");
            return;
        }

        Map<String, Object> item = toPublicItemMap(row, session);
        if (session != null) {
            Map<String, Object> existingClaim = db.queryOne(
                    "SELECT claim_id, claim_status FROM claims WHERE item_id = ? AND claimant_id = ? ORDER BY claim_id DESC LIMIT 1",
                    itemId, session.userId()
            );
            item.put("my_claim", existingClaim);
        }
        HttpUtil.sendJson(exchange, 200, Map.of("item", item));
    }

    private void createItem(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.requireAuth(exchange);
        if (session == null) return;

        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        Map<String, String> fields = new LinkedHashMap<>();
        MultipartParser.UploadedFile uploadedImage = null;

        try {
            if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
                String boundary = MultipartParser.extractBoundary(contentType);
                byte[] body = HttpUtil.readBodyBytes(exchange);
                MultipartParser.MultipartData parsed = MultipartParser.parse(body, boundary);
                fields.putAll(parsed.fields());
                uploadedImage = parsed.firstFile("image");
            } else {
                Map<String, Object> json = JsonUtil.parseObject(HttpUtil.readBodyString(exchange));
                for (Map.Entry<String, Object> e : json.entrySet()) {
                    if (e.getValue() != null) {
                        fields.put(e.getKey(), e.getValue().toString());
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, e.getMessage());
            return;
        }

        String type = trimOrNull(fields.get("type"));
        String title = trimOrNull(fields.get("title"));
        String category = trimOrNull(fields.get("category"));
        String description = trimOrNull(fields.get("description"));
        String date = trimOrNull(fields.get("date"));
        String location = trimOrNull(fields.get("location"));
        String requestedStatus = trimOrNull(fields.get("status"));

        String validationError = validateItemFields(type, title, category, description, date, location);
        if (validationError != null) {
            HttpUtil.sendError(exchange, 400, validationError);
            return;
        }

        String status = "Open";
        if (requestedStatus != null) {
            if (session.isAdmin() && VALID_STATUSES.contains(requestedStatus)) {
                status = requestedStatus;
            } else if ("Open".equals(requestedStatus)) {
                status = "Open";
            }
        }

        ImageValidator.ValidatedImage validatedImage = null;
        if (uploadedImage != null) {
            try {
                validatedImage = ImageValidator.validate(
                        uploadedImage.filename(),
                        uploadedImage.contentType(),
                        uploadedImage.data()
                );
            } catch (IllegalArgumentException e) {
                HttpUtil.sendError(exchange, 400, e.getMessage());
                return;
            }
        }

        String savedImagePath = null;
        if (validatedImage != null) {
            savedImagePath = ImageValidator.saveValidatedImage(config.uploadsDir(), validatedImage);
        }

        final String finalStatus = status;
        final String finalImagePath = savedImagePath;
        long itemId = db.inTransaction(conn -> {
            long id = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    session.userId(), type, title, category, description, date, location, finalStatus
            );
            if (finalImagePath != null) {
                conn.insert("INSERT INTO item_images (item_id, file_path) VALUES (?, ?)", id, finalImagePath);
            }
            return id;
        });

        logs.log(session.userId(), "Reported " + type + " item #" + itemId + ": " + title + " (" + location + ")");

        Map<String, Object> created = db.queryOne("""
                SELECT i.item_id, i.user_id, i.type, i.title, i.category, i.description,
                       i.date, i.location, i.status, u.role AS reporter_role,
                       0 AS claim_count
                FROM items i
                JOIN users u ON u.user_id = i.user_id
                WHERE i.item_id = ?
                """, itemId);
        HttpUtil.sendJson(exchange, 201, Map.of("item", toPublicItemMap(created, session)));
    }

    private void updateItem(HttpExchange exchange, long itemId) throws IOException {
        AuthMiddleware.UserSession session = auth.requireAuth(exchange);
        if (session == null) return;

        Map<String, Object> existing = db.queryOne("SELECT * FROM items WHERE item_id = ?", itemId);
        if (existing == null) {
            HttpUtil.sendError(exchange, 404, "Item not found.");
            return;
        }
        long ownerId = ((Number) existing.get("user_id")).longValue();
        if (ownerId != session.userId() && !session.isAdmin()) {
            HttpUtil.sendError(exchange, 403, "You can only edit your own reports.");
            return;
        }

        Map<String, Object> body;
        try {
            body = JsonUtil.parseObject(HttpUtil.readBodyString(exchange));
        } catch (IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, "Invalid JSON payload");
            return;
        }

        String type = coalesceTrim(JsonUtil.asString(body, "type"), (String) existing.get("type"));
        String title = coalesceTrim(JsonUtil.asString(body, "title"), (String) existing.get("title"));
        String category = coalesceTrim(JsonUtil.asString(body, "category"), (String) existing.get("category"));
        String description = coalesceTrim(JsonUtil.asString(body, "description"), (String) existing.get("description"));
        String date = coalesceTrim(JsonUtil.asString(body, "date"), (String) existing.get("date"));
        String location = coalesceTrim(JsonUtil.asString(body, "location"), (String) existing.get("location"));
        String status = coalesceTrim(JsonUtil.asString(body, "status"), (String) existing.get("status"));

        String validationError = validateItemFields(type, title, category, description, date, location);
        if (validationError != null) {
            HttpUtil.sendError(exchange, 400, validationError);
            return;
        }
        if (!VALID_STATUSES.contains(status)) {
            HttpUtil.sendError(exchange, 400, "Invalid status value.");
            return;
        }
        // Non-admins can only toggle their own report between Open and Closed
        if (!session.isAdmin() && !status.equals(existing.get("status"))) {
            if (!"Closed".equals(status) && !"Open".equals(status)) {
                HttpUtil.sendError(exchange, 403, "Only admins can assign verification or handover statuses.");
                return;
            }
        }

        db.executeUpdate(
                "UPDATE items SET type = ?, title = ?, category = ?, description = ?, date = ?, location = ?, status = ? WHERE item_id = ?",
                type, title, category, description, date, location, status, itemId
        );
        logs.log(session.userId(), "Updated item #" + itemId + " (" + title + ") -> status: " + status);

        Map<String, Object> updated = db.queryOne("""
                SELECT i.item_id, i.user_id, i.type, i.title, i.category, i.description,
                       i.date, i.location, i.status, u.role AS reporter_role,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id) AS claim_count
                FROM items i
                JOIN users u ON u.user_id = i.user_id
                WHERE i.item_id = ?
                """, itemId);
        HttpUtil.sendJson(exchange, 200, Map.of("item", toPublicItemMap(updated, session)));
    }

    private void deleteItem(HttpExchange exchange, long itemId) throws IOException {
        AuthMiddleware.UserSession session = auth.requireAuth(exchange);
        if (session == null) return;

        Map<String, Object> existing = db.queryOne("SELECT item_id, user_id, title FROM items WHERE item_id = ?", itemId);
        if (existing == null) {
            HttpUtil.sendError(exchange, 404, "Item not found.");
            return;
        }
        long ownerId = ((Number) existing.get("user_id")).longValue();
        if (ownerId != session.userId() && !session.isAdmin()) {
            HttpUtil.sendError(exchange, 403, "You can only delete your own reports.");
            return;
        }

        db.executeUpdate("DELETE FROM items WHERE item_id = ?", itemId);
        logs.log(session.userId(), "Deleted item #" + itemId + " (" + existing.get("title") + ")");
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true));
    }

    private Map<String, Object> toPublicItemMap(Map<String, Object> row, AuthMiddleware.UserSession session) {
        long itemId = ((Number) row.get("item_id")).longValue();
        long ownerId = ((Number) row.get("user_id")).longValue();

        List<String> images = db.query("SELECT file_path FROM item_images WHERE item_id = ? ORDER BY image_id ASC", itemId)
                .stream()
                .map(r -> (String) r.get("file_path"))
                .toList();

        String rawRole = (String) row.get("reporter_role");
        String postedByLabel = switch (rawRole == null ? "" : rawRole.toLowerCase(Locale.ROOT)) {
            case "staff" -> "Campus Staff";
            case "admin" -> "Campus Admin";
            default -> "Campus Student";
        };

        // Public payload intentionally omits reporter name, email, and user_id for privacy.
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("item_id", itemId);
        item.put("type", row.get("type"));
        item.put("title", row.get("title"));
        item.put("category", row.get("category"));
        item.put("description", row.get("description"));
        item.put("date", row.get("date"));
        item.put("location", row.get("location"));
        item.put("status", row.get("status"));
        item.put("posted_by_role", postedByLabel);
        item.put("claim_count", row.get("claim_count"));
        item.put("images", images);
        item.put("is_owner", session != null && session.userId() == ownerId);
        return item;
    }

    private static String validateItemFields(String type, String title, String category, String description, String date, String location) {
        if (type == null || !VALID_TYPES.contains(type)) {
            return "Item type must be 'Lost' or 'Found'.";
        }
        if (title == null || title.length() < 3 || title.length() > 120) {
            return "Title must be between 3 and 120 characters.";
        }
        if (category == null || category.length() < 2 || category.length() > 60) {
            return "Category is required.";
        }
        if (description == null || description.length() < 5 || description.length() > 2000) {
            return "Description must be between 5 and 2000 characters.";
        }
        if (location == null || location.length() < 2 || location.length() > 120) {
            return "Campus location is required.";
        }
        if (date == null) {
            return "Date is required (YYYY-MM-DD).";
        }
        try {
            LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return "Date must be in YYYY-MM-DD format.";
        }
        return null;
    }

    private static String trimOrNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String coalesceTrim(String candidate, String fallback) {
        String c = trimOrNull(candidate);
        return c != null ? c : fallback;
    }
}
