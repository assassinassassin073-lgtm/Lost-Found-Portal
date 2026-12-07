import app.Main;
import app.config.AppConfig;
import app.security.PasswordUtil;
import app.util.JsonUtil;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * End-to-end HTTP + SQLite integration tests for the Lost & Found Portal.
 */
public final class PortalIntegrationTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Path tempRoot = Files.createTempDirectory("lf-portal-test-");
        // Copy public assets to temp root for full static serving check
        Path srcPublic = Path.of("public");
        if (Files.isDirectory(srcPublic)) {
            copyDir(srcPublic, tempRoot.resolve("public"));
        }

        AppConfig config = new AppConfig(tempRoot, 0);
        try (Main.ServerHandle handle = Main.startServer(config)) {
            int port = handle.port();
            String base = "http://127.0.0.1:" + port;
            testPasswordHashing();
            testEndToEndFlows(base);
            System.out.println("ALL_INTEGRATION_TESTS_PASSED");
        } finally {
            deleteDir(tempRoot);
        }
    }

    private static void testPasswordHashing() {
        String h1 = PasswordUtil.hashPassword("CampusSecret#1");
        String h2 = PasswordUtil.hashPassword("CampusSecret#1");
        assertTrue(!h1.equals(h2), "Salted hashes must differ");
        assertTrue(h1.startsWith("pbkdf2$"), "Expected PBKDF2 hash format");
        assertTrue(PasswordUtil.verifyPassword("CampusSecret#1", h1), "Valid password must verify");
        assertTrue(!PasswordUtil.verifyPassword("WrongPass", h1), "Invalid password must fail");
    }

    @SuppressWarnings("unchecked")
    private static void testEndToEndFlows(String base) throws Exception {
        HttpClient anon = newClient();
        HttpClient studentA = newClient();
        HttpClient studentB = newClient();
        HttpClient admin = newClient();

        // 1. Check homepage & seeded public listings
        HttpResponse<String> homeRes = get(anon, base + "/");
        assertEq(200, homeRes.statusCode(), "Homepage status");
        assertTrue(homeRes.body().contains("Smart Item Recovery Portal"), "Homepage HTML content");

        HttpResponse<String> listRes = get(anon, base + "/api/items");
        assertEq(200, listRes.statusCode(), "Public items status");
        String rawPublicJson = listRes.body();
        assertTrue(!rawPublicJson.contains("@campus.edu"), "Public listing must never expose emails");
        assertTrue(!rawPublicJson.contains("password_hash"), "Public listing must never expose password hashes");
        assertTrue(!rawPublicJson.contains("#B-412"), "Public listing must never expose private claim reasons");

        Map<String, Object> listPayload = JsonUtil.parseObject(rawPublicJson);
        List<Map<String, Object>> seededItems = (List<Map<String, Object>>) listPayload.get("items");
        assertTrue(seededItems.size() >= 6, "Seeded items count >= 6");

        // 2. Search & Filter checks
        HttpResponse<String> filterRes = get(anon, base + "/api/items?q=Notebook&location=Lab+Block&type=Lost");
        assertEq(200, filterRes.statusCode(), "Filtered search status");
        List<Map<String, Object>> filtered = (List<Map<String, Object>>) JsonUtil.parseObject(filterRes.body()).get("items");
        assertEq(1, filtered.size(), "Filtered notebook count");
        assertTrue(filtered.get(0).get("title").toString().contains("Blue Spiral Lab Notebook"), "Expected notebook item");

        // 3. Unauthenticated protection checks
        assertEq(401, postJson(anon, base + "/api/items", Map.of("title", "Test")).statusCode(), "Anon POST /api/items -> 401");
        assertEq(401, get(anon, base + "/api/admin/claims").statusCode(), "Anon GET /api/admin/claims -> 401");

        // 4. Register Student A (attempting role=admin must downgrade to student)
        HttpResponse<String> regA = postJson(studentA, base + "/api/auth/register", Map.of(
                "name", "Jordan Patel",
                "email", "jordan.patel@campus.edu",
                "password", "Pass1234",
                "role", "admin"
        ));
        assertEq(201, regA.statusCode(), "Register student A");
        Map<String, Object> userA = (Map<String, Object>) JsonUtil.parseObject(regA.body()).get("user");
        assertEq("student", userA.get("role"), "Public registration must not grant admin role");

        // 5. RBAC: Student A blocked from admin routes (403)
        assertEq(403, get(studentA, base + "/api/admin/claims").statusCode(), "Student GET /api/admin/claims -> 403");
        assertEq(403, get(studentA, base + "/api/admin/logs").statusCode(), "Student GET /api/admin/logs -> 403");

        // 6. Image upload validation: reject spoofed .jpg containing HTML
        byte[] fakeHtml = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> badUpload = postMultipartItem(studentA, base + "/api/items",
                Map.of("type", "Found", "title", "Silver USB Drive", "category", "Electronics",
                        "description", "Found near printer station", "date", "2026-12-07", "location", "Library"),
                "evil.jpg", "image/jpeg", fakeHtml);
        assertEq(400, badUpload.statusCode(), "Spoofed image must be rejected with 400");

        // 7. Valid PNG upload succeeds
        byte[] validPng = createTinyPng();
        HttpResponse<String> goodUpload = postMultipartItem(studentA, base + "/api/items",
                Map.of("type", "Found", "title", "Silver USB-C Flash Drive", "category", "Electronics",
                        "description", "64GB metal drive left at Library print kiosk.", "date", "2026-12-07", "location", "Library"),
                "usb.png", "image/png", validPng);
        assertEq(201, goodUpload.statusCode(), "Valid PNG item creation");
        Map<String, Object> createdItem = (Map<String, Object>) JsonUtil.parseObject(goodUpload.body()).get("item");
        long newItemId = ((Number) createdItem.get("item_id")).longValue();
        List<String> imgs = (List<String>) createdItem.get("images");
        assertEq(1, imgs.size(), "Uploaded image attached");

        HttpResponse<byte[]> imgFetch = studentA.send(HttpRequest.newBuilder(URI.create(base + imgs.get(0))).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEq(200, imgFetch.statusCode(), "Uploaded image fetchable");
        assertEq("nosniff", imgFetch.headers().firstValue("X-Content-Type-Options").orElse(""), "nosniff header");

        // 8. Student B logs in & submits claim
        HttpResponse<String> loginB = postJson(studentB, base + "/api/auth/login", Map.of(
                "email", "maya.lin@campus.edu",
                "password", "Student@123"
        ));
        assertEq(200, loginB.statusCode(), "Student B login");

        HttpResponse<String> claimRes = postJson(studentB, base + "/api/claims", Map.of(
                "item_id", newItemId,
                "reason", "Drive label is LIN_THESIS and has a red lanyard loop attached."
        ));
        assertEq(201, claimRes.statusCode(), "Submit claim");
        long claimId = ((Number) ((Map<String, Object>) JsonUtil.parseObject(claimRes.body()).get("claim")).get("claim_id")).longValue();

        // Verify item transitioned to Claim Pending and public endpoint still hides claim reason
        HttpResponse<String> detailRes = get(anon, base + "/api/items/" + newItemId);
        assertEq(200, detailRes.statusCode(), "Get item detail");
        assertTrue(!detailRes.body().contains("LIN_THESIS"), "Public detail must hide private claim reason");
        assertEq("Claim Pending", ((Map<String, Object>) JsonUtil.parseObject(detailRes.body()).get("item")).get("status"), "Item status Claim Pending");

        // 9. Admin logs in, inspects private claim, approves, then confirms handover
        HttpResponse<String> adminLogin = postJson(admin, base + "/api/auth/login", Map.of(
                "email", "admin@campus.edu",
                "password", "Admin@123"
        ));
        assertEq(200, adminLogin.statusCode(), "Admin login");

        HttpResponse<String> adminClaims = get(admin, base + "/api/admin/claims");
        assertEq(200, adminClaims.statusCode(), "Admin claims queue");
        assertTrue(adminClaims.body().contains("LIN_THESIS"), "Admin sees private claim reason");
        assertTrue(adminClaims.body().contains("maya.lin@campus.edu"), "Admin sees claimant email privately");

        HttpResponse<String> approveRes = postJson(admin, base + "/api/admin/claims/" + claimId + "/approve", Map.of(
                "handover_note", "Pick up at Admin Room 104 with Student ID."
        ));
        assertEq(200, approveRes.statusCode(), "Approve claim");

        // Student B sees handover note in /api/claims/mine
        HttpResponse<String> myClaimsRes = get(studentB, base + "/api/claims/mine");
        assertEq(200, myClaimsRes.statusCode(), "My claims");
        assertTrue(myClaimsRes.body().contains("Admin Room 104"), "Claimant sees approved handover instruction");

        // Admin confirms safe handover
        HttpResponse<String> handoverRes = postJson(admin, base + "/api/admin/claims/" + claimId + "/handover", Map.of(
                "handover_note", "ID checked and handed over to Maya Lin."
        ));
        assertEq(200, handoverRes.statusCode(), "Confirm handover");

        HttpResponse<String> afterHandover = get(anon, base + "/api/items/" + newItemId);
        assertEq("Handed Over", ((Map<String, Object>) JsonUtil.parseObject(afterHandover.body()).get("item")).get("status"), "Item status Handed Over");

        // 10. Activity log records full lifecycle
        HttpResponse<String> logsRes = get(admin, base + "/api/admin/logs");
        assertEq(200, logsRes.statusCode(), "Admin logs");
        assertTrue(logsRes.body().contains("Confirmed safe handover for item #" + newItemId), "Activity log contains handover entry");
    }

    private static HttpClient newClient() {
        return HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .build();
    }

    private static HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> postJson(HttpClient client, String url, Map<String, Object> body) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(JsonUtil.stringify(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private static HttpResponse<String> postMultipartItem(
            HttpClient client, String url, Map<String, String> fields,
            String filename, String fileContentType, byte[] fileBytes) throws Exception {
        String boundary = "----TestBoundary7MA4YWxkTrZu0gW";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            baos.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            baos.write(("Content-Disposition: form-data; name=\"" + e.getKey() + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            baos.write((e.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        baos.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        baos.write(("Content-Disposition: form-data; name=\"image\"; filename=\"" + filename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        baos.write(("Content-Type: " + fileContentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        baos.write(fileBytes);
        baos.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        return client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(baos.toByteArray()))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private static byte[] createTinyPng() throws IOException {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 8, 8);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static void copyDir(Path src, Path dst) throws IOException {
        try (var stream = Files.walk(src)) {
            for (Path p : stream.toList()) {
                Path target = dst.resolve(src.relativize(p));
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target);
            }
        }
    }

    private static void deleteDir(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (var stream = Files.walk(dir)) {
            List<Path> paths = stream.sorted((a, b) -> b.compareTo(a)).toList();
            for (Path p : paths) Files.deleteIfExists(p);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("Assertion failed [" + msg + "]: expected=" + expected + ", actual=" + actual);
        }
    }
}
