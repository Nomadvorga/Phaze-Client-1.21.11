package vorga.phazeclient.base.util;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class RemoteRulesRefreshChecks {
    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch presenceStarted = new CountDownLatch(1), releasePresence = new CountDownLatch(1);
        CountDownLatch firstA = new CountDownLatch(1), releaseA = new CountDownLatch(1);
        CountDownLatch firstB = new CountDownLatch(1), releaseB = new CountDownLatch(1);
        AtomicInteger visits = new AtomicInteger();
        server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
        server.createContext("/api/module-rules", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String blocked;
            if (query.startsWith("host=a&")) {
                int index = visits.incrementAndGet();
                if (index == 1) hold(firstA, releaseA);
                blocked = "a" + index;
            } else if (query.startsWith("host=b&")) {
                hold(firstB, releaseB);
                blocked = "b";
            } else {
                blocked = "menu";
            }
            reply(exchange, 200, """
                    {"blocked":["%s"],"allowed":[],"online":3,
                     "announcements":[{"id":1,"text":"news","chatEnabled":{}}]}
                    """.formatted(blocked));
        });
        server.createContext("/api/online-players", exchange -> {
            hold(presenceStarted, releasePresence);
            reply(exchange, 200, "[\"player1\",\"player2\"]");
        });
        server.createContext("/api/", exchange -> reply(exchange, 404, "{}"));
        server.start();
        System.setProperty("phaze.rules.api", "http://127.0.0.1:" + server.getAddress().getPort());
        System.setProperty("phaze.rules.adminToken", "local-test-only");
        RemoteRulesService rules = RemoteRulesService.getInstance();
        try {
            rules.start();
            require(presenceStarted.await(10, TimeUnit.SECONDS), "optional presence starts despite malformed announcement");
            require(rules.getBlockedModuleIds().equals(Set.of("menu")), "rules published before presence completes");
            rules.onJoin("a");
            require(firstA.await(5, TimeUnit.SECONDS), "a slow presence request cannot delay a join");
            require(rules.observeHost("b"), "a late server address triggers a refresh");
            require(firstB.await(5, TimeUnit.SECONDS), "the first request cannot block the new server");
            rules.onJoin("a");
            await(() -> rules.getBlockedModuleIds().equals(Set.of("a2")), "A to B to A publishes only the latest connection");
            releaseB.countDown();
            releaseA.countDown();
            releasePresence.countDown();
            require(!rules.observeHost("a"), "an ordinary tick does not enqueue a request");
            rules.onDisconnect();
            rules.onJoin("a");
            await(() -> rules.getBlockedModuleIds().equals(Set.of("a3")), "rejoining the same server requests fresh rules");
            rules.requestRefresh();
            await(() -> rules.getBlockedModuleIds().equals(Set.of("a4")), "a pushed refresh uses the current connection");
        } finally {
            releasePresence.countDown();
            releaseA.countDown();
            releaseB.countDown();
            rules.stop();
            server.stop(0);
        }
        System.out.println("Remote rules refresh checks passed");
    }

    private static void hold(CountDownLatch started, CountDownLatch release) throws IOException {
        started.countDown();
        try {
            if (!release.await(30, TimeUnit.SECONDS)) throw new IOException("test latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private static void await(BooleanSupplier condition, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            require(System.nanoTime() < deadline, message);
            Thread.sleep(10L);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
