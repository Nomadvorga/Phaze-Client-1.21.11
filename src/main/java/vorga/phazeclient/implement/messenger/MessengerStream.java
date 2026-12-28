package vorga.phazeclient.implement.messenger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/** Owns SSE framing, idle timeout, reconnect backoff and stream lifetime. */
public final class MessengerStream implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    // Limits apply after decompression. Config attachments carry only a short reference.
    static final int MAX_LINE_CHARS = 256 * 1024;
    static final int MAX_DATA_CHARS = 1024 * 1024;

    public record Timing(long idleMs, long watchdogMs, long reconnectMs, long jitterMs) {
        public static final Timing DEFAULT = new Timing(90_000, 15_000, 5_000, 1_000);

        public Timing {
            if (idleMs <= 0 || watchdogMs <= 0 || reconnectMs <= 0 || reconnectMs > 300_000 || jitterMs < 0) {
                throw new IllegalArgumentException("Invalid messenger stream timing");
            }
        }
    }

    private final Timing timing;
    private final ExecutorService streamIo = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "phaze-messenger-sse");
        thread.setDaemon(true);
        return thread;
    });
    private final ScheduledExecutorService streamWatchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "phaze-messenger-watchdog");
        thread.setDaemon(true);
        return thread;
    });
    private InputStream activeStreamBody;
    private boolean started;
    private final MessengerSession session;
    private final Consumer<String> status;
    private final BiConsumer<Subscription, Boolean> connected;
    private final EventHandler events;
    private volatile long lastActivity;
    private volatile Subscription online;

    @FunctionalInterface
    interface EventHandler {
        void accept(Subscription source, String event, String data);
    }

    // Two consecutive connections can share a login. Invalidate buffered/decoded frames
    // when either the connection or its login ends, including idle watchdog cancellation.
    final class Subscription {
        private final MessengerSession.Login login;

        private Subscription(MessengerSession.Login login) {
            this.login = login;
        }

        boolean current() {
            return online == this && session.current(login);
        }

        boolean publish(Runnable mutation) {
            synchronized (MessengerStream.this) {
                return online == this && session.publish(login, mutation);
            }
        }
    }

    public MessengerStream(MessengerSession session, Consumer<String> status,
                           Consumer<Boolean> connected, BiConsumer<String, String> events) {
        this(session, status, connected, events, Timing.DEFAULT);
    }

    public MessengerStream(MessengerSession session, Consumer<String> status,
                           Consumer<Boolean> connected, BiConsumer<String, String> events, Timing timing) {
        this(session, status, (source, retry) -> connected.accept(retry),
                (source, name, data) -> events.accept(name, data), timing);
    }

    MessengerStream(MessengerSession session, Consumer<String> status,
                    BiConsumer<Subscription, Boolean> connected, EventHandler events, Timing timing) {
        this.timing = timing;
        this.session = session;
        this.status = status;
        this.connected = connected;
        this.events = events;
    }

    public boolean isConnected() {
        Subscription source = online;
        return source != null && source.current();
    }

    public synchronized void start() {
        if (streamIo.isShutdown() || started) return;
        started = true;
        streamIo.execute(() -> {
            long backoff = timing.reconnectMs();
            boolean resync = false;
            while (!streamIo.isShutdown() && !Thread.currentThread().isInterrupted()) {
                try {
                    listenStream(resync);
                    backoff = timing.reconnectMs();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException | RuntimeException throwable) {
                    if (streamIo.isShutdown()) return;
                    LOG.debug("Messenger SSE ended", throwable);
                }
                if (streamIo.isShutdown()) return;
                status.accept("Messenger reconnecting");
                resync = true;
                try {
                    Thread.sleep(backoff + (long) (Math.random() * timing.jitterMs()));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                backoff = Math.min(300_000L, backoff * 2L);
            }
        });
    }

    private void listenStream(boolean resync) throws IOException, InterruptedException {
        if (!session.ensure()) throw new IOException("No chat session");
        MessengerSession.Login login = session.generation();
        HttpResponse<InputStream> response = session.openStream(login);
        try (InputStream body = new StreamBody(response.body())) {
            if (response.statusCode() != 200) throw new IOException("SSE " + response.statusCode());
            var types = response.headers().allValues("Content-Type");
            if (types.size() != 1 || !"text/event-stream".equalsIgnoreCase(types.getFirst().split(";", 2)[0].trim())) {
                throw new IOException("Expected an SSE response");
            }
            var encodings = response.headers().allValues("Content-Encoding");
            String encoding = encodings.isEmpty() ? "identity" : encodings.getFirst().trim();
            boolean gzip = "gzip".equalsIgnoreCase(encoding);
            if (encodings.size() > 1 || (!gzip && !"identity".equalsIgnoreCase(encoding))) {
                throw new IOException("Unsupported SSE encoding");
            }
            ScheduledFuture<?> watchdog;
            synchronized (this) {
                if (streamIo.isShutdown() || !session.current(login)) return;
                activeStreamBody = body;
                lastActivity = System.nanoTime();
                watchdog = streamWatchdog.scheduleWithFixedDelay(() -> checkIdle(body, login),
                        timing.watchdogMs(), timing.watchdogMs(), TimeUnit.MILLISECONDS);
            }
            // Some intermediaries still compress SSE. Reading the gzip header can block, so the
            // watchdog and close() must already own the raw body before decoding starts.
            try (Reader reader = new InputStreamReader(gzip ? streamingGzip(body) : body, StandardCharsets.UTF_8)) {
                Subscription source = new Subscription(login);
                synchronized (this) {
                    if (activeStreamBody != body || !session.current(login)) return;
                    online = source;
                }
                status.accept("Online");
                connected.accept(source, resync);
                readEvents(reader, source);
            } finally {
                watchdog.cancel(false);
                synchronized (this) {
                    activeStreamBody = null;
                    online = null;
                }
            }
        }
    }

    // Reader cleanup, watchdog and shutdown can all close the same HTTP body. The body
    // also owns the connection's client. Never hold the stream monitor while releasing it.
    private static final class StreamBody extends FilterInputStream {
        private final AtomicBoolean closed = new AtomicBoolean();

        StreamBody(InputStream body) {
            super(body);
        }

        @Override public void close() throws IOException {
            if (closed.compareAndSet(false, true)) super.close();
        }
    }

    private static InputStream streamingGzip(InputStream body) throws IOException {
        // InflaterInputStream.available() reports 1 until EOF, even between frames. Otherwise
        // InputStreamReader can block fetching a second frame before delivering the first.
        return new GZIPInputStream(body) {
            @Override public int available() { return 0; }
        };
    }

    private void checkIdle(InputStream body, MessengerSession.Login login) {
        synchronized (this) {
            if (activeStreamBody != body) return;
            long idle = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastActivity);
            if (session.current(login) && idle < timing.idleMs()) return;
            // Invalidate buffered frames before unblocking the reader, including for an idle but valid login.
            online = null;
            activeStreamBody = null;
        }
        closeBody(body);
    }

    private void readEvents(Reader reader, Subscription source) throws IOException {
        // readLine() would allocate an unbounded string before we could inspect its length.
        char[] buffer = new char[8192];
        StringBuilder line = new StringBuilder();
        String event = null;
        StringBuilder data = null;
        boolean afterCR = false;
        while (source.current()) {
            int count = reader.read(buffer);
            if (count < 0) return; // Discard a partial frame, including one without the final blank line.
            for (int i = 0; i < count; i++) {
                char ch = buffer[i];
                boolean skipLF = afterCR && ch == '\n';
                afterCR = ch == '\r';
                if (skipLF) continue;
                if (ch != '\n' && ch != '\r') {
                    if (line.length() >= MAX_LINE_CHARS) throw new IOException("SSE line too long");
                    line.append(ch);
                    continue;
                }
                if (!source.current()) return;
                lastActivity = System.nanoTime();
                if (line.isEmpty()) {
                    if (event != null && data != null) events.accept(source, event, data.toString());
                    event = null;
                    data = null;
                } else if (line.indexOf("event:") == 0) {
                    event = line.substring(6).trim();
                } else if (line.indexOf("data:") == 0) {
                    String chunk = line.substring(5).trim();
                    if (data == null) data = new StringBuilder(chunk);
                    else {
                        if (data.length() + 1 + chunk.length() > MAX_DATA_CHARS) throw new IOException("SSE event too large");
                        data.append('\n').append(chunk);
                    }
                }
                line.setLength(0);
            }
        }
    }

    private static void closeBody(InputStream body) {
        try {
            body.close();
        } catch (IOException | RuntimeException failure) {
            LOG.debug("Closing messenger stream failed", failure);
        }
    }

    @Override
    public void close() {
        InputStream body;
        synchronized (this) {
            online = null;
            body = activeStreamBody;
            activeStreamBody = null;
            streamIo.shutdownNow();
            streamWatchdog.shutdownNow();
        }
        if (body != null) closeBody(body);
    }
}
