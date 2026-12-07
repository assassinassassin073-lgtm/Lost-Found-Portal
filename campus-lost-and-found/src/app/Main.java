package app;

import app.config.AppConfig;
import app.db.DatabaseManager;
import app.db.SqliteNative;
import app.handler.AdminHandler;
import app.handler.AuthHandler;
import app.handler.ClaimHandler;
import app.handler.ItemHandler;
import app.security.AuthMiddleware;
import app.service.ActivityLogService;
import app.util.HttpUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Entry point for the "Lost & Found: Smart Item Recovery Portal" server.
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        AppConfig config = AppConfig.fromEnv();
        startServer(config);
    }

    public record ServerHandle(HttpServer server, SqliteNative db) implements AutoCloseable {
        public int port() {
            return server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
            db.close();
        }
    }

    public static ServerHandle startServer(AppConfig config) throws IOException {
        Files.createDirectories(config.dataDir());
        Files.createDirectories(config.uploadsDir());
        SqliteNative db = new SqliteNative(config.dbPath());
        DatabaseManager.initialize(db, config);

        AuthMiddleware auth = new AuthMiddleware(db);
        ActivityLogService logs = new ActivityLogService(db);

        AuthHandler authHandler = new AuthHandler(db, auth, logs);
        ItemHandler itemHandler = new ItemHandler(db, config, auth, logs);
        ClaimHandler claimHandler = new ClaimHandler(db, auth, logs);
        AdminHandler adminHandler = new AdminHandler(db, auth, logs);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", config.port()), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/", exchange -> {
            try {
                String path = exchange.getRequestURI().getPath();
                if ("/api/health".equals(path)) {
                    HttpUtil.sendJson(exchange, 200, Map.of("status", "ok"));
                } else if (path.startsWith("/api/auth/")) {
                    authHandler.handle(exchange, path);
                } else if (path.equals("/api/items") || path.startsWith("/api/items/")) {
                    itemHandler.handle(exchange, path);
                } else if (path.equals("/api/claims") || path.startsWith("/api/claims/")) {
                    claimHandler.handle(exchange, path);
                } else if (path.startsWith("/api/admin/")) {
                    adminHandler.handle(exchange, path);
                } else if (path.startsWith("/uploads/")) {
                    serveDirectoryFile(exchange, config.uploadsDir(), path.substring("/uploads/".length()), "public, max-age=86400");
                } else {
                    String rel = "/".equals(path) ? "index.html" : path.substring(1);
                    serveDirectoryFile(exchange, config.publicDir(), rel, "no-cache");
                }
            } catch (Exception e) {
                e.printStackTrace();
                try {
                    HttpUtil.sendError(exchange, 500, "Internal server error: " + e.getMessage());
                } catch (IOException ignored) {}
            } finally {
                exchange.close();
            }
        });

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            db.close();
        }));

        server.start();
        System.out.println("Lost & Found Portal listening on http://127.0.0.1:" + server.getAddress().getPort());
        return new ServerHandle(server, db);
    }

    private static void serveDirectoryFile(HttpExchange exchange, Path baseDir, String relativePath, String cacheControl) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod()) && !"HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpUtil.sendError(exchange, 405, "Method not allowed");
            return;
        }
        String sanitized = relativePath.replace('\\', '/');
        if (sanitized.contains("..") || sanitized.startsWith("/")) {
            HttpUtil.sendError(exchange, 403, "Forbidden");
            return;
        }

        Path resolved = baseDir.resolve(sanitized).normalize();
        if (!resolved.startsWith(baseDir.normalize()) || !Files.isRegularFile(resolved)) {
            HttpUtil.sendError(exchange, 404, "File not found");
            return;
        }

        byte[] data = Files.readAllBytes(resolved);
        String mime = HttpUtil.mimeTypeForFile(resolved.getFileName().toString());
        HttpUtil.sendBytes(exchange, 200, mime, data, cacheControl);
    }
}
