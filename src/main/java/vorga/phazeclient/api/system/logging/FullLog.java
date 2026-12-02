package vorga.phazeclient.api.system.logging;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Safe before Minecraft/Main exist. Keep game and module classes out of this class. */
public final class FullLog {
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final ArrayDeque<String> MIXIN_HISTORY = new ArrayDeque<>();
    private static final ConcurrentHashMap<String, String[]> OWNERS = new ConcurrentHashMap<>();
    static final long INTERVAL_MILLIS = 1000;
    private static final int MAX_PENDING = 512;
    private static final Object BUFFER_LOCK = new Object();
    private static final Map<String, Pending> PENDING = new LinkedHashMap<>();
    private static long suppressed;
    private static volatile Map<String, Boolean> featureStates = Map.of();
    private static volatile FullLogWriter writer;
    private static final List<FullLogWriter> DRAINING = new ArrayList<>();
    private static ScheduledExecutorService summaries;

    private static final class Pending {
        final String level, category, first;
        final boolean important;
        String last, thread;
        long count = 1;

        Pending(String level, String category, String detail, boolean important) {
            this.level = level;
            this.category = category;
            this.first = this.last = detail;
            this.thread = Thread.currentThread().getName();
            this.important = important;
        }
    }

    private FullLog() {}

    public static boolean isEnabled() {
        FullLogWriter current = writer;
        return current != null && current.isHealthy();
    }

