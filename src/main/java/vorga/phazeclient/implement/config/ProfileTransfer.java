package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static vorga.phazeclient.implement.config.JsonFiles.GSON;

/** Only detached documents cross the I/O boundary. Preserve the existing portable format. */
final class ProfileTransfer {
    private static final String PREFIX = "PHAZE1:";
    // Independent of the transport limit. Allow room for incompressible input and Base64 padding.
    static final int MAX_JSON_BYTES = 8 * 1024 * 1024;
    private static final int MAX_BASE64_CHARS = 2 * MAX_JSON_BYTES;

    private ProfileTransfer() {}

    static String encode(JsonObject document) {
        document.remove("imported");
        ConfigSharing.filterDocument(document);
        byte[] json = GSON.toJson(document).getBytes(StandardCharsets.UTF_8);
        if (json.length > MAX_JSON_BYTES) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(json);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return PREFIX + Base64.getEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    static JsonObject decode(String share) {
        String trimmed = share.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() > 1) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (!trimmed.startsWith(PREFIX) || trimmed.length() - PREFIX.length() > MAX_BASE64_CHARS) return null;
        byte[] gz = Base64.getDecoder().decode(trimmed.substring(PREFIX.length()));
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            byte[] json = in.readNBytes(MAX_JSON_BYTES + 1);
            if (json.length > MAX_JSON_BYTES) return null;
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(json)).toString();
            JsonObject parsed = GSON.fromJson(text, JsonObject.class);
            return parsed != null && JsonFiles.hasProfileStructure(parsed) ? parsed : null;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
