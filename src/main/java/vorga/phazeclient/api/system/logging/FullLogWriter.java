package vorga.phazeclient.api.system.logging;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** One bounded queue and one disk owner per diagnostic session. */
final class FullLogWriter implements AutoCloseable {
    private static final Pattern MANAGED_NAME = Pattern.compile("full-summary-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}-[a-z0-9]+-\\d+\\.log");
    // Only disk workers acquire this lock. A restarting session must not delete a draining file.
    private static final Set<Path> OPEN_PARTS = new HashSet<>();
    private record Entry(String text, boolean flush) {}
    private static final Entry WAKEUP = new Entry("", false);

    private final ArrayBlockingQueue<Entry> queue;
    private final AtomicLong dropped = new AtomicLong();
    private final Path directory;
    private final String sessionName;
    private final long partLimit;
    private final int maxParts;
    private final Thread worker;
    private final Supplier<String> dictionary;
    private volatile boolean accepting = true;
    private volatile IOException failure;
    private OutputStream output;
    private Path partPath;
    private long partBytes;
    private int part;
    private String dictionaryText = "", checkpointText;
    private byte[] dictionaryBytes = new byte[0];
    private boolean dictionaryAtEnd;

    FullLogWriter(Path directory) throws IOException { this(directory, 4L * 1024 * 1024, 1024, 16); }
    FullLogWriter(Path directory, Supplier<String> dictionary) throws IOException { this(directory, 4L * 1024 * 1024, 1024, 16, dictionary); }
    FullLogWriter(Path directory, long partLimit, int capacity) throws IOException { this(directory, partLimit, capacity, Integer.MAX_VALUE); }
    FullLogWriter(Path directory, long partLimit, int capacity, int maxParts) throws IOException { this(directory, partLimit, capacity, maxParts, () -> ""); }

