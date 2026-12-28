package vorga.phazeclient.api.system.discord;

import vorga.phazeclient.api.system.logging.FailureNotice;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.api.system.discord.utils.DiscordRichPresence;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class DiscordIpcClient implements AutoCloseable {
    private static final int HANDSHAKE = 0, FRAME = 1, CLOSE = 2, PING = 3, PONG = 4;
    private static final int MAX_FRAME_BYTES = 1024 * 1024;
    private static final int MAX_SKIPPED_FRAMES = 64;

    interface Transport extends Closeable {
        void readFully(byte[] bytes) throws IOException;
        void write(byte[] bytes) throws IOException;
    }

    @FunctionalInterface
    interface Connector {
        Transport open(int index) throws IOException;
    }

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("Discord-IPC-Timeout").daemon().factory());
    private final ExecutorService closer = Executors.newThreadPerTaskExecutor(
            Thread.ofPlatform().name("Discord-IPC-Close").daemon().factory());

    private final String clientId;
    private final Consumer<User> readyHandler;
    private final Connector connector;
    private final long timeoutMillis;
    private final Object ioLock = new Object();
    private final Object stateLock = new Object();
    private volatile Transport pipe;
    private volatile boolean connected;
    private boolean closed;

    DiscordIpcClient(String clientId, Consumer<User> readyHandler) {
        this(clientId, readyHandler, DiscordIpcClient::openWindowsPipe, 5000);
    }

    DiscordIpcClient(String clientId, Consumer<User> readyHandler, Connector connector, long timeoutMillis) {
        this.clientId = clientId;
        this.readyHandler = readyHandler;
        this.connector = connector;
        this.timeoutMillis = timeoutMillis;
    }

    private static Transport openWindowsPipe(int index) throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            throw new IOException("Discord IPC transport requires Windows");
        }
        RandomAccessFile file = new RandomAccessFile("\\\\.\\pipe\\discord-ipc-" + index, "rw");
        return new Transport() {
            public void readFully(byte[] bytes) throws IOException { file.readFully(bytes); }
            public void write(byte[] bytes) throws IOException { file.write(bytes); }
            public void close() throws IOException { file.close(); }
        };
    }

    boolean connect() {
        synchronized (stateLock) { if (closed) return false; }
        synchronized (ioLock) {
            if (connected) return true;
            for (int index = 0; index < 10; index++) {
                synchronized (stateLock) { if (closed) return false; }
                Transport candidate = null;
                try {
                    candidate = connector.open(index);
                    boolean accepted;
                    synchronized (stateLock) {
                        accepted = !closed;
                        if (accepted) pipe = candidate;
                    }
                    if (!accepted) {
                        // close() already closed admission while open() was in progress.
                        closeTransport(candidate);
                        return false;
                    }
                    Transport current = candidate;
                    var deadline = deadline(current);
                    try {
                        JsonObject handshake = new JsonObject();
                        handshake.addProperty("v", 1);
                        handshake.addProperty("client_id", clientId);
                        write(current, HANDSHAKE, handshake.toString().getBytes(StandardCharsets.UTF_8));
                        JsonObject ready = await(current, null);
                        JsonObject data = ready.getAsJsonObject("data");
                        JsonObject user = data == null ? null : data.getAsJsonObject("user");
                        if (user == null) throw new IOException("Discord READY is missing user data");
                        String name = string(user, "global_name");
                        if (name.isEmpty()) name = string(user, "username");
                        synchronized (stateLock) {
                            if (closed || pipe != current) throw new IOException("Discord IPC handshake timed out");
                            connected = true;
                            readyHandler.accept(new User(name, string(user, "id"), string(user, "avatar")));
                        }
                        System.out.println("[Phaze] Discord IPC connected (discord-ipc-" + index + ")");
                        return true;
                    } finally {
                        deadline.cancel(false);
                    }
                } catch (IOException | RuntimeException error) {
                    if (candidate != null) disconnect(candidate);
                }
            }
            return false;
        }
    }

    boolean isConnected() { return connected; }

    static final class ActivityRejected extends IOException {
        ActivityRejected(String message) { super(message); }
    }

    void setActivity(DiscordRichPresence presence) throws IOException {
        synchronized (ioLock) {
            Transport current = pipe;
            if (!connected || current == null) throw new IOException("Discord IPC is not connected");
            String nonce = UUID.randomUUID().toString();
            JsonObject command = new JsonObject();
            command.addProperty("cmd", "SET_ACTIVITY");
            command.addProperty("nonce", nonce);
            JsonObject args = new JsonObject();
            args.addProperty("pid", ProcessHandle.current().pid());
            args.add("activity", presence == null ? JsonNull.INSTANCE : presence.toJson());
            command.add("args", args);
            var deadline = deadline(current);
            try {
                write(current, FRAME, command.toString().getBytes(StandardCharsets.UTF_8));
                await(current, nonce);
                if (pipe != current || !connected) throw new IOException("Discord IPC command timed out");
            } catch (ActivityRejected rejected) {
                if (presence == null) disconnect(current);
                throw rejected;
            } catch (IOException | RuntimeException error) {
                disconnect(current);
                if (error instanceof IOException io) throw io;
                throw new IOException("Malformed Discord IPC response", error);
            } finally {
                deadline.cancel(false);
            }
        }
    }

    private ScheduledFuture<?> deadline(Transport current) throws IOException {
        synchronized (stateLock) {
            if (closed || pipe != current) throw new IOException("Discord IPC closed");
            return timer.schedule(() -> disconnect(current), timeoutMillis, TimeUnit.MILLISECONDS);
        }
    }

    private JsonObject await(Transport current, String nonce) throws IOException {
        for (int skipped = 0; skipped < MAX_SKIPPED_FRAMES; skipped++) {
            Frame frame = read(current);
            if (frame.opcode == CLOSE) throw new EOFException("Discord closed the IPC connection");
            if (frame.opcode == PING) { write(current, PONG, frame.payload); continue; }
            if (frame.opcode != FRAME) continue;
            JsonObject root;
            try {
                root = JsonParser.parseString(new String(frame.payload, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (RuntimeException error) {
                throw new IOException("Malformed Discord IPC frame", error);
            }
            if (nonce == null) {
                if ("ERROR".equalsIgnoreCase(string(root, "evt"))) throw new IOException("Discord rejected IPC handshake");
                if ("READY".equals(string(root, "evt"))) return root;
            } else if (nonce.equals(string(root, "nonce"))) {
                if ("ERROR".equalsIgnoreCase(string(root, "evt"))) {
                    throw new ActivityRejected("Discord rejected SET_ACTIVITY: " + root.get("data"));
                }
                return root;
            }
        }
        throw new IOException("Discord IPC response missing");
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object == null ? null : object.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private static void write(Transport current, int opcode, byte[] payload) throws IOException {
        byte[] frame = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(opcode).putInt(payload.length).put(payload).array();
        current.write(frame);
    }

    private static Frame read(Transport current) throws IOException {
        byte[] header = new byte[8];
        current.readFully(header);
        ByteBuffer buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        int opcode = buffer.getInt(), length = buffer.getInt();
        if (length < 0 || length > MAX_FRAME_BYTES) throw new IOException("Invalid Discord IPC frame size: " + length);
        byte[] payload = new byte[length];
        current.readFully(payload);
        return new Frame(opcode, payload);
    }

    private void disconnect(Transport expected) {
        synchronized (stateLock) {
            if (pipe != expected) return;
            pipe = null;
            connected = false;
            closer.execute(() -> closeTransport(expected));
        }
    }

    void disconnect() {
        Transport current = pipe;
        if (current != null) disconnect(current);
    }

    private static void closeTransport(Transport transport) {
        try {
            transport.close();
        } catch (IOException failure) {
            FailureNotice.DISCORD_CLOSE.warnOnce(failure);
        }
    }

    @Override
    public void close() {
        synchronized (stateLock) {
            if (closed) return;
            closed = true;
            connected = false;
            Transport current = pipe;
            pipe = null;
            if (current != null) closer.execute(() -> closeTransport(current));
            timer.shutdownNow();
            // Native pipe close can block. It must never block the client thread or the timeout worker.
            closer.shutdown();
        }
    }

    private record Frame(int opcode, byte[] payload) { }
    record User(String username, String id, String avatar) { }
}
