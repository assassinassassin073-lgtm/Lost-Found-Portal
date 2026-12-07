package app.config;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Centralized application configuration.
 */
public final class AppConfig {
    public static final int DEFAULT_PORT = 8080;
    public static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024; // 5 MB
    public static final long SESSION_TTL_SECONDS = 7L * 24 * 3600; // 7 days
    public static final String SESSION_COOKIE_NAME = "campus_lf_session";

    private final int port;
    private final Path rootDir;
    private final Path publicDir;
    private final Path dataDir;
    private final Path uploadsDir;
    private final Path dbPath;

    public AppConfig(Path rootDir, int port) {
        this.rootDir = rootDir.toAbsolutePath().normalize();
        this.port = port;
        this.publicDir = this.rootDir.resolve("public");
        this.dataDir = this.rootDir.resolve("data");
        this.uploadsDir = this.dataDir.resolve("uploads");
        this.dbPath = this.dataDir.resolve("lost_and_found.db");
    }

    public static AppConfig fromEnv() {
        int port = DEFAULT_PORT;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isBlank()) {
            try {
                port = Integer.parseInt(envPort.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        String root = System.getProperty("app.root", ".");
        return new AppConfig(Paths.get(root), port);
    }

    public int port() { return port; }
    public Path rootDir() { return rootDir; }
    public Path publicDir() { return publicDir; }
    public Path dataDir() { return dataDir; }
    public Path uploadsDir() { return uploadsDir; }
    public Path dbPath() { return dbPath; }
}
