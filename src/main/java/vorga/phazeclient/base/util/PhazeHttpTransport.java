package vorga.phazeclient.base.util;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.zip.GZIPInputStream;

/**
 * The common API transport used by the rules and messenger services.
 *
 * <p>{@link java.net.HttpURLConnection} can leave a Cloudflare response in a
 * half-read state on this client: the origin has already returned 200, but the
 * Java reader waits for a missing HTTP/1.1 terminator until its read timeout.
 * The newer client has a proper response-body publisher and lets us force
 * HTTP/1.1, avoiding that stale keep-alive/chunked-response interaction.
 */
final class PhazeHttpTransport {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    private PhazeHttpTransport() {
    }

    static HttpResponse<byte[]> send(HttpRequest request) throws IOException, InterruptedException {
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    static HttpResponse<java.io.InputStream> sendStream(HttpRequest request) throws IOException, InterruptedException {
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
    }

    static String body(HttpResponse<byte[]> response) throws IOException {
        byte[] bytes = response.body();
        if ("gzip".equalsIgnoreCase(response.headers().firstValue("Content-Encoding").orElse(null))) {
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(bytes));
                 ByteArrayOutputStream output = new ByteArrayOutputStream(bytes.length * 2)) {
                gzip.transferTo(output);
                bytes = output.toByteArray();
            }
        }
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    static HttpRequest.Builder request(URI uri, String method, String body, int timeoutMs) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Accept", "application/json")
                .header("Accept-Encoding", "gzip")
                .header("User-Agent", "PhazeClient-Messenger/3");
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json; charset=utf-8")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return request;
    }
}
