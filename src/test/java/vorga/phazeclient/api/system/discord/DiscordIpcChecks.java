package vorga.phazeclient.api.system.discord;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.api.system.discord.utils.DiscordRichPresence;
import vorga.phazeclient.api.system.discord.utils.RPCButton;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class DiscordIpcChecks {
    private static int checks;
    private enum Reply { OK, ERROR, BLOCK, BAD_JSON, BAD_LENGTH, CLOSE, EOF }

    public static void main(String[] args) throws Exception {
        serialization();
        handshakeAndActivity();
        rejectedAndBrokenReplies();
        reconnectAfterTimeout();
        nonBlockingClose();
        missingDiscord();
        closeDuringOpen();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("Discord-IPC-Timeout") || thread.getName().equals("Discord-IPC-Close")) {
                thread.join(2000);
                check(!thread.isAlive(), "IPC worker leaked: " + thread.getName());
            }
        }
        System.out.println("Discord IPC checks passed: " + checks);
    }

    private static void serialization() {
        DiscordRichPresence presence = new DiscordRichPresence.Builder()
                .setDetails("Играю на сервере 👋").setState("В измерении overworld")
                .setStartTimestamp(123L).setEndTimestamp(456L)
                .setLargeImage("https://example.invalid/large.gif", "Phaze Client")
                .setSmallImage("small", "Small image")
                .setButtons(new RPCButton("Первый", "https://example.invalid/1"),
                        new RPCButton("Second", "https://example.invalid/2")).build();
        JsonObject json = presence.toJson();
        check(json.get("details").getAsString().equals("Играю на сервере 👋"), "Unicode details");
        check(json.getAsJsonObject("timestamps").get("start").getAsLong() == 123L, "start timestamp");
        check(json.getAsJsonObject("timestamps").get("end").getAsLong() == 456L, "end timestamp");
        check(json.getAsJsonObject("assets").get("large_text").getAsString().equals("Phaze Client"), "large image");
        check(json.getAsJsonObject("assets").get("small_image").getAsString().equals("small"), "small image");
        check(json.getAsJsonArray("buttons").size() == 2, "both buttons");
        check(!new DiscordRichPresence.Builder().build().toJson().has("timestamps"), "elapsed time Off");
        check(!new DiscordRichPresence.Builder().build().toJson().has("buttons"), "empty buttons omitted");
        check(new DiscordRichPresence.Builder().setDetails("x".repeat(200)).build().details.length() == 128,
                "existing details limit");
    }

    private static void handshakeAndActivity() throws Exception {
        FakePipe pipe = new FakePipe();
        pipe.ping = true;
        AtomicReference<DiscordIpcClient.User> ready = new AtomicReference<>();
        AtomicInteger attempts = new AtomicInteger();
        try (DiscordIpcClient client = new DiscordIpcClient("123456789", ready::set, index -> {
            attempts.incrementAndGet();
            if (index != 3) throw new IOException("No pipe");
            return pipe;
        }, 1000)) {
            check(client.connect(), "connects to a later pipe");
            check(attempts.get() == 4, "scans IPC indices");
            check(pipe.handshake.get("v").getAsInt() == 1, "protocol version");
            check(pipe.handshake.get("client_id").getAsString().equals("123456789"), "application id");
            check(ready.get().username().equals("Display name"), "READY display name");
            check(ready.get().id().equals("42") && ready.get().avatar().equals("avatar"), "READY user metadata");
            check(pipe.pongReceived, "PING answered with identical PONG payload");
            client.setActivity(new DiscordRichPresence.Builder().setDetails("Привет 👋").build());
            JsonObject command = pipe.commands.getFirst();
            check(command.get("cmd").getAsString().equals("SET_ACTIVITY"), "activity command");
            check(command.getAsJsonObject("args").get("pid").getAsLong() == ProcessHandle.current().pid(), "current pid");
            check(command.getAsJsonObject("args").getAsJsonObject("activity").get("details").getAsString()
                    .equals("Привет 👋"), "UTF-8 byte length and payload");
            client.setActivity(null);
            check(pipe.commands.get(1).getAsJsonObject("args").get("activity").isJsonNull(), "clear activity");
            check(!command.get("nonce").getAsString().equals(pipe.commands.get(1).get("nonce").getAsString()),
                    "unique command nonces");
            check(client.isConnected(), "unrelated nonce responses do not break connection");
        }
    }

    private static void rejectedAndBrokenReplies() throws Exception {
        FakePipe rejected = new FakePipe();
        try (DiscordIpcClient client = client(rejected, 1000)) {
            check(client.connect(), "connect before activity rejection");
            rejected.reply = Reply.ERROR;
            try {
                client.setActivity(new DiscordRichPresence.Builder().setDetails("0").build());
                throw new AssertionError("expected rejected activity");
            } catch (DiscordIpcClient.ActivityRejected expected) {
                check(client.isConnected(), "rejected edit keeps IPC connected");
            }
            rejected.reply = Reply.OK;
            client.setActivity(new DiscordRichPresence.Builder().setDetails("plains").build());
            check(rejected.commands.size() == 2, "biome update accepted on the same pipe");
        }
        for (Reply reply : List.of(Reply.ERROR, Reply.BAD_JSON, Reply.BAD_LENGTH, Reply.CLOSE, Reply.EOF)) {
            FakePipe pipe = new FakePipe();
            try (DiscordIpcClient client = client(pipe, 1000)) {
                check(client.connect(), "connect before " + reply);
                pipe.reply = reply;
                try {
                    client.setActivity(null);
                    throw new AssertionError("Expected failure for " + reply);
                } catch (IOException expected) {
                    check(!client.isConnected(), "disconnects on " + reply);
                }
            }
        }
    }

    private static void reconnectAfterTimeout() throws Exception {
        FakePipe first = new FakePipe(), second = new FakePipe();
        AtomicInteger connections = new AtomicInteger();
        try (DiscordIpcClient client = new DiscordIpcClient("123", user -> { }, index -> {
            if (index != 0) throw new IOException("No pipe");
            return connections.getAndIncrement() == 0 ? first : second;
        }, 150)) {
            check(client.connect(), "connect before timeout");
            first.reply = Reply.BLOCK;
            long start = System.nanoTime();
            try {
                client.setActivity(null);
                throw new AssertionError("Expected deadline failure");
            } catch (IOException expected) {
                check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 2000, "blocked read deadline");
                check(!client.isConnected(), "timeout resets connected state");
            }
            check(client.connect(), "reconnect after timeout");
            client.setActivity(null);
            check(client.isConnected() && second.commands.size() == 1, "new connection accepts commands");
            client.disconnect();
            check(!client.isConnected(), "explicit disconnect permits recovery");
        }
    }

    private static void nonBlockingClose() throws Exception {
        FakePipe pipe = new FakePipe();
        pipe.delayClose = new CountDownLatch(1);
        DiscordIpcClient client = client(pipe, 10_000);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { client.setActivity(null); }
            catch (Throwable error) { failure.set(error); }
        }, "Discord-IPC-Test");
        worker.setDaemon(true);
        try {
            check(client.connect(), "connect before blocked shutdown");
            pipe.reply = Reply.BLOCK;
            worker.start();
            check(pipe.commandWritten.await(2, TimeUnit.SECONDS), "worker blocked waiting for reply");
            long start = System.nanoTime();
            client.close();
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            check(millis < 250, "close never waits for the pipe: " + millis + " ms");
            check(!client.isConnected(), "closed state changes immediately");
            check(!client.connect(), "shutdown cannot reopen a pipe");
        } finally {
            pipe.delayClose.countDown();
            client.close();
            worker.join(2000);
        }
        check(!worker.isAlive() && failure.get() instanceof IOException, "blocked request exits after pipe closure");
    }

    private static void closeDuringOpen() throws Exception {
        FakePipe pipe = new FakePipe();
        var opening = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var published = new AtomicInteger();
        var client = new DiscordIpcClient("123", user -> published.incrementAndGet(), index -> {
            opening.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("blocked open");
            } catch (InterruptedException interrupted) {
                throw new IOException(interrupted);
            }
            return pipe;
        }, 5_000);
        Thread worker = Thread.ofPlatform().daemon().start(client::connect);
        try {
            check(opening.await(5, TimeUnit.SECONDS), "connector entered");
        } finally {
            client.close();
            release.countDown();
        }
        worker.join(2000);
        check(!worker.isAlive() && pipe.closed && !client.isConnected() && published.get() == 0,
                "late pipe closed without publishing READY");
    }

    private static void missingDiscord() {
        AtomicInteger attempts = new AtomicInteger();
        try (DiscordIpcClient client = new DiscordIpcClient("123", user -> { }, index -> {
            attempts.incrementAndGet();
            throw new IOException("Discord is not running");
        }, 1000)) {
            check(!client.connect() && !client.isConnected(), "missing Discord is harmless");
            check(attempts.get() == 10, "all supported IPC indices tried");
        }
    }

    private static DiscordIpcClient client(FakePipe pipe, long timeout) {
        return new DiscordIpcClient("123", user -> { }, index -> {
            if (index == 0) return pipe;
            throw new IOException("No pipe");
        }, timeout);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static final class FakePipe implements DiscordIpcClient.Transport {
        private final BlockingQueue<Integer> input = new LinkedBlockingQueue<>();
        private final List<JsonObject> commands = new ArrayList<>();
        private final CountDownLatch commandWritten = new CountDownLatch(1);
        private final byte[] pingPayload = { 0, 1, -1, 42 };
        private volatile Reply reply = Reply.OK;
        private volatile boolean closed;
        private CountDownLatch delayClose;
        private JsonObject handshake;
        private boolean ping, pongReceived;

        @Override
        public void readFully(byte[] bytes) throws IOException {
            try {
                for (int index = 0; index < bytes.length; index++) {
                    if (closed) throw new EOFException("Closed pipe");
                    int value = input.take();
                    if (value < 0) throw new EOFException("Closed pipe");
                    bytes[index] = (byte) value;
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
        }

        @Override
        public void write(byte[] bytes) throws IOException {
            if (closed) throw new EOFException("Closed pipe");
            ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int opcode = buffer.getInt(), size = buffer.getInt();
            if (size != bytes.length - 8) throw new IOException("Incorrect UTF-8 frame size");
            byte[] payload = Arrays.copyOfRange(bytes, 8, bytes.length);
            if (opcode == 4) {
                pongReceived = Arrays.equals(payload, pingPayload);
                return;
            }
            JsonObject root = JsonParser.parseString(new String(payload, StandardCharsets.UTF_8)).getAsJsonObject();
            if (opcode == 0) {
                handshake = root;
                if (ping) frame(3, pingPayload);
                frame(1, "{\"evt\":\"READY\",\"data\":{\"user\":{\"username\":\"name\",\"global_name\":\"Display name\",\"id\":\"42\",\"avatar\":\"avatar\"}}}");
                return;
            }
            commands.add(root);
            commandWritten.countDown();
            switch (reply) {
                case BLOCK -> { }
                case BAD_JSON -> frame(1, "not json");
                case BAD_LENGTH -> raw(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(2_000_000).array());
                case CLOSE -> frame(2, "{}");
                case EOF -> close();
                default -> {
                    frame(1, "{\"nonce\":\"unrelated\",\"evt\":\"ERROR\"}");
                    JsonObject response = new JsonObject();
                    response.addProperty("nonce", root.get("nonce").getAsString());
                    if (reply == Reply.ERROR) response.addProperty("evt", "ERROR");
                    frame(1, response.toString());
                }
            }
        }

        private void frame(int opcode, String text) { frame(opcode, text.getBytes(StandardCharsets.UTF_8)); }
        private void frame(int opcode, byte[] payload) {
            raw(ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(opcode).putInt(payload.length).put(payload).array());
        }
        private void raw(byte[] bytes) { for (byte value : bytes) input.add(Byte.toUnsignedInt(value)); }

        @Override
        public void close() throws IOException {
            if (delayClose != null) {
                try { delayClose.await(); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException(error); }
            }
            closed = true;
            input.offer(-1);
        }
    }
}
