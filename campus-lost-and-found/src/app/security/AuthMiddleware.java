package app.security;

import app.config.AppConfig;
import app.db.SqliteNative;
import app.util.HttpUtil;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

/**
 * Session-based authentication and role-based access control (RBAC) helper.
 */
public final class AuthMiddleware {
    private final SqliteNative db;

    public AuthMiddleware(SqliteNative db) {
        this.db = db;
    }

    public record UserSession(long userId, String name, String email, String role, String token) {
        public boolean isAdmin() {
            return "admin".equalsIgnoreCase(role);
        }
    }

    public String createSession(long userId) {
        String token = PasswordUtil.generateToken(32);
        long expiresAt = Instant.now().getEpochSecond() + AppConfig.SESSION_TTL_SECONDS;
        db.insert("INSERT INTO sessions (token, user_id, expires_at) VALUES (?, ?, ?)", token, userId, expiresAt);
        return token;
    }

    public void deleteSession(String token) {
        if (token != null && !token.isBlank()) {
            db.executeUpdate("DELETE FROM sessions WHERE token = ?", token);
        }
    }

    public UserSession authenticate(HttpExchange exchange) {
        String token = HttpUtil.getCookie(exchange, AppConfig.SESSION_COOKIE_NAME);
        if (token == null || token.isBlank()) {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (auth != null && auth.startsWith("Bearer ")) {
                token = auth.substring(7).trim();
            }
        }
        if (token == null || token.isBlank()) {
            return null;
        }

        long now = Instant.now().getEpochSecond();
        Map<String, Object> row = db.queryOne(
                """
                SELECT s.token, s.expires_at, u.user_id, u.name, u.email, u.role
                FROM sessions s
                JOIN users u ON u.user_id = s.user_id
                WHERE s.token = ?
                """,
                token
        );
        if (row == null) {
            return null;
        }
        long expiresAt = ((Number) row.get("expires_at")).longValue();
        if (expiresAt < now) {
            deleteSession(token);
            return null;
        }
        return new UserSession(
                ((Number) row.get("user_id")).longValue(),
                (String) row.get("name"),
                (String) row.get("email"),
                (String) row.get("role"),
                token
        );
    }

    public UserSession requireAuth(HttpExchange exchange) throws IOException {
        UserSession session = authenticate(exchange);
        if (session == null) {
            HttpUtil.sendError(exchange, 401, "Authentication required. Please sign in.");
            return null;
        }
        return session;
    }

    public UserSession requireAdmin(HttpExchange exchange) throws IOException {
        UserSession session = requireAuth(exchange);
        if (session == null) {
            return null;
        }
        if (!session.isAdmin()) {
            HttpUtil.sendError(exchange, 403, "Admin privileges required for this action.");
            return null;
        }
        return session;
    }
}
