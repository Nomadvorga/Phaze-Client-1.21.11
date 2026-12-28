package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static vorga.phazeclient.implement.config.JsonFiles.GSON;

/** Only detached documents cross the I/O boundary. Preserve the existing portable format. */
final class ProfileTransfer {
    private static final String PREFIX = "PHAZE1:";

    private ProfileTransfer() {}

    static String encode(JsonObject document) {
        document.remove("imported");
        ConfigSharing.filterDocument(document);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(GSON.toJson(document).getBytes(StandardCharsets.UTF_8));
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
        if (!trimmed.startsWith(PREFIX)) return null;
        byte[] gz = Base64.getDecoder().decode(trimmed.substring(PREFIX.length()));
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            return GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
