package app.handler;

import app.db.SqliteNative;
import app.security.AuthMiddleware;
import app.service.ActivityLogService;
import app.util.HttpUtil;
import app.util.JsonUtil;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Strictly admin-only endpoints for moderating item reports, reviewing private claim verification,
 * confirming safe handovers, and inspecting activity logs.
 */
public final class AdminHandler {
    private static final Set<String> VALID_ITEM_STATUSES = Set.of(
            "Open", "Claim Pending", "Approved", "Handed Over", "Closed", "Rejected"
    );
    private static final String DEFAULT_HANDOVER_NOTE =
            "Collect at Student Welfare Desk (Admin Block Room 104), Mon-Fri 09:30-16:30. Bring your Campus ID.";

    private final SqliteNative db;
    private final AuthMiddleware auth;
    private final ActivityLogService logs;

    public AdminHandler(SqliteNative db, AuthMiddleware auth, ActivityLogService logs) {
        this.db = db;
        this.auth = auth;
        this.logs = logs;
    }

    public void handle(HttpExchange exchange, String path) throws IOException {
        AuthMiddleware.UserSession admin = auth.requireAdmin(exchange);
        if (admin == null) return;

        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);

        if ("/api/admin/overview".equals(path)) {
            if ("GET".equals(method)) overview(exchange);
            else HttpUtil.sendError(exchange, 405, "Method not allowed");
            return;
        }
        if ("/api/admin/items".equals(path)) {
            if ("GET".equals(method)) listAdminItems(exchange);
            else HttpUtil.sendError(exchange, 405, "Method not allowed");
            return;
        }
        if ("/api/admin/claims".equals(path)) {
            if ("GET".equals(method)) listAdminClaims(exchange);
            else HttpUtil.sendError(exchange, 405, "Method not allowed");
            return;
        }
        if ("/api/admin/logs".equals(path)) {
            if ("GET".equals(method)) listLogs(exchange);
            else HttpUtil.sendError(exchange, 405, "Method not allowed");
            return;
        }

        if (path.startsWith("/api/admin/items/")) {
            String rest = path.substring("/api/admin/items/".length());
            if (rest.endsWith("/status") && ("PATCH".equals(method) || "POST".equals(method))) {
                long itemId = parseId(rest.substring(0, rest.length() - "/status".length()));
                if (itemId <= 0) {
                    HttpUtil.sendError(exchange, 404, "Item not found");
                    return;
                }
                updateItemStatus(exchange, admin, itemId);
                return;
            }
            if ("DELETE".equals(method)) {
                long itemId = parseId(rest);
                if (itemId <= 0) {
                    HttpUtil.sendError(exchange, 404, "Item not found");
                    return;
                }
                deleteItem(exchange, admin, itemId);
                return;
            }
        }

        if (path.startsWith("/api/admin/claims/")) {
            String rest = path.substring("/api/admin/claims/".length());
            if ("POST".equals(method)) {
                if (rest.endsWith("/approve")) {
                    long claimId = parseId(rest.substring(0, rest.length() - "/approve".length()));
                    if (claimId > 0) { approveClaim(exchange, admin, claimId); return; }
                } else if (rest.endsWith("/reject")) {
                    long claimId = parseId(rest.substring(0, rest.length() - "/reject".length()));
                    if (claimId > 0) { rejectClaim(exchange, admin, claimId); return; }
                } else if (rest.endsWith("/handover")) {
                    long claimId = parseId(rest.substring(0, rest.length() - "/handover".length()));
                    if (claimId > 0) { confirmHandover(exchange, admin, claimId); return; }
                }
            }
        }

