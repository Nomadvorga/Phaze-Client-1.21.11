package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerStream;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static vorga.phazeclient.base.util.MessengerLoopback.*;

/** Wire-level contracts kept independent of the service's reconnect and lifecycle scenarios. */
final class MessengerWireCases {
    private MessengerWireCases() {}

    static void run(Server server) throws Exception {
        bodyTimeout(server);
        headerTimeout(server);
        streamHeaders(server);
        fragmentedFrames(server);
        streamLimits(server);
    }

    private static void bodyTimeout(Server server) throws Exception {
        // Partial HTTP body, no EOF. A timed-out mutation must never be replayed.
        MessengerHttp http = server.http(5_000);
        var result = CompletableFuture.supplyAsync(() -> http.send("POST", "/api/chat/global/messages",
                "{}", "fixture", 500, null));
        try (Exchange post = server.next("POST /api/chat/global/messages")) {
            post.begin("application/json", "{");
            require(result.get(5, TimeUnit.SECONDS).status() == 599, "body deadline did not fail the request");
            post.awaitDisconnect();
        }
        server.verify();
    }

    private static void headerTimeout(Server server) throws Exception {
        MessengerService service = server.service(500, FAST);
        try {
            service.start();
            try (Exchange stalled = server.next("GET /api/chat/events");
                 Exchange pending = server.next("GET /api/chat/events")) {
                require(!service.isConnected(), "a header timeout cannot publish a connection");
                stop(service);
                // A late 200 response cannot restart a subscription after shutdown.
                pending.tryLateResponse();
                stalled.tryLateResponse();
            }
        } finally {
            service.stop();
        }
        server.verify();
    }

    private static void streamHeaders(Server server) throws Exception {
        AtomicInteger subscriptions = new AtomicInteger();
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        try (var session = new MessengerSession(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), ignored -> {}, ignored -> {});
             var stream = new MessengerStream(session, ignored -> {}, retry -> subscriptions.incrementAndGet(),
                     (event, data) -> events.add(event + ":" + data), new MessengerStream.Timing(1_000, 25, 15, 0))) {
            stream.start();
            for (String type : new String[]{null, "text/html", "text/event-stream-extra", "text/event-stream"}) {
                try (Exchange response = server.next("GET /api/chat/events")) {
                    if (type != null) response.http.getResponseHeaders().set("Content-Type", type);
                    if ("text/event-stream".equals(type)) response.http.getResponseHeaders().set("Content-Encoding", "br");
                    response.reply(200, "event: invalid\ndata: rejected\n\n");
                }
            }
            // A peer that never finishes a gzip header must not block the next subscription.
            try (Exchange stalled = server.next("GET /api/chat/events")) {
                stalled.http.getResponseHeaders().set("Content-Encoding", "gzip");
                stalled.http.getResponseHeaders().set("Content-Type", "text/event-stream");
                stalled.http.sendResponseHeaders(200, 0);
                stalled.http.getResponseBody().write(0x1f);
                stalled.http.getResponseBody().flush();
                try (Exchange compressed = server.next("GET /api/chat/events")) {
                    stalled.awaitDisconnect();
                    require(subscriptions.get() == 0 && events.isEmpty() && !stream.isConnected(),
                            "invalid SSE headers published a subscription or delivered events");
                    compressed.beginGzip("event: sample\ndata: привет\n\n");
                    require("sample:привет".equals(events.poll(5, TimeUnit.SECONDS))
                                    && subscriptions.get() == 1 && stream.isConnected(),
                            "gzip SSE must deliver UTF-8 before the response ends");
                    stream.close();
                    compressed.awaitDisconnect();
                }
            }
        }
        server.verify();
    }

    private static void fragmentedFrames(Server server) throws Exception {
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        try (var session = new MessengerSession(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), ignored -> {}, ignored -> {});
             var stream = new MessengerStream(session, ignored -> {}, retry -> {},
                     (event, data) -> events.add(event + ":" + data), FAST)) {
            stream.start();
            try (Exchange live = server.next("GET /api/chat/events")) {
                live.begin("text/event-stream", "\uFEFFevent: note\r");
                live.write("\ndata:  пробелы  \r\ndata\r\ndata: ");
                for (byte b : "🧭".getBytes(StandardCharsets.UTF_8)) {
                    live.http.getResponseBody().write(b);
                    live.http.getResponseBody().flush();
                }
                live.write("\r\n\r\n: keepalive\n\nid: 50\ndata: plain\n\nevent: \ndata: next\n\n");
                live.write("event: end\ndata: yes\n\nevent: stale\ndata: incomplete\n");
                until(() -> events.contains("end:yes"), "fragmented stream did not reach its final complete event");
            }
            try (Exchange next = server.next("GET /api/chat/events")) {
                next.begin("text/event-stream", "\n\nevent: end\ndata: reconnected\n\n");
                until(() -> events.contains("end:reconnected"), "stream did not resume");
                require(List.copyOf(events).equals(List.of("note: пробелы  \n\n🧭", "message:plain", "message:next",
                                "end:yes", "end:reconnected")),
                        "incorrect BOM, default event, whitespace or incomplete frame: " + events);
                stream.close();
                next.awaitDisconnect();
            }
        }
        server.verify();
    }

    private static void streamLimits(Server server) throws Exception {
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        int lineLimit = 256 * 1024;
        int dataLimit = 1024 * 1024;
        String line = "data:" + "x".repeat(lineLimit - 5);
        String prefix = "event: sample\r\n" + (line + "\r\n").repeat(4);
        String boundary = prefix + "data:" + "y".repeat(dataLimit - 4 * (lineLimit - 5 + 1));
        try (var session = new MessengerSession(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), ignored -> {}, ignored -> {});
             var stream = new MessengerStream(session, ignored -> {}, retry -> {}, (event, data) -> events.add(data), FAST)) {
            stream.start();
            // Keep both offending responses open. The 15s idle timeout exceeds next()'s 6s deadline.
            try (Exchange longLine = server.next("GET /api/chat/events")) {
                longLine.beginGzip("event: sample\n" + line + "!");
                try (Exchange largeEvent = server.next("GET /api/chat/events")) {
                    longLine.awaitDisconnect();
                    largeEvent.beginGzip(boundary + "!\n");
                    try (Exchange exact = server.next("GET /api/chat/events")) {
                        largeEvent.awaitDisconnect();
                        require(events.isEmpty(), "over-limit data escaped the old connection");
                        exact.beginGzip(boundary + "\r\n\r\n");
                        String data = events.poll(5, TimeUnit.SECONDS);
                        require(data != null && data.length() == dataLimit && data.lines().count() == 5,
                                "valid data at the line and event limits must be delivered intact");
                    }
                }
            }
            try (Exchange live = server.next("GET /api/chat/events")) {
                live.begin("text/event-stream", "event: sample\rdata: one\r");
                live.write("\ndata: two\r\r");
                require("one\ntwo".equals(events.poll(5, TimeUnit.SECONDS)), "CR and CRLF framing after reconnect");
                stream.close();
                live.awaitDisconnect();
            }
        }
        server.verify();
    }
}
