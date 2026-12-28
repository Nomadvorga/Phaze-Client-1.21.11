package vorga.phazeclient.base.util;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLSession;
import java.util.zip.GZIPInputStream;

public final class PhazeHttpTransport {
    private static final int MAX_RETRIES = 3;
    private static HttpClient shared;
    private static volatile boolean stopped;

    private static synchronized HttpClient shared() throws IOException {
        if (stopped) throw new IOException("HTTP transport closed");
        if (shared == null) shared = newClient(HttpClient.Version.HTTP_1_1);
        return shared;
    }

    /** Called by the client owner only after the stream, rules and messenger have stopped. */
    public static synchronized void shutdown() {
        stopped = true;
        if (shared != null) {
            shared.shutdownNow();
            shared = null;
        }
    }

    private PhazeHttpTransport() {
    }

    static HttpResponse<byte[]> send(HttpRequest request) throws IOException, InterruptedException {
        return sendBounded(shared(), request);
    }

    static HttpResponse<byte[]> sendFresh(HttpRequest request) throws IOException, InterruptedException {
        return sendFresh(request, HttpClient.Version.HTTP_1_1);
    }

    static HttpResponse<byte[]> sendFresh(HttpRequest request, HttpClient.Version version)
            throws IOException, InterruptedException {
        HttpClient client = newClient(version);
        try {
            return sendBounded(client, request);
        } finally {
            client.shutdownNow();
        }
    }

    static HttpResponse<byte[]> sendRetrying(HttpRequest request) throws IOException, InterruptedException {
        IOException last = null;
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            if (stopped) throw new IOException("HTTP transport closed");
            HttpClient.Version version = attempt < 2
                    ? HttpClient.Version.HTTP_1_1 : HttpClient.Version.HTTP_2;
            try {
                HttpResponse<byte[]> response;
                if (attempt == 0) {
                    response = sendBounded(shared(), request);
                } else {
                    response = sendFresh(request, version);
                }
                if (response.statusCode() >= 200 && response.statusCode() < 300) body(response);
                if (!retryableStatus(response.statusCode()) || attempt + 1 >= MAX_RETRIES) return response;
            } catch (IOException failure) {
                last = failure;
                if (attempt + 1 >= MAX_RETRIES) throw failure;
            }
            if (attempt + 1 < MAX_RETRIES) {
                try {
                    TimeUnit.MILLISECONDS.sleep(250L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
            }
        }
        throw last == null ? new IOException("HTTP request failed") : last;
    }

    private static HttpResponse<byte[]> sendBounded(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        var future = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return future.get(request.timeout().orElse(Duration.ofSeconds(15)).toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new HttpTimeoutException("response body deadline exceeded");
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            throw interrupted;
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IOException("HTTP request failed", cause);
        }
    }

    static HttpResponse<java.io.InputStream> sendStream(HttpRequest request) throws IOException, InterruptedException {
        HttpClient client = newClient(HttpClient.Version.HTTP_1_1);
        try {
            HttpResponse<java.io.InputStream> response = client.send(
                    request, HttpResponse.BodyHandlers.ofInputStream());
            return new OwnedStreamResponse(response, client);
        } catch (IOException | InterruptedException failure) {
            client.shutdownNow();
            throw failure;
        }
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

    private static HttpClient newClient(HttpClient.Version version) throws IOException {
        if (stopped) throw new IOException("HTTP transport closed");
        return HttpClient.newBuilder()
                .version(version)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    private static final class OwnedStreamResponse implements HttpResponse<java.io.InputStream> {
        private final HttpResponse<java.io.InputStream> delegate;
        private final java.io.InputStream body;

        private OwnedStreamResponse(HttpResponse<java.io.InputStream> delegate, HttpClient client) {
            this.delegate = delegate;
            this.body = new java.io.FilterInputStream(delegate.body()) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        client.shutdownNow();
                    }
                }
            };
        }

        @Override
        public int statusCode() {
            return delegate.statusCode();
        }

        @Override
        public HttpRequest request() {
            return delegate.request();
        }

        @Override
        public Optional<HttpResponse<java.io.InputStream>> previousResponse() {
            return delegate.previousResponse();
        }

        @Override
        public java.net.http.HttpHeaders headers() {
            return delegate.headers();
        }

        @Override
        public java.io.InputStream body() {
            return body;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return delegate.sslSession();
        }

        @Override
        public URI uri() {
            return delegate.uri();
        }

        @Override
        public HttpClient.Version version() {
            return delegate.version();
        }
    }

    static boolean retryableStatus(int status) {
        return status == 408 || status == 425 || status == 500 || status == 502
                || status == 503 || status == 504;
    }
}