    public static synchronized void start(Path directory) throws IOException {
        if (isEnabled()) return;
        if (writer != null) stopAsync();
        DRAINING.removeIf(FullLogWriter::isClosed);
        synchronized (BUFFER_LOCK) { PENDING.clear(); suppressed = 0; }
        writer = new FullLogWriter(directory, FullLogCounters::dictionary);
        FullLogCounters.start();
        event("SESSION", "START directory=" + directory.toAbsolutePath()
                + " summaryIntervalMs=" + INTERVAL_MILLIS + " maxManagedLogsMiB=64"
                + " java=" + System.getProperty("java.version")
                + " os=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " processors=" + Runtime.getRuntime().availableProcessors()
                + " maxMemory=" + Runtime.getRuntime().maxMemory());
        List<String> appliedMixins;
        synchronized (MIXIN_HISTORY) { appliedMixins = List.copyOf(MIXIN_HISTORY); }
        for (String applied : appliedMixins) event("MIXIN_SETUP", applied, applied);
        summaries = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "phaze-full-log-summary");
            thread.setDaemon(true);
            return thread;
        });
        summaries.scheduleAtFixedRate(FullLog::flushNow, INTERVAL_MILLIS, INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** Detach immediately; the UI must never join a thread performing disk I/O. */
    public static synchronized void stopAsync() {
        DRAINING.removeIf(FullLogWriter::isClosed);
        FullLogWriter current = writer;
        if (current == null) return;
        if (summaries != null) { summaries.shutdown(); summaries = null; }
        event("SESSION", "STOP; draining queued records");
        flushNow();
        FullLogCounters.stop();
        writer = null;
        current.requestClose();
        DRAINING.add(current);
    }

    /** Only shutdown/tests wait for detached sessions, outside the lifecycle monitor. */
    public static void stop() {
        List<FullLogWriter> closing;
        synchronized (FullLog.class) {
            stopAsync();
            closing = List.copyOf(DRAINING);
        }
        for (FullLogWriter current : closing) current.close();
        synchronized (FullLog.class) { DRAINING.removeIf(FullLogWriter::isClosed); }
    }

    public static void event(String category, String detail) { publish("TRACE", category, detail, false); }
    public static void event(String category, String key, String detail) { buffer("TRACE", category, key, detail, false); }
    public static void critical(String category, String detail) { publish("ERROR", category, detail, true); }

    public static void error(String context, Throwable error) {
        if (!isEnabled()) return;
        String key = context + ':' + (error == null ? "null" : error.getClass().getName() + ':' + error.getMessage()
                + ':' + (error.getStackTrace().length == 0 ? "" : error.getStackTrace()[0]));
        synchronized (BUFFER_LOCK) {
            Pending existing = PENDING.get(recordKey("ERROR", context, key));
            if (existing != null) { existing.count++; return; }
            StringWriter stack = new StringWriter();
            if (error != null) error.printStackTrace(new PrintWriter(stack));
            buffer("ERROR", context, key, stack.toString(), true);
        }
    }

    static void publish(String level, String category, String detail, boolean important) {
        buffer(level, category, category, detail, important);
    }

    private static void buffer(String level, String category, String key, String detail, boolean important) {
        if (!isEnabled()) return;
        synchronized (BUFFER_LOCK) {
            key = recordKey(level, category, key);
            Pending existing = PENDING.get(key);
            String bounded = limit(detail, important ? 256 * 1024 : 2048);
            if (existing != null) {
                existing.count++;
                existing.last = bounded;
                existing.thread = Thread.currentThread().getName();
                return;
            }
            if (PENDING.size() >= MAX_PENDING) {
                if (important) {
                    var candidates = PENDING.entrySet().iterator();
                    while (candidates.hasNext()) {
                        if (!candidates.next().getValue().important) { candidates.remove(); suppressed++; break; }
                    }
                }
                if (PENDING.size() >= MAX_PENDING) { suppressed++; return; }
            }
            PENDING.put(key, new Pending(level, category, bounded, important));
        }
    }

    private static String recordKey(String level, String category, String key) { return level + '\u0000' + category + '\u0000' + key; }
    private static String limit(String text, int length) {
        if (text == null) return "null";
        return text.length() <= length ? text : text.substring(0, length) + " [TRUNCATED]";
    }

    /** The timer is the normal publisher; stopping drains one final partial interval. */
    static synchronized void flushNow() { flushAt(System.nanoTime()); }

    static synchronized void flushAt(long now) {
        if (!isEnabled()) {
            FullLogCounters.stop();
            return;
        }
        List<Pending> batch;
        long skipped;
        synchronized (BUFFER_LOCK) {
            batch = new ArrayList<>(PENDING.values());
            PENDING.clear();
            skipped = suppressed;
            suppressed = 0;
        }
        for (Pending record : batch) {
            String detail = record.last;
            if (record.count > 1) detail += " count=" + record.count
                    + (record.first.equals(record.last) ? "" : " first={" + record.first + '}');
            write(record.level, record.category, record.thread, detail, record.important);
        }
        for (FullLogCounters.Report report : FullLogCounters.snapshot(now)) {
            write(report.level(), report.category(), report.thread(), report.detail(), report.important());
        }
        if (skipped > 0) write("WARN", "LOG_AGGREGATION_LIMIT", "summary",
                "Unique records suppressed=" + skipped + " within 1s interval", true);
    }

    private static void write(String level, String category, String thread, String detail, boolean important) {
        FullLogWriter current = writer;
        if (current == null || !current.isHealthy()) return;
        current.append(Instant.now() + " #" + SEQUENCE.incrementAndGet() + " [" + level + "] ["
                + thread + "] [" + category + "] " + detail + "\n", important);
    }

    public static synchronized void setFeatureStates(Map<String, Boolean> states) {
        featureStates = Map.copyOf(states);
        FullLogCounters.refreshGates();
    }

    public static synchronized void setFeatureState(String owner, boolean enabled) {
        Map<String, Boolean> updated = new LinkedHashMap<>(featureStates);
        updated.put(owner, enabled);
        featureStates = Map.copyOf(updated);
        FullLogCounters.refreshGates();
    }

    public static boolean shouldTrace(String owners) { return isEnabled() && traceOwners(owners); }
    static boolean featureEnabled(String owner) { return Boolean.TRUE.equals(featureStates.get(owner)); }

    static boolean traceOwners(String owners) {
        if (owners.isEmpty()) return true;
        boolean knownFeature = false;
        Map<String, Boolean> states = featureStates;
        if (states.isEmpty()) return false;
        for (String owner : OWNERS.computeIfAbsent(owners, value -> value.split(";"))) {
            Boolean state = states.get(owner);
            if (state == null) continue;
            knownFeature = true;
            if (state) return true;
        }
        return !knownFeature;
    }

    public static void mixin(String source, String method, String owners, String phase) {
        if (shouldTrace(owners)) {
            int id = registerProbe(source, method, owners);
            switch (phase) {
                case "EXPECTED" -> probe(id, FullLogCounters.EXPECTED);
                case "ENTER" -> probe(id, FullLogCounters.ENTER);
                case "RETURN_OK" -> probe(id, FullLogCounters.RETURN_OK);
                default -> { }
            }
        }
    }

    public static void mixinExpected(String source, String method, String owners) {
        if (shouldTrace(owners)) probe(registerProbe(source, method, owners), FullLogCounters.EXPECTED);
    }

    static String enabledOwners(String owners) {
        if (owners.isEmpty()) return "core";
        StringBuilder names = new StringBuilder();
        Map<String, Boolean> states = featureStates;
        for (String owner : OWNERS.computeIfAbsent(owners, value -> value.split(";"))) {
            if (!Boolean.TRUE.equals(states.get(owner))) continue;
            if (!names.isEmpty()) names.append(',');
            names.append(owner.substring(owner.lastIndexOf('/') + 1));
        }
        return names.isEmpty() ? "core/helper" : names.toString();
    }

    public static void mixinError(Throwable error, String source, String method) {
        if (isEnabled()) probeError(error, registerProbe(source, method, ""));
    }

    public static int registerProbe(String source, String method, String owners) {
        return FullLogCounters.register(source, method, owners, false);
    }

    public static int registerFeatureProbe(String owner, String method, String source) {
        return FullLogCounters.register(source, method, owner, true);
    }

    public static void probe(int id, int phase) { FullLogCounters.record(id, phase); }
    public static void probeError(Throwable error, int id) { FullLogCounters.error(error, id); }

    public static void featureCall(String owner, String method, String source, String phase) {
        if (isEnabled() && Boolean.TRUE.equals(featureStates.get(owner))) {
            event("FEATURE_CALL", "feature:" + owner, phase + " " + owner.substring(owner.lastIndexOf('/') + 1)
                    + "#" + method + " via=" + source);
        }
    }

    public static void mixinSetup(String detail) {
        if (!detail.startsWith("APPLY_BEGIN ")) {
            // Called under Mixin's class-loading lock: never acquire the lifecycle monitor.
            synchronized (MIXIN_HISTORY) {
                if (MIXIN_HISTORY.size() == 2048) MIXIN_HISTORY.removeFirst();
                MIXIN_HISTORY.addLast(detail);
            }
        }
        if (isEnabled()) event("MIXIN_SETUP", detail, detail);
    }
}
