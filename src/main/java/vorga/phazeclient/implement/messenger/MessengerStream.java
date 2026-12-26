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
    private volatile boolean online;

    public MessengerStream(MessengerSession session, Consumer<String> status,
                           Consumer<Boolean> connected, BiConsumer<String, String> events) {
        this.session = session;
        this.status = status;
        this.connected = connected;
        this.events = events;
    }

    public boolean isConnected() {
        return online;
    }

    public synchronized void start() {
        if (streamIo.isShutdown() || started) return;
        started = true;
        streamIo.execute(() -> {
            long backoff = 5_000L;
            boolean resync = false;
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    listenStream(resync);
                    backoff = 5_000L;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException | RuntimeException throwable) {
                    status.accept("Messenger reconnecting");
                    LOG.debug("Messenger SSE ended", throwable);
                }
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
        HttpResponse<InputStream> response = session.openStream();
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) throw new IOException("SSE " + response.statusCode());
            lastActivity = System.nanoTime();
            activeStreamBody.set(body);
            ScheduledFuture<?> watchdog = streamWatchdog.scheduleWithFixedDelay(() -> {
                long idle = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastActivity);
                if (idle > SSE_STALL_TIMEOUT_MS && activeStreamBody.compareAndSet(body, null)) {
                    LOG.debug("Closing idle messenger SSE after {} ms", idle);
                    closeBody(body);
                }
            }, 15L, 15L, TimeUnit.SECONDS);
            try {
                status.accept("Online");
                online = true;
                connected.accept(resync);
                readEvents(new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)));
            } finally {
                watchdog.cancel(false);
            }
        } finally {
            activeStreamBody.set(null);
            online = false;
        }
    }

    private void readEvents(BufferedReader reader) throws IOException {
        String event = null;
        StringBuilder data = null;
        String line;
        while ((line = reader.readLine()) != null) {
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
        online = false;
    }
}
