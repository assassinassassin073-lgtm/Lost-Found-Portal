package app.handler;

import app.config.AppConfig;
import app.db.SqliteNative;
import app.security.AuthMiddleware;
import app.security.PasswordUtil;
import app.service.ActivityLogService;
import app.util.HttpUtil;
import app.util.JsonUtil;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Handles user registration, login, logout, and current session inspection.
 */
public final class AuthHandler {
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final SqliteNative db;
    private final AuthMiddleware auth;
    private final ActivityLogService logs;

    public AuthHandler(SqliteNative db, AuthMiddleware auth, ActivityLogService logs) {
        this.db = db;
        this.auth = auth;
        this.logs = logs;
    }

    public void handle(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        switch (path) {
            case "/api/auth/register" -> {
                if ("POST".equals(method)) register(exchange);
                else HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            case "/api/auth/login" -> {
                if ("POST".equals(method)) login(exchange);
                else HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            case "/api/auth/logout" -> {
                if ("POST".equals(method)) logout(exchange);
                else HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            case "/api/auth/me" -> {
                if ("GET".equals(method)) me(exchange);
                else HttpUtil.sendError(exchange, 405, "Method not allowed");
            }
            default -> HttpUtil.sendError(exchange, 404, "Endpoint not found");
        }
    }

    private void register(HttpExchange exchange) throws IOException {
        Map<String, Object> body;
        try {
            body = JsonUtil.parseObject(HttpUtil.readBodyString(exchange));
        } catch (IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, "Invalid JSON payload");
            return;
        }

        String name = trimOrEmpty(JsonUtil.asString(body, "name"));
        String email = trimOrEmpty(JsonUtil.asString(body, "email")).toLowerCase(Locale.ROOT);
        String password = JsonUtil.asString(body, "password");
        String requestedRole = trimOrEmpty(JsonUtil.asString(body, "role")).toLowerCase(Locale.ROOT);

        if (name.length() < 2 || name.length() > 80) {
            HttpUtil.sendError(exchange, 400, "Full name must be between 2 and 80 characters.");
            return;
        }
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            HttpUtil.sendError(exchange, 400, "Please enter a valid campus email address.");
            return;
        }
        if (password == null || password.length() < 6) {
            HttpUtil.sendError(exchange, 400, "Password must be at least 6 characters long.");
            return;
        }

        // Prevent self-registration as admin; allow student or staff
        String role = "staff".equals(requestedRole) ? "staff" : "student";

        Map<String, Object> existing = db.queryOne("SELECT user_id FROM users WHERE email = ?", email);
        if (existing != null) {
            HttpUtil.sendError(exchange, 409, "An account with this email already exists.");
            return;
        }

        String hash = PasswordUtil.hashPassword(password);
        long userId = db.insert(
                "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?)",
                name, email, hash, role
        );
        logs.log(userId, "Registered new " + role + " account (" + name + ")");

        String token = auth.createSession(userId);
        HttpUtil.setSessionCookie(exchange, AppConfig.SESSION_COOKIE_NAME, token, AppConfig.SESSION_TTL_SECONDS);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("user", userPayload(userId, name, email, role));
        HttpUtil.sendJson(exchange, 201, res);
    }

    private void login(HttpExchange exchange) throws IOException {
        Map<String, Object> body;
        try {
            body = JsonUtil.parseObject(HttpUtil.readBodyString(exchange));
        } catch (IllegalArgumentException e) {
            HttpUtil.sendError(exchange, 400, "Invalid JSON payload");
            return;
        }

        String email = trimOrEmpty(JsonUtil.asString(body, "email")).toLowerCase(Locale.ROOT);
        String password = JsonUtil.asString(body, "password");
        if (email.isEmpty() || password == null || password.isEmpty()) {
            HttpUtil.sendError(exchange, 400, "Email and password are required.");
            return;
        }

        Map<String, Object> user = db.queryOne(
                "SELECT user_id, name, email, password_hash, role FROM users WHERE email = ?",
                email
        );
        if (user == null || !PasswordUtil.verifyPassword(password, (String) user.get("password_hash"))) {
            HttpUtil.sendError(exchange, 401, "Invalid email or password.");
            return;
        }

        long userId = ((Number) user.get("user_id")).longValue();
        String name = (String) user.get("name");
        String userEmail = (String) user.get("email");
        String role = (String) user.get("role");

        String token = auth.createSession(userId);
        HttpUtil.setSessionCookie(exchange, AppConfig.SESSION_COOKIE_NAME, token, AppConfig.SESSION_TTL_SECONDS);
        logs.log(userId, "Signed in (" + role + ")");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("user", userPayload(userId, name, userEmail, role));
        HttpUtil.sendJson(exchange, 200, res);
    }

    private void logout(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.authenticate(exchange);
        if (session != null) {
            auth.deleteSession(session.token());
            logs.log(session.userId(), "Signed out");
        }
        HttpUtil.clearSessionCookie(exchange, AppConfig.SESSION_COOKIE_NAME);
        HttpUtil.sendJson(exchange, 200, Map.of("ok", true));
    }

    private void me(HttpExchange exchange) throws IOException {
        AuthMiddleware.UserSession session = auth.authenticate(exchange);
        if (session == null) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("user", null);
            HttpUtil.sendJson(exchange, 200, res);
            return;
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("user", userPayload(session.userId(), session.name(), session.email(), session.role()));
        HttpUtil.sendJson(exchange, 200, res);
    }

    private static Map<String, Object> userPayload(long userId, String name, String email, String role) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("user_id", userId);
        u.put("name", name);
        u.put("email", email);
        u.put("role", role);
        return u;
    }

    private static String trimOrEmpty(String s) {
        return s == null ? "" : s.trim();
    }
}
