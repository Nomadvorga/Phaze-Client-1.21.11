package vorga.phazeclient.base.util;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Network-free transport retry tests against a tiny local HTTP endpoint. */
public final class PhazeHttpTransportChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        AtomicInteger retryStatuses = new AtomicInteger(2);
        AtomicInteger retryCalls = new AtomicInteger();
        AtomicInteger postStatuses = new AtomicInteger(1);
        AtomicInteger postCalls = new AtomicInteger();
        AtomicInteger rejectedCalls = new AtomicInteger();
        List<String> postBodies = new CopyOnWriteArrayList<>();
        CountDownLatch releaseStalledResponse = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "phaze-http-transport-check");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/retry", exchange -> {
            retryCalls.incrementAndGet();
            if (retryStatuses.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                reply(exchange, 503, "retry");
            } else {
                reply(exchange, 200, "ok");
            }
        });
        server.createContext("/post", exchange -> {
            postCalls.incrementAndGet();
            postBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (postStatuses.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                reply(exchange, 502, "retry");
            } else {
                reply(exchange, 201, "created");
            }
        });
        server.createContext("/rejected", exchange -> {
            rejectedCalls.incrementAndGet();
            reply(exchange, 429, "rate limited");
        });
        server.createContext("/stalled", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            try (var output = exchange.getResponseBody()) {
                output.write('x');
                output.flush();
                releaseStalledResponse.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            HttpResponse<byte[]> get = PhazeHttpTransport.sendRetrying(
                    PhazeHttpTransport.request(base.resolve("/retry"), "GET", null, 5_000).build());
            check(get.statusCode() == 200 && "ok".equals(text(get)),
                    "transient GET failures recover on a later attempt");
            check(retryCalls.get() == 3, "retryable status responses use the bounded retry count");

            HttpRequest postRequest = PhazeHttpTransport.request(
                    base.resolve("/post"), "POST", "stable-body", 5_000).build();
            HttpResponse<byte[]> post = PhazeHttpTransport.sendRetrying(postRequest);
            check(post.statusCode() == 201 && postCalls.get() == 2,
                    "an explicitly retryable idempotent POST recovers after a transient response");
            check(postBodies.equals(List.of("stable-body", "stable-body")),
                    "the same request body is preserved across retries");

            HttpResponse<byte[]> rejected = PhazeHttpTransport.sendRetrying(
                    PhazeHttpTransport.request(base.resolve("/rejected"), "GET", null, 5_000).build());
            check(rejected.statusCode() == 429 && rejectedCalls.get() == 1,
                    "client rate-limit responses are not retried");
            long start = System.nanoTime();
            try {
                PhazeHttpTransport.sendFresh(PhazeHttpTransport.request(
                        base.resolve("/stalled"), "GET", null, 300).build());
                throw new AssertionError("a stalled response body must time out");
            } catch (java.net.http.HttpTimeoutException expected) {
                check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 2_000,
                        "a body stalled after headers is cancelled within the whole-response deadline");
            }
        } finally {
            releaseStalledResponse.countDown();
            server.stop(0);
        }
        System.out.println("Phaze HTTP transport checks passed: " + checks);
    }

    private static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
        checks++;
    }
}