        HttpUtil.sendError(exchange, 404, "Admin endpoint not found");
    }

    private void overview(HttpExchange exchange) throws IOException {
        Map<String, Object> itemStats = db.queryOne("""
                SELECT
                    COUNT(*) AS total_items,
                    SUM(CASE WHEN status = 'Open' THEN 1 ELSE 0 END) AS open_items,
                    SUM(CASE WHEN status = 'Claim Pending' THEN 1 ELSE 0 END) AS pending_items,
                    SUM(CASE WHEN status = 'Approved' THEN 1 ELSE 0 END) AS approved_items,
                    SUM(CASE WHEN status = 'Handed Over' THEN 1 ELSE 0 END) AS handed_over_items,
                    SUM(CASE WHEN status = 'Rejected' THEN 1 ELSE 0 END) AS rejected_items
                FROM items
                """);
        Map<String, Object> claimStats = db.queryOne("""
                SELECT
                    COUNT(*) AS total_claims,
                    SUM(CASE WHEN claim_status = 'Pending' THEN 1 ELSE 0 END) AS pending_claims,
                    SUM(CASE WHEN claim_status = 'Approved' THEN 1 ELSE 0 END) AS approved_claims,
                    SUM(CASE WHEN claim_status = 'Handed Over' THEN 1 ELSE 0 END) AS completed_handovers
                FROM claims
                """);
        Map<String, Object> userStats = db.queryOne("SELECT COUNT(*) AS total_users FROM users");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", itemStats);
        res.put("claims", claimStats);
        res.put("users", userStats);
        res.put("recent_logs", logs.recentLogs(10));
        HttpUtil.sendJson(exchange, 200, res);
    }

    private void listAdminItems(HttpExchange exchange) throws IOException {
        List<Map<String, Object>> rows = db.query("""
                SELECT i.item_id, i.user_id, i.type, i.title, i.category, i.description,
                       i.date, i.location, i.status,
                       u.name AS reporter_name, u.email AS reporter_email, u.role AS reporter_role,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id) AS claim_count,
                       (SELECT COUNT(*) FROM claims c WHERE c.item_id = i.item_id AND c.claim_status = 'Pending') AS pending_claim_count,
                       (SELECT file_path FROM item_images img WHERE img.item_id = i.item_id ORDER BY img.image_id ASC LIMIT 1) AS primary_image
                FROM items i
                JOIN users u ON u.user_id = i.user_id
                ORDER BY i.item_id DESC
                """);
        HttpUtil.sendJson(exchange, 200, Map.of("items", rows));
    }

    private void listAdminClaims(HttpExchange exchange) throws IOException {
        List<Map<String, Object>> rows = db.query("""
                SELECT c.claim_id, c.item_id, c.claimant_id, c.reason, c.claim_status,
                       c.handover_note, c.created_at,
                       cu.name AS claimant_name, cu.email AS claimant_email, cu.role AS claimant_role,
                       i.title AS item_title, i.type AS item_type, i.category AS item_category,
                       i.location AS item_location, i.date AS item_date, i.status AS item_status,
                       i.description AS item_description,
                       ru.name AS reporter_name, ru.email AS reporter_email, ru.role AS reporter_role,
                       (SELECT file_path FROM item_images img WHERE img.item_id = i.item_id ORDER BY img.image_id ASC LIMIT 1) AS item_image
                FROM claims c
                JOIN users cu ON cu.user_id = c.claimant_id
                JOIN items i ON i.item_id = c.item_id
                JOIN users ru ON ru.user_id = i.user_id
                ORDER BY
                    CASE c.claim_status
                        WHEN 'Pending' THEN 1
                        WHEN 'Approved' THEN 2
                        WHEN 'Handed Over' THEN 3
                        ELSE 4
                    END,
                    c.claim_id DESC
                """);
        HttpUtil.sendJson(exchange, 200, Map.of("claims", rows));
    }

    private void updateItemStatus(HttpExchange exchange, AuthMiddleware.UserSession admin, long itemId) throws IOException {
        Map<String, Object> body = parseOptionalJson(exchange);
        String newStatus = JsonUtil.asString(body, "status");
        if (newStatus == null || !VALID_ITEM_STATUSES.contains(newStatus)) {
            HttpUtil.sendError(exchange, 400, "Invalid item status.");
            return;
        }
        Map<String, Object> item = db.queryOne("SELECT item_id, title, status FROM items WHERE item_id = ?", itemId);
        if (item == null) {
            HttpUtil.sendError(exchange, 404, "Item not found.");
            return;
        }

        db.executeUpdate("UPDATE items SET status = ? WHERE item_id = ?", newStatus, itemId);
        logs.log(admin.userId(), "Admin updated item #" + itemId + " (" + item.get("title") + ") status from '"
                + item.get("status") + "' to '" + newStatus + "'");
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true, "item_id", itemId, "status", newStatus));
    }

    private void deleteItem(HttpExchange exchange, AuthMiddleware.UserSession admin, long itemId) throws IOException {
        Map<String, Object> item = db.queryOne("SELECT item_id, title FROM items WHERE item_id = ?", itemId);
        if (item == null) {
            HttpUtil.sendError(exchange, 404, "Item not found.");
            return;
        }
        db.executeUpdate("DELETE FROM items WHERE item_id = ?", itemId);
        logs.log(admin.userId(), "Admin removed item report #" + itemId + " (" + item.get("title") + ")");
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true));
    }

    private void approveClaim(HttpExchange exchange, AuthMiddleware.UserSession admin, long claimId) throws IOException {
        Map<String, Object> body = parseOptionalJson(exchange);
        String note = JsonUtil.asString(body, "handover_note");
        String finalNote = (note == null || note.isBlank()) ? DEFAULT_HANDOVER_NOTE : note.trim();

        Map<String, Object> claim = db.queryOne("""
                SELECT c.claim_id, c.item_id, c.claim_status, i.title AS item_title, u.name AS claimant_name
                FROM claims c
                JOIN items i ON i.item_id = c.item_id
                JOIN users u ON u.user_id = c.claimant_id
                WHERE c.claim_id = ?
                """, claimId);
        if (claim == null) {
            HttpUtil.sendError(exchange, 404, "Claim not found.");
            return;
        }
        if (!"Pending".equals(claim.get("claim_status"))) {
            HttpUtil.sendError(exchange, 400, "Only pending claims can be approved.");
            return;
        }

        long itemId = ((Number) claim.get("item_id")).longValue();
        db.inTransaction(conn -> {
            conn.executeUpdate(
                    "UPDATE claims SET claim_status = 'Approved', handover_note = ? WHERE claim_id = ?",
                    finalNote, claimId
            );
            conn.executeUpdate(
                    "UPDATE claims SET claim_status = 'Rejected', handover_note = 'Another ownership claim was verified for this item.' WHERE item_id = ? AND claim_id != ? AND claim_status = 'Pending'",
                    itemId, claimId
            );
            conn.executeUpdate("UPDATE items SET status = 'Approved' WHERE item_id = ?", itemId);
            return null;
        });

        logs.log(admin.userId(), "Admin approved claim #" + claimId + " (" + claim.get("claimant_name")
                + ") for item #" + itemId + " (" + claim.get("item_title") + ")");
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true, "claim_id", claimId, "claim_status", "Approved", "handover_note", finalNote));
    }

    private void rejectClaim(HttpExchange exchange, AuthMiddleware.UserSession admin, long claimId) throws IOException {
        Map<String, Object> body = parseOptionalJson(exchange);
        String note = JsonUtil.asString(body, "handover_note");
        String finalNote = (note == null || note.isBlank()) ? "Verification details did not match item record." : note.trim();

        Map<String, Object> claim = db.queryOne("""
                SELECT c.claim_id, c.item_id, c.claim_status, i.title AS item_title, u.name AS claimant_name
                FROM claims c
                JOIN items i ON i.item_id = c.item_id
                JOIN users u ON u.user_id = c.claimant_id
                WHERE c.claim_id = ?
                """, claimId);
        if (claim == null) {
            HttpUtil.sendError(exchange, 404, "Claim not found.");
            return;
        }
        if (!"Pending".equals(claim.get("claim_status")) && !"Approved".equals(claim.get("claim_status"))) {
            HttpUtil.sendError(exchange, 400, "Claim cannot be rejected in its current state.");
            return;
        }

        long itemId = ((Number) claim.get("item_id")).longValue();
        db.inTransaction(conn -> {
            conn.executeUpdate(
                    "UPDATE claims SET claim_status = 'Rejected', handover_note = ? WHERE claim_id = ?",
                    finalNote, claimId
            );
            Map<String, Object> remaining = conn.queryOne(
                    "SELECT COUNT(*) AS cnt FROM claims WHERE item_id = ? AND claim_status IN ('Pending', 'Approved')",
                    itemId
            );
            long cnt = ((Number) remaining.get("cnt")).longValue();
            if (cnt == 0) {
                conn.executeUpdate("UPDATE items SET status = 'Open' WHERE item_id = ? AND status IN ('Claim Pending', 'Approved')", itemId);
            }
            return null;
        });

        logs.log(admin.userId(), "Admin rejected claim #" + claimId + " (" + claim.get("claimant_name")
                + ") for item #" + itemId + " (" + claim.get("item_title") + ")");
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true, "claim_id", claimId, "claim_status", "Rejected"));
    }

    private void confirmHandover(HttpExchange exchange, AuthMiddleware.UserSession admin, long claimId) throws IOException {
        Map<String, Object> body = parseOptionalJson(exchange);
        String note = JsonUtil.asString(body, "handover_note");

        Map<String, Object> claim = db.queryOne("""
                SELECT c.claim_id, c.item_id, c.claim_status, c.handover_note, i.title AS item_title, u.name AS claimant_name
                FROM claims c
                JOIN items i ON i.item_id = c.item_id
                JOIN users u ON u.user_id = c.claimant_id
                WHERE c.claim_id = ?
                """, claimId);
        if (claim == null) {
            HttpUtil.sendError(exchange, 404, "Claim not found.");
            return;
        }
        if (!"Approved".equals(claim.get("claim_status")) && !"Pending".equals(claim.get("claim_status"))) {
            HttpUtil.sendError(exchange, 400, "Only approved or pending claims can be finalized for handover.");
            return;
        }

        String existingNote = (String) claim.get("handover_note");
        String finalNote = (note != null && !note.isBlank())
                ? note.trim()
                : (existingNote != null && !existingNote.isBlank() ? existingNote : "Verified Campus ID and completed safe handover.");

        long itemId = ((Number) claim.get("item_id")).longValue();
        db.inTransaction(conn -> {
            conn.executeUpdate(
                    "UPDATE claims SET claim_status = 'Handed Over', handover_note = ? WHERE claim_id = ?",
                    finalNote, claimId
            );
            conn.executeUpdate(
                    "UPDATE claims SET claim_status = 'Rejected' WHERE item_id = ? AND claim_id != ? AND claim_status = 'Pending'",
                    itemId, claimId
            );
            conn.executeUpdate("UPDATE items SET status = 'Handed Over' WHERE item_id = ?", itemId);
            return null;
        });

        logs.log(admin.userId(), "Confirmed safe handover for item #" + itemId + " (" + claim.get("item_title")
                + ") to " + claim.get("claimant_name") + " via claim #" + claimId);
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true, "claim_id", claimId, "claim_status", "Handed Over", "item_status", "Handed Over"));
    }

    private void listLogs(HttpExchange exchange) throws IOException {
        Map<String, String> q = HttpUtil.parseQueryParams(exchange.getRequestURI().getRawQuery());
        int limit = 100;
        if (q.containsKey("limit")) {
            try {
                limit = Integer.parseInt(q.get("limit"));
            } catch (NumberFormatException ignored) {}
        }
        HttpUtil.sendJson(exchange, 200, Map.of("logs", logs.recentLogs(limit)));
    }

    private static Map<String, Object> parseOptionalJson(HttpExchange exchange) throws IOException {
        String raw = HttpUtil.readBodyString(exchange);
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return JsonUtil.parseObject(raw);
        } catch (IllegalArgumentException e) {
            return Map.of();
        }
    }

    private static long parseId(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
