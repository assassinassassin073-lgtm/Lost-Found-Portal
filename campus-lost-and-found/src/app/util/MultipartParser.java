package app.util;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Binary-safe multipart/form-data parser for form fields and file uploads.
 */
public final class MultipartParser {
    private MultipartParser() {}

    public record UploadedFile(String fieldName, String filename, String contentType, byte[] data) {}

    public record MultipartData(Map<String, String> fields, List<UploadedFile> files) {
        public UploadedFile firstFile(String fieldName) {
            for (UploadedFile f : files) {
                if (fieldName.equals(f.fieldName()) && f.data().length > 0) {
                    return f;
                }
            }
            return null;
        }
    }

    public static String extractBoundary(String contentType) {
        if (contentType == null) return null;
        for (String part : contentType.split(";")) {
            String trimmed = part.trim();
            if (trimmed.toLowerCase().startsWith("boundary=")) {
                String b = trimmed.substring("boundary=".length()).trim();
                if (b.startsWith("\"") && b.endsWith("\"") && b.length() >= 2) {
                    b = b.substring(1, b.length() - 1);
                }
                return b;
            }
        }
        return null;
    }

    public static MultipartData parse(byte[] body, String boundary) {
        if (boundary == null || boundary.isBlank()) {
            throw new IllegalArgumentException("Missing multipart boundary");
        }
        byte[] delimiter = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        byte[] headerSep = new byte[]{'\r', '\n', '\r', '\n'};

        Map<String, String> fields = new LinkedHashMap<>();
        List<UploadedFile> files = new ArrayList<>();

        int pos = indexOf(body, delimiter, 0);
        if (pos < 0) {
            throw new IllegalArgumentException("Invalid multipart payload");
        }

        while (pos >= 0) {
            int afterDelim = pos + delimiter.length;
            if (afterDelim + 1 < body.length && body[afterDelim] == '-' && body[afterDelim + 1] == '-') {
                break; // End boundary --boundary--
            }
            if (afterDelim + 1 < body.length && body[afterDelim] == '\r' && body[afterDelim + 1] == '\n') {
                afterDelim += 2;
            } else if (afterDelim < body.length && body[afterDelim] == '\n') {
                afterDelim += 1;
            }

            int headersEnd = indexOf(body, headerSep, afterDelim);
            if (headersEnd < 0) break;

            String headersRaw = new String(body, afterDelim, headersEnd - afterDelim, StandardCharsets.UTF_8);
            int contentStart = headersEnd + 4;

            int nextDelim = indexOf(body, delimiter, contentStart);
            if (nextDelim < 0) break;

            int contentEnd = nextDelim;
            if (contentEnd >= 2 && body[contentEnd - 2] == '\r' && body[contentEnd - 1] == '\n') {
                contentEnd -= 2;
            } else if (contentEnd >= 1 && body[contentEnd - 1] == '\n') {
                contentEnd -= 1;
            }

            String name = null;
            String filename = null;
            String partContentType = null;

            for (String line : headersRaw.split("\r?\n")) {
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String hName = line.substring(0, colon).trim().toLowerCase();
                String hVal = line.substring(colon + 1).trim();
                if ("content-disposition".equals(hName)) {
                    name = extractQuotedParam(hVal, "name");
                    filename = extractQuotedParam(hVal, "filename");
                } else if ("content-type".equals(hName)) {
                    partContentType = hVal;
                }
            }

            if (name != null) {
                byte[] partBytes = Arrays.copyOfRange(body, contentStart, Math.max(contentStart, contentEnd));
                if (filename != null) {
                    if (!filename.isBlank() || partBytes.length > 0) {
                        files.add(new UploadedFile(name, filename, partContentType, partBytes));
                    }
                } else {
                    fields.put(name, new String(partBytes, StandardCharsets.UTF_8));
                }
            }
            pos = nextDelim;
        }

        return new MultipartData(fields, files);
    }

    private static String extractQuotedParam(String header, String paramName) {
        String needle = paramName + "=\"";
        int idx = header.indexOf(needle);
        if (idx < 0) return null;
        int start = idx + needle.length();
        int end = header.indexOf('"', start);
        if (end < 0) return null;
        return header.substring(start, end);
    }

    private static int indexOf(byte[] haystack, byte[] needle, int fromIndex) {
        outer:
        for (int i = fromIndex; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }
}
