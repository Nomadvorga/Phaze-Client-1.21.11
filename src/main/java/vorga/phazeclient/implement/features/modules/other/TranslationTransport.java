package vorga.phazeclient.implement.features.modules.other;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Worker-only HTTP and JSON. Nothing in this class reads the client or its settings. */
final class TranslationTransport {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeTranslator");

    record Result(String detected, String text) {}

    private TranslationTransport() {}

    static Result translate(Translator.Key key, String text, String token) {
        return key.apify() ? translateApify(text, key.source(), key.target(), key.actor(), token)
                : translateGoogleDirect(text, key.source(), key.target());
    }

    private static Result translateGoogleDirect(String text, String source, String target) {
        try {
            String encoded = URLEncoder.encode(text, StandardCharsets.UTF_8);
            String slParam = (source == null || source.isEmpty()) ? "auto" : source;
            String urlStr = "https://translate.googleapis.com/translate_a/single"
                    + "?client=gtx"
                    + "&sl=" + URLEncoder.encode(slParam, StandardCharsets.UTF_8)
                    + "&tl=" + URLEncoder.encode(target, StandardCharsets.UTF_8)
                    + "&dt=t"
                    + "&q=" + encoded;
            URL url = URI.create(urlStr).toURL();
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            try {
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5_000);
                conn.setReadTimeout(8_000);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                        + "AppleWebKit/537.36 (KHTML, like Gecko) "
                        + "Chrome/126.0.0.0 Safari/537.36");
                conn.setInstanceFollowRedirects(true);
                int status = conn.getResponseCode();
                if (status != 200) {
                    LOG.warn("Google Translate returned HTTP {}", status);
                    return null;
                }
                String body = readAll(conn.getInputStream());
                JsonElement parsed = JsonParser.parseString(body);
                if (!parsed.isJsonArray()) {
                    return null;
                }
                JsonArray root = parsed.getAsJsonArray();
                StringBuilder sb = new StringBuilder();
                if (root.size() > 0 && root.get(0).isJsonArray()) {
                    JsonArray chunks = root.get(0).getAsJsonArray();
                    for (JsonElement chunkEl : chunks) {
                        if (!chunkEl.isJsonArray()) continue;
                        JsonArray chunk = chunkEl.getAsJsonArray();
                        if (chunk.size() == 0) continue;
                        JsonElement piece = chunk.get(0);
                        if (piece != null && piece.isJsonPrimitive()) {
                            sb.append(piece.getAsString());
                        }
                    }
                }
                String translated = sb.toString();
                String detected = "auto";
                if (root.size() >= 3 && root.get(2).isJsonPrimitive()) {
                    detected = root.get(2).getAsString();
                }
                return new Result(detected, translated);
            } finally {
                conn.disconnect();
            }
        } catch (java.io.IOException | RuntimeException t) {
            LOG.warn("Google Translate request failed: {}", t.getClass().getSimpleName());
            return null;
        }
    }
    private static Result translateApify(String text, String source, String target, String actor, String token) {
        try {
            if (token == null || token.isEmpty() || actor == null || actor.isEmpty()) {
                return null;
            }
            String urlStr = "https://api.apify.com/v2/acts/" + actor
                    + "/run-sync-get-dataset-items?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
            URL url = URI.create(urlStr).toURL();
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            try {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(60_000);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("Content-Type", "application/json");
                String slField = (source == null || source.isEmpty()) ? "auto" : source;
                JsonObject request = new JsonObject();
                request.addProperty("text", text);
                request.addProperty("sourceLanguage", slField);
                request.addProperty("targetLanguage", target);
                String payload = request.toString();
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                int status = conn.getResponseCode();
                if (status / 100 != 2) {
                    LOG.warn("Apify returned HTTP {}", status);
                    return null;
                }
                String body = readAll(conn.getInputStream());
                JsonElement parsed = JsonParser.parseString(body);
                if (!parsed.isJsonArray()) {
                    return null;
                }
                JsonArray items = parsed.getAsJsonArray();
                if (items.size() == 0 || !items.get(0).isJsonObject()) {
                    return null;
                }
                JsonObject item = items.get(0).getAsJsonObject();
                String translated = item.has("translatedText") && item.get("translatedText").isJsonPrimitive()
                        ? item.get("translatedText").getAsString()
                        : null;
                String detectedFull = item.has("sourceLanguage") && item.get("sourceLanguage").isJsonPrimitive()
                        ? item.get("sourceLanguage").getAsString()
                        : "auto";
                if (translated == null) {
                    return null;
                }
                return new Result(shortenLanguageName(detectedFull), translated);
            } finally {
                conn.disconnect();
            }
        } catch (java.io.IOException | RuntimeException t) {
            LOG.warn("Apify translation failed: {}", t.getClass().getSimpleName());
            return null;
        }
    }
    private static String shortenLanguageName(String full) {
        if (full == null) return "auto";
        String f = full.trim().toLowerCase(java.util.Locale.ROOT);
        switch (f) {
            case "english":            return "en";
            case "russian":            return "ru";
            case "ukrainian":          return "uk";
            case "belarusian":         return "be";
            case "spanish":            return "es";
            case "french":             return "fr";
            case "german":             return "de";
            case "italian":            return "it";
            case "portuguese":         return "pt";
            case "polish":             return "pl";
            case "turkish":            return "tr";
            case "chinese":
            case "chinese (simplified)":
            case "chinese (traditional)": return "zh-CN";
            case "japanese":           return "ja";
            case "korean":             return "ko";
            case "arabic":             return "ar";
            case "hindi":              return "hi";
            case "vietnamese":         return "vi";
            case "indonesian":         return "id";
            case "auto":
            case "":                   return "auto";
            default:
                return f.length() <= 3 ? f : f.substring(0, 3);
        }
    }
    private static String readAll(InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            int total = 0;
            while ((n = r.read(buf)) != -1) {
                sb.append(buf, 0, n);
                total += n;
                if (total > 262_144) {
                    throw new java.io.IOException("Translation exceeds size limit");
                }
            }
        }
        return sb.toString();
    }
}
