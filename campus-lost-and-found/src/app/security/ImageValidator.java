package app.security;

import app.config.AppConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Validates uploaded image files using extension, declared MIME type, size limit,
 * and binary magic-byte signatures to reject spoofed or unsupported uploads safely.
 */
public final class ImageValidator {
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "webp");
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/pjpeg", "image/png", "image/gif", "image/webp"
    );

    private ImageValidator() {}

    public record ValidatedImage(String extension, String mimeType, byte[] bytes) {}

    public static ValidatedImage validate(String originalFilename, String contentType, byte[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Uploaded image file is empty.");
        }
        if (data.length > AppConfig.MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("Image exceeds maximum allowed size of 5 MB.");
        }

        String ext = extractExtension(originalFilename);
        if (ext == null || !ALLOWED_EXTENSIONS.contains(ext)) {
            throw new IllegalArgumentException("Unsupported file type. Allowed formats: JPG, PNG, GIF, WEBP.");
        }

        if (contentType != null && !contentType.isBlank()) {
            String normalizedMime = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED_MIME_TYPES.contains(normalizedMime)) {
                throw new IllegalArgumentException("Unsupported image MIME type: " + normalizedMime);
            }
        }

        String detectedType = detectMagicBytes(data);
        if (detectedType == null) {
            throw new IllegalArgumentException("Invalid or corrupted image content. Unsupported file signature.");
        }

        // Ensure extension matches detected signature family
        boolean compatible = switch (detectedType) {
            case "image/jpeg" -> ext.equals("jpg") || ext.equals("jpeg");
            case "image/png" -> ext.equals("png");
            case "image/gif" -> ext.equals("gif");
            case "image/webp" -> ext.equals("webp");
            default -> false;
        };
        if (!compatible) {
            throw new IllegalArgumentException("File extension does not match actual image format (" + detectedType + ").");
        }

        String normalizedExt = switch (detectedType) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            default -> ext;
        };

        return new ValidatedImage(normalizedExt, detectedType, data);
    }

    public static String saveValidatedImage(Path uploadsDir, ValidatedImage image) throws IOException {
        Files.createDirectories(uploadsDir);
        String safeFileName = UUID.randomUUID() + "." + image.extension();
        Path target = uploadsDir.resolve(safeFileName).normalize();
        if (!target.startsWith(uploadsDir.normalize())) {
            throw new SecurityException("Invalid upload path");
        }
        Files.write(target, image.bytes());
        return "/uploads/" + safeFileName;
    }

    private static String extractExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return null;
        }
        int slash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        String base = slash >= 0 ? filename.substring(slash + 1) : filename;
        int dot = base.lastIndexOf('.');
        if (dot <= 0 || dot == base.length() - 1) {
            return null;
        }
        return base.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String detectMagicBytes(byte[] d) {
        // JPEG: FF D8 FF
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (d.length >= 8
                && (d[0] & 0xFF) == 0x89 && d[1] == 0x50 && d[2] == 0x4E && d[3] == 0x47
                && d[4] == 0x0D && d[5] == 0x0A && d[6] == 0x1A && d[7] == 0x0A) {
            return "image/png";
        }
        // GIF: GIF87a or GIF89a
        if (d.length >= 6 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F' && d[3] == '8'
                && (d[4] == '7' || d[4] == '9') && d[5] == 'a') {
            return "image/gif";
        }
        // WEBP: RIFF....WEBP
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
            return "image/webp";
        }
        return null;
    }
}
