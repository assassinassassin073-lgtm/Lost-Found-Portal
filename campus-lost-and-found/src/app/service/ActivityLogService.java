package app.service;

import app.db.SqliteNative;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Records and retrieves audit trail entries in the activity_log table.
 */
public final class ActivityLogService {
    private final SqliteNative db;

    public ActivityLogService(SqliteNative db) {
        this.db = db;
    }

    public void log(long userId, String action) {
        db.insert(
                "INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                userId,
                action,
                Instant.now().toString()
        );
    }

    public List<Map<String, Object>> recentLogs(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        return db.query(
                """
                SELECT a.log_id, a.user_id, u.name AS user_name, u.role AS user_role,
                       a.action, a.created_at
                FROM activity_log a
                LEFT JOIN users u ON u.user_id = a.user_id
                ORDER BY a.log_id DESC
                LIMIT ?
                """,
                safeLimit
        );
    }
}
