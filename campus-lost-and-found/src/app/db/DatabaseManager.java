package app.db;

import app.config.AppConfig;
import app.security.PasswordUtil;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Initializes the relational database schema and seeds realistic campus Lost & Found data.
 */
public final class DatabaseManager {
    private DatabaseManager() {}

    public static void initialize(SqliteNative db, AppConfig config) throws IOException {
        Files.createDirectories(config.dataDir());
        Files.createDirectories(config.uploadsDir());

        createSchema(db);
        seedIfEmpty(db, config.uploadsDir());
    }

    private static void createSchema(SqliteNative db) {
        db.exec("""
            CREATE TABLE IF NOT EXISTS users (
                user_id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                email TEXT NOT NULL UNIQUE COLLATE NOCASE,
                password_hash TEXT NOT NULL,
                role TEXT NOT NULL CHECK (role IN ('student', 'staff', 'admin'))
            );
            """);

        db.exec("""
            CREATE TABLE IF NOT EXISTS items (
                item_id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                type TEXT NOT NULL CHECK (type IN ('Lost', 'Found')),
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                description TEXT NOT NULL,
                date TEXT NOT NULL,
                location TEXT NOT NULL,
                status TEXT NOT NULL CHECK (status IN ('Open', 'Claim Pending', 'Approved', 'Handed Over', 'Closed', 'Rejected')),
                FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
            );
            """);

        db.exec("""
            CREATE TABLE IF NOT EXISTS claims (
                claim_id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_id INTEGER NOT NULL,
                claimant_id INTEGER NOT NULL,
                reason TEXT NOT NULL,
                claim_status TEXT NOT NULL CHECK (claim_status IN ('Pending', 'Approved', 'Rejected', 'Handed Over')),
                handover_note TEXT,
                created_at TEXT NOT NULL,
                FOREIGN KEY (item_id) REFERENCES items(item_id) ON DELETE CASCADE,
                FOREIGN KEY (claimant_id) REFERENCES users(user_id) ON DELETE CASCADE
            );
            """);

        db.exec("""
            CREATE TABLE IF NOT EXISTS item_images (
                image_id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_id INTEGER NOT NULL,
                file_path TEXT NOT NULL,
                FOREIGN KEY (item_id) REFERENCES items(item_id) ON DELETE CASCADE
            );
            """);

        db.exec("""
            CREATE TABLE IF NOT EXISTS activity_log (
                log_id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                action TEXT NOT NULL,
                created_at TEXT NOT NULL,
                FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
            );
            """);

        db.exec("""
            CREATE TABLE IF NOT EXISTS sessions (
                token TEXT PRIMARY KEY,
                user_id INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
            );
            """);
    }

