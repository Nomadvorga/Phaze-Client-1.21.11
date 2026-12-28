package vorga.phazeclient.implement.messenger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Owns SSE framing, idle timeout, reconnect backoff and stream lifetime. */
public final class MessengerStream implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private static final long SSE_STALL_TIMEOUT_MS = 90_000L;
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
    private final AtomicReference<InputStream> activeStreamBody = new AtomicReference<>();
    private boolean started;
    private final MessengerSession session;
    private final Consumer<String> status;
    private final Consumer<Boolean> connected;
    private final BiConsumer<String, String> events;
    private volatile long lastActivity;
    private volatile MessengerSession.Login online;

    public MessengerStream(MessengerSession session, Consumer<String> status,
                           Consumer<Boolean> connected, BiConsumer<String, String> events) {
        this.session = session;
        this.status = status;
        this.connected = connected;
        this.events = events;
    }

    public boolean isConnected() {
        return session.current(online);
    }

    public synchronized void start() {
        if (streamIo.isShutdown() || started) return;
        started = true;
        streamIo.execute(() -> {
            long backoff = 5_000L;
            boolean resync = false;
            while (!streamIo.isShutdown() && !Thread.currentThread().isInterrupted()) {
                try {
                    listenStream(resync);
                    backoff = 5_000L;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException | RuntimeException throwable) {
                    if (streamIo.isShutdown()) return;
                    status.accept("Messenger reconnecting");
                    LOG.debug("Messenger SSE ended", throwable);
                }
                if (streamIo.isShutdown()) return;
                resync = true;
                try {
                    Thread.sleep(backoff + (long) (Math.random() * 1_000L));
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
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) throw new IOException("SSE " + response.statusCode());
            lastActivity = System.nanoTime();
            synchronized (this) {
                if (streamIo.isShutdown() || !session.current(login)) return;
                activeStreamBody.set(body);
            }
            ScheduledFuture<?> watchdog = streamWatchdog.scheduleWithFixedDelay(() -> {
                long idle = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastActivity);
                // A read may still be blocked when an HTTP request expires this login.
                if ((!session.current(login) || idle > SSE_STALL_TIMEOUT_MS) && activeStreamBody.compareAndSet(body, null)) {
                    LOG.debug("Closing expired or idle messenger SSE after {} ms", idle);
                    closeBody(body);
                }
            }, 15L, 15L, TimeUnit.SECONDS);
            try {
                synchronized (this) {
                    if (streamIo.isShutdown() || !session.current(login)) return;
                    online = login;
                }
                status.accept("Online");
                connected.accept(resync);
                readEvents(new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)), login);
            } finally {
                watchdog.cancel(false);
            }
        } finally {
            activeStreamBody.set(null);
            online = null;
        }
    }

    private void readEvents(BufferedReader reader, MessengerSession.Login login) throws IOException {
        String event = null;
        StringBuilder data = null;
        String line;
        while (!streamIo.isShutdown() && session.current(login) && (line = reader.readLine()) != null) {
            if (streamIo.isShutdown() || !session.current(login)) return;
            lastActivity = System.nanoTime();
            if (line.isEmpty()) {
                if (event != null && data != null) events.accept(event, data.toString());
                event = null;
                data = null;
            } else if (line.startsWith("event:")) {
                event = line.substring(6).trim();
            } else if (line.startsWith("data:")) {
                String chunk = line.substring(5).trim();
                if (data == null) data = new StringBuilder(chunk);
                else data.append('\n').append(chunk);
            }
        }
    }

    private static void closeBody(InputStream body) {
        try {
            body.close();
        } catch (IOException failure) {
            LOG.debug("Closing messenger stream failed", failure);
        }
    }

    @Override
    public synchronized void close() {
        streamIo.shutdownNow();
        InputStream body = activeStreamBody.getAndSet(null);
        if (body != null) closeBody(body);
        streamWatchdog.shutdownNow();
        online = null;
    }
}