    FullLogWriter(Path directory, long partLimit, int capacity, int maxParts, Supplier<String> dictionary) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();
        this.dictionary = dictionary;
        if (partLimit < 1) throw new IllegalArgumentException("partLimit must be positive");
        this.partLimit = partLimit;
        this.maxParts = Math.max(1, maxParts);
        this.queue = new ArrayBlockingQueue<>(capacity);
        sessionName = "full-summary-" + DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS")
                .format(LocalDateTime.now()) + "-" + Long.toUnsignedString(System.nanoTime(), 36);
        worker = new Thread(this::run, "phaze-full-log-writer");
        worker.setDaemon(true);
        worker.start();
    }

    boolean isHealthy() { return accepting && failure == null; }

    synchronized void append(String text, boolean important) {
        if (!isHealthy()) return;
        Entry entry = new Entry(text, important);
        if (!queue.offer(entry)) {
            if (important) {
                for (Entry queued : queue) {
                    if (!queued.flush() && queue.remove(queued)) { dropped.incrementAndGet(); break; }
                }
                if (!queue.offer(entry)) dropped.incrementAndGet();
            } else dropped.incrementAndGet();
        }
    }

    private void run() {
        long lastFlush = System.nanoTime();
        try {
            // Opening directories/files and retention never run on the UI thread, including enable.
            Files.createDirectories(directory);
            openPart();
            while (accepting || !queue.isEmpty() || dropped.get() != 0) {
                Entry entry = queue.poll(1000, TimeUnit.MILLISECONDS);
                long lost = dropped.getAndSet(0);
                if (lost != 0) write("[WARN] [LOG_BACKPRESSURE] Queue overloaded; dropped=" + lost
                        + "; reduce diagnostic session length/load. No loss is hidden.\n");
                if (entry != null && entry != WAKEUP) write(entry.text());
                long now = System.nanoTime();
                if ((entry != null && entry.flush()) || now - lastFlush >= 1_000_000_000L) {
                    checkpointDictionary();
                    output.flush();
                    lastFlush = now;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException error) {
            failure = error instanceof IOException io ? io : new IOException(error);
            System.err.println("[Phaze] Full logs stopped: " + error);
            error.printStackTrace(System.err);
        } finally {
            accepting = false;
            try {
                if (output != null) closePart();
            } catch (IOException error) {
                failure = error;
                System.err.println("[Phaze] Could not close full log: " + error);
                error.printStackTrace(System.err);
            }
        }
    }

    private void write(String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        updateDictionary();
        if (partBytes > 0 && partBytes + bytes.length + dictionaryBytes.length > partLimit) {
            finishPart();
            part++;
            openPart();
        }
        output.write(bytes);
        partBytes += bytes.length;
        dictionaryAtEnd = false;
    }

    private void updateDictionary() throws IOException {
        String current = dictionary.get();
        if (current != dictionaryText) {
            byte[] updated = current.getBytes(StandardCharsets.UTF_8);
            if (output != null && partBytes > 0 && partBytes + updated.length > partLimit) {
                // Finish with the dictionary reserved for these records. New IDs get a new part.
                finishPart();
                part++;
                openPart();
            }
            dictionaryText = current;
            dictionaryBytes = updated;
        }
    }

    private void checkpointDictionary() throws IOException {
        updateDictionary();
        if (checkpointText != dictionaryText) appendDictionary();
    }

    private void appendDictionary() throws IOException {
        output.write(dictionaryBytes);
        partBytes += dictionaryBytes.length;
        checkpointText = dictionaryText;
        dictionaryAtEnd = true;
    }

    private void closePart() throws IOException {
        try {
            updateDictionary();
        } finally {
            if (output != null) finishPart();
        }
    }

    private void finishPart() throws IOException {
        try {
            if (!dictionaryAtEnd || checkpointText != dictionaryText) appendDictionary();
        } finally {
            try { output.close(); }
            finally {
                output = null;
                synchronized (OPEN_PARTS) { OPEN_PARTS.remove(partPath); trimParts(null); }
            }
        }
    }

    private void openPart() throws IOException {
        Path path = directory.resolve(sessionName + String.format(java.util.Locale.ROOT, "-%03d.log", part));
        synchronized (OPEN_PARTS) {
            output = new BufferedOutputStream(Files.newOutputStream(path, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE), 64 * 1024);
            partPath = path;
            OPEN_PARTS.add(path);
            trimParts(path);
        }
        partBytes = 0;
        checkpointText = null;
        dictionaryAtEnd = false;
    }

    private void trimParts(Path keep) throws IOException {
        if (maxParts == Integer.MAX_VALUE) return;
        try (var files = Files.list(directory)) {
            var managed = files.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                            && MANAGED_NAME.matcher(file.getFileName().toString()).matches())
                    .sorted(Comparator.comparing((Path file) -> {
                        String name = file.getFileName().toString();
                        return name.substring(0, name.lastIndexOf('-'));
                    }).thenComparingInt(file -> {
                        String name = file.getFileName().toString();
                        return Integer.parseInt(name.substring(name.lastIndexOf('-') + 1, name.length() - 4));
                    })).toList();
            int remove = managed.size() - maxParts;
            for (Path oldest : managed) {
                if (remove <= 0) break;
                if (!oldest.equals(keep) && !OPEN_PARTS.contains(oldest)) {
                    Files.deleteIfExists(oldest);
                    remove--;
                }
            }
        }
    }

    @Override
    public void close() {
        requestClose();
        if (Thread.currentThread() == worker) return;
        try {
            worker.join(5000);
            if (worker.isAlive()) System.err.println("[Phaze] Full log is still draining after five seconds: " + directory);
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }

    /** Stop accepting and wake an idle writer; draining stays on its owner thread. */
    synchronized void requestClose() {
        if (!accepting) return;
        accepting = false;
        queue.offer(WAKEUP);
    }

    boolean isClosed() { return !worker.isAlive(); }
}