    private static void seedIfEmpty(SqliteNative db, Path uploadsDir) {
        Map<String, Object> countRow = db.queryOne("SELECT COUNT(*) AS cnt FROM users");
        long userCount = ((Number) countRow.get("cnt")).longValue();
        if (userCount > 0) {
            return;
        }

        db.inTransaction(conn -> {
            long adminId = conn.insert(
                    "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?)",
                    "Dr. Priya Nair", "admin@campus.edu", PasswordUtil.hashPassword("Admin@123"), "admin"
            );
            long aaravId = conn.insert(
                    "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?)",
                    "Aarav Sharma", "aarav.sharma@campus.edu", PasswordUtil.hashPassword("Student@123"), "student"
            );
            long mayaId = conn.insert(
                    "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?)",
                    "Maya Lin", "maya.lin@campus.edu", PasswordUtil.hashPassword("Student@123"), "student"
            );
            long staffId = conn.insert(
                    "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?)",
                    "Prof. David Chen", "david.chen@campus.edu", PasswordUtil.hashPassword("Staff@123"), "staff"
            );

            long bottleId = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    staffId, "Found", "Black Insulated Water Bottle", "Bottles & Containers",
                    "750ml matte black stainless steel bottle left near the 2nd floor quiet study desks. Has a small university crest sticker near the base.",
                    "2026-12-06", "Library", "Open"
            );
            long notebookId = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    aaravId, "Lost", "Blue Spiral Lab Notebook (CS-204)", "Books & Notes",
                    "Hardcover blue spiral notebook with Data Structures lecture notes and a silver pen clipped to the cover.",
                    "2026-12-05", "Lab Block", "Open"
            );
            long keychainId = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    mayaId, "Found", "Brass Keychain with 3 Keys & Blue Fob", "Keys & IDs",
                    "Found on the corner table near the espresso counter. Includes two silver keys, one locker key, and a dark blue RFID tag.",
                    "2026-12-06", "Canteen", "Claim Pending"
            );
            long earbudsId = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    staffId, "Found", "White Wireless Earbuds Case", "Electronics",
                    "Charging case found under row D seat 14 after the afternoon seminar. Serial number verification required at handover.",
                    "2026-12-04", "Lecture Hall A", "Approved"
            );
            long sleeveId = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    mayaId, "Lost", "Charcoal 14-inch Laptop Sleeve", "Bags & Accessories",
                    "Padded zip sleeve containing a compact USB-C charger and grey cleaning cloth. Last seen on the mezzanine lounge couch.",
                    "2026-12-03", "Student Union", "Open"
            );
            long calcId = conn.insert(
                    "INSERT INTO items (user_id, type, title, category, description, date, location, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    staffId, "Found", "Scientific Graphing Calculator", "Electronics",
                    "Black graphing calculator left on the front podium after the Calculus midterm. Has initials etched inside battery cover.",
                    "2026-12-02", "Science Auditorium", "Handed Over"
            );

            // Generate crisp sample PNG images for realistic visual cards
            saveSamplePng(conn, uploadsDir, bottleId, "sample-bottle.png", new Color(30, 41, 59), new Color(15, 23, 42), "BOTTLE", "Library - 2F");
            saveSamplePng(conn, uploadsDir, notebookId, "sample-notebook.png", new Color(37, 99, 235), new Color(30, 64, 175), "NOTEBOOK", "Lab Block");
            saveSamplePng(conn, uploadsDir, keychainId, "sample-keychain.png", new Color(217, 119, 6), new Color(146, 64, 14), "KEYCHAIN", "Canteen");
            saveSamplePng(conn, uploadsDir, earbudsId, "sample-earbuds.png", new Color(16, 185, 129), new Color(6, 95, 70), "EARBUDS", "Lecture Hall A");
            saveSamplePng(conn, uploadsDir, sleeveId, "sample-sleeve.png", new Color(71, 85, 105), new Color(30, 41, 59), "LAPTOP SLEEVE", "Student Union");
            saveSamplePng(conn, uploadsDir, calcId, "sample-calculator.png", new Color(99, 102, 241), new Color(67, 56, 202), "CALCULATOR", "Auditorium");

            // Seed sample claims across lifecycle states
            conn.insert(
                    "INSERT INTO claims (item_id, claimant_id, reason, claim_status, handover_note, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    keychainId, aaravId,
                    "The locker key is stamped #B-412 and the blue RFID fob is for Hostel Block B room 208.",
                    "Pending", null, "2026-12-06T14:20:00Z"
            );
            conn.insert(
                    "INSERT INTO claims (item_id, claimant_id, reason, claim_status, handover_note, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    earbudsId, mayaId,
                    "Serial ends in 9K4M. There is a tiny scratch near the USB-C port and the left bud has a medium silicone tip.",
                    "Approved",
                    "Collect at Student Welfare Desk (Admin Block Room 104), Mon-Fri 09:30-16:30. Bring your Campus ID.",
                    "2026-12-05T10:15:00Z"
            );
            conn.insert(
                    "INSERT INTO claims (item_id, claimant_id, reason, claim_status, handover_note, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    calcId, aaravId,
                    "Initials 'A.S.' etched inside battery cover, and memory contains saved Physics constants.",
                    "Handed Over",
                    "Verified Campus ID #STU-2026-118 and handed over at Admin Desk.",
                    "2026-12-03T11:00:00Z"
            );

            // Seed initial activity logs
            conn.insert("INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                    staffId, "Reported Found item #1: Black Insulated Water Bottle (Library)", "2026-12-06T09:10:00Z");
            conn.insert("INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                    aaravId, "Reported Lost item #2: Blue Spiral Lab Notebook (CS-204) (Lab Block)", "2026-12-05T16:40:00Z");
            conn.insert("INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                    mayaId, "Reported Found item #3: Brass Keychain with 3 Keys & Blue Fob (Canteen)", "2026-12-06T12:05:00Z");
            conn.insert("INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                    aaravId, "Submitted ownership claim #1 on item #3 (Brass Keychain with 3 Keys & Blue Fob)", "2026-12-06T14:20:00Z");
            conn.insert("INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                    adminId, "Approved claim #2 for item #4 (White Wireless Earbuds Case) and issued safe handover instructions", "2026-12-05T13:30:00Z");
            conn.insert("INSERT INTO activity_log (user_id, action, created_at) VALUES (?, ?, ?)",
                    adminId, "Confirmed safe handover for item #6 (Scientific Graphing Calculator) via claim #3", "2026-12-03T15:45:00Z");

            return null;
        });
    }

    private static void saveSamplePng(SqliteNative db, Path uploadsDir, long itemId, String filename,
                                      Color c1, Color c2, String label, String sublabel) {
        try {
            int w = 640;
            int h = 400;
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            g.setPaint(new GradientPaint(0, 0, c1, w, h, c2));
            g.fillRect(0, 0, w, h);

            // Subtle decorative geometric shapes
            g.setColor(new Color(255, 255, 255, 28));
            g.fillOval(-60, -60, 260, 260);
            g.fillOval(w - 180, h - 180, 280, 280);

            g.setColor(new Color(255, 255, 255, 45));
            g.drawRoundRect(28, 28, w - 56, h - 56, 28, 28);

            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 40));
            var fmTitle = g.getFontMetrics();
            int tx = (w - fmTitle.stringWidth(label)) / 2;
            g.drawString(label, tx, h / 2 - 4);

            g.setColor(new Color(255, 255, 255, 210));
            g.setFont(new Font("SansSerif", Font.PLAIN, 22));
            var fmSub = g.getFontMetrics();
            int sx = (w - fmSub.stringWidth(sublabel)) / 2;
            g.drawString(sublabel, sx, h / 2 + 36);

            g.dispose();
            Path out = uploadsDir.resolve(filename);
            ImageIO.write(img, "png", out.toFile());
            db.insert("INSERT INTO item_images (item_id, file_path) VALUES (?, ?)", itemId, "/uploads/" + filename);
        } catch (IOException ignored) {
        }
    }
}
