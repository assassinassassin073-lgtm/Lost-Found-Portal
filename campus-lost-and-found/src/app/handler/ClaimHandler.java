package app.handler;

import app.db.SqliteNative;
import app.security.AuthMiddleware;
import app.service.ActivityLogService;
import app.util.HttpUtil;
import app.util.JsonUtil;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Handles ownership claim submission and claimant's private claim tracking.
 */
public final class ClaimHandler {
    private final SqliteNative db;
    private final AuthMiddleware auth;
    private final ActivityLogService logs;

    public ClaimHandler(SqliteNative db, AuthMiddleware auth, ActivityLogService logs) {
        this.db = db;
        this.auth = auth;
        this.logs = logs;
    }

    public void handle(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        if ("/api/claims".equals(path)) {
            if ("POST".equals(method)) {
                submitClaim(exchange);
            } else {
                HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            return;
        }
        if ("/api/claims/mine".equals(path)) {
            if ("GET".equals(method)) {
                listMyClaims(exchange);
            } else {
                HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            return;
        }
        HttpUtil.sendError(exchange, 404, "Endpoint not found");
    }

    private void submitClaim(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.requireAuth(exchange);
        if (session == null) return;

        Map<String, Object> body;
        try {
            body = JsonUtil.parseObject(HttpUtil.readBodyString(exchange));
        } catch (IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, "Invalid JSON payload");
            return;
        }

        Object rawItemId = body.get("item_id");
        if (!(rawItemId instanceof Number)) {
            HttpUtil.sendError(exchange, 400, "Valid item_id is required.");
            return;
        }
        long itemId = ((Number) rawItemId).longValue();
        String reason = JsonUtil.asString(body, "reason");
        reason = reason == null ? "" : reason.trim();

        if (reason.length() < 10 || reason.length() > 1500) {
            HttpUtil.sendError(exchange, 400, "Please provide at least 10 characters explaining identifying details or proof of ownership.");
            return;
        }

        Map<String, Object> item = db.queryOne("SELECT item_id, user_id, title, status, type FROM items WHERE item_id = ?", itemId);
        if (item == null) {
            HttpUtil.sendError(exchange, 404, "Item not found.");
            return;
        }

        long reporterId = ((Number) item.get("user_id")).longValue();
        if (reporterId == session.userId()) {
            HttpUtil.sendError(exchange, 400, "You cannot submit an ownership claim on your own report.");
            return;
        }

        String itemStatus = (String) item.get("status");
        if (!"Open".equals(itemStatus) && !"Claim Pending".equals(itemStatus)) {
            HttpUtil.sendError(exchange, 400, "This item is no longer accepting new claims (status: " + itemStatus + ").");
            return;
        }

        Map<String, Object> dup = db.queryOne(
                "SELECT claim_id FROM claims WHERE item_id = ? AND claimant_id = ? AND claim_status IN ('Pending', 'Approved')",
                itemId, session.userId()
        );
        if (dup != null) {
            HttpUtil.sendError(exchange, 409, "You already have an active claim on this item.");
            return;
        }

        final String finalReason = reason;
        long claimId = db.inTransaction(conn -> {
            long id = conn.insert(
                    "INSERT INTO claims (item_id, claimant_id, reason, claim_status, handover_note, created_at) VALUES (?, ?, ?, 'Pending', NULL, ?)",
                    itemId, session.userId(), finalReason, Instant.now().toString()
            );
            if ("Open".equals(itemStatus)) {
                conn.executeUpdate("UPDATE items SET status = 'Claim Pending' WHERE item_id = ?", itemId);
            }
            return id;
        });

        logs.log(session.userId(), "Submitted ownership claim #" + claimId + " on item #" + itemId + " (" + item.get("title") + ")");

        Map<String, Object> claim = new LinkedHashMap<>();
        claim.put("claim_id", claimId);
        claim.put("item_id", itemId);
        claim.put("claim_status", "Pending");
        HttpUtil.sendJson(exchange, 201, Map.of("claim", claim));
    }

    private void listMyClaims(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.requireAuth(exchange);
        if (session == null) return;

        // Returns only the claimant's own claims; handover_note is only exposed once Approved/Handed Over.
        List<Map<String, Object>> rows = db.query("""
                SELECT c.claim_id, c.item_id, c.reason, c.claim_status, c.handover_note, c.created_at,
                       i.title AS item_title, i.type AS item_type, i.category AS item_category,
                       i.location AS item_location, i.date AS item_date, i.status AS item_status,
                       (SELECT file_path FROM item_images img WHERE img.item_id = i.item_id ORDER BY img.image_id ASC LIMIT 1) AS item_image
                FROM claims c
                JOIN items i ON i.item_id = c.item_id
                WHERE c.claimant_id = ?
                ORDER BY c.claim_id DESC
                """, session.userId());

        for (Map<String, Object> row : rows) {
            String status = (String) row.get("claim_status");
            if (!"Approved".equals(status) && !"Handed Over".equals(status)) {
                row.put("handover_note", null);
            }
        }
        HttpUtil.sendJson(exchange, 200, Map.of("claims", rows));
    }
}
