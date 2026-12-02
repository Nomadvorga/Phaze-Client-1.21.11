package vorga.phazeclient.api.system.logging;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/** Numeric, single-writer counters. Names and aggregation never run on the render hot path. */
final class FullLogCounters {
    static final int EXPECTED = 0, ENTER = 1, RETURN_OK = 2;
    private static final VarHandle ELEMENT = MethodHandles.arrayElementVarHandle(Slot[].class);
    private static final VarHandle EXPECTED_COUNT, CALL_COUNT, RETURN_COUNT, PENDING;
    static {
        try {
            var lookup = MethodHandles.lookup();
            EXPECTED_COUNT = lookup.findVarHandle(Slot.class, "expected", long.class);
            CALL_COUNT = lookup.findVarHandle(Slot.class, "calls", long.class);
            RETURN_COUNT = lookup.findVarHandle(Slot.class, "returns", long.class);
            PENDING = lookup.findVarHandle(Slot.class, "pending", long.class);
        } catch (ReflectiveOperationException error) { throw new ExceptionInInitializerError(error); }
    }

    private record Key(String source, String method, String owners, boolean feature) {}
    private record Source(int id, String name) {}
    record Report(String level, String category, String thread, String detail, boolean important) {}
    private static final Map<Key, Integer> IDS = new LinkedHashMap<>();
    private static final Map<String, Source> SOURCES = new LinkedHashMap<>();
    private static volatile Site[] sites = new Site[0];
    private static volatile String dictionary = "";
    private static volatile Session session;
    private static long generation;
    private static final ThreadLocal<Bank> LOCAL = new ThreadLocal<>();

    private static final class Site {
        final int id;
        final Source source;
        final String method, owners, via;
        final boolean feature;
        // Low bit is the cached feature gate; upper bits identify one activation.
        volatile long gate;

        Site(int id, Source source, Key key) {
            this.id = id;
            this.source = source;
            this.method = key.method;
            this.owners = key.owners;
            this.feature = key.feature;
            int separator = key.source.indexOf('#');
            this.via = separator < 0 ? "" : key.source.substring(separator + 1);
            updateGate();
        }

        void updateGate() {
            boolean enabled = feature ? FullLog.featureEnabled(owners) : FullLog.traceOwners(owners);
            if (enabled != ((gate & 1) != 0)) gate = ((gate + 2) & ~1L) | (enabled ? 1 : 0);
        }
    }

    private static final class Slot {
        final Site site;
        final long gate;
        final String thread;
        // Only the owning thread writes these fields; release/acquire publishes to the collector.
        long expected, entered, calls, returns, pending;
        // Only the collector writes cursors; producers never reset counters under its feet.
        long seenExpected, seenCalls, seenReturns;
        long seenPending, missingSince;

        Slot(Site site, long gate, String thread) { this.site = site; this.gate = gate; this.thread = thread; }

        void record(int phase) {
            switch (phase) {
                case EXPECTED -> {
                    if (expected == entered) PENDING.setRelease(this, expected + 1);
                    EXPECTED_COUNT.setRelease(this, expected + 1);
                }
                case ENTER -> {
                    if (entered < expected) {
                        entered++;
                        if (entered == expected) PENDING.setRelease(this, 0L);
                    }
                    CALL_COUNT.setRelease(this, calls + 1);
                }
                case RETURN_OK -> RETURN_COUNT.setRelease(this, returns + 1);
                default -> throw new IllegalArgumentException("Unknown full-log phase: " + phase);
            }
        }
    }

    private static final class Bank {
        final long generation;
        final WeakReference<Thread> owner = new WeakReference<>(Thread.currentThread());
        final String thread = Thread.currentThread().getName();
        volatile Slot[] slots = new Slot[32];
        Bank(long generation) { this.generation = generation; }

        Slot slot(Site site, long gate) {
            Slot[] values = slots;
            if (site.id >= values.length) {
                values = Arrays.copyOf(values, Math.max(site.id + 1, values.length * 2));
                slots = values;
            }
            Slot slot = values[site.id];
            if (slot == null || slot.gate != gate) {
                slot = new Slot(site, gate, thread);
                ELEMENT.setRelease(values, site.id, slot);
            }
            return slot;
        }
    }

    private static final class Totals {
        final Site site;
        long gate, calls, returns, errors, expected;
        boolean missing;
        String thread = "summary";
        Totals(Site site) { this.site = site; this.gate = site.gate; }
        void prepare() {
            calls = returns = errors = 0;
            missing = false;
            if (gate != site.gate) { gate = site.gate; expected = 0; }
        }
    }

    private static final class Session {
        final long generation;
        final ConcurrentLinkedQueue<Bank> banks = new ConcurrentLinkedQueue<>();
        final ConcurrentHashMap<Integer, AtomicLong> errors = new ConcurrentHashMap<>();
        final Map<Integer, Totals> totals = new LinkedHashMap<>();
        Session(long generation) { this.generation = generation; }
    }

    private FullLogCounters() {}

    static synchronized int register(String source, String method, String owners, boolean feature) {
        Key key = new Key(source, method, owners, feature);
        Integer existing = IDS.get(key);
        if (existing != null) return existing;
        String className = source.contains("#") ? source.substring(0, source.indexOf('#')) : source;
        Source origin = SOURCES.get(className);
        if (origin == null) {
            origin = new Source(SOURCES.size() + 1, className);
            SOURCES.put(className, origin);
            StringBuilder legend = new StringBuilder("\n[MIXIN_IDS] BEGIN\n");
            for (Source item : SOURCES.values()) legend.append(item.id).append(" - ").append(item.name).append('\n');
            dictionary = legend.append("[MIXIN_IDS] END\n").toString();
        }
        int id = sites.length;
        Site site = new Site(id, origin, key);
        Site[] updated = Arrays.copyOf(sites, id + 1);
        updated[id] = site;
        IDS.put(key, id);
        sites = updated;
        return id;
    }

    static synchronized void refreshGates() { for (Site site : sites) site.updateGate(); }
    static void start() { refreshGates(); session = new Session(++generation); }
    static void stop() { session = null; }
    static String dictionary() { return dictionary; }
    static int sourceId(int id) { return sites[id].source.id; }

    static void record(int id, int phase) {
        Session current = session;
        if (current == null) return;
        Site site = sites[id];
        long gate = site.gate;
        if ((gate & 1) == 0) return;
        Bank bank = LOCAL.get();
        if (bank == null || bank.generation != current.generation) {
            bank = new Bank(current.generation);
            LOCAL.set(bank);
            current.banks.add(bank);
        }
        bank.slot(site, gate).record(phase);
    }

    static void error(Throwable error, int id) {
        Session current = session;
        if (current == null) return;
        Site site = sites[id];
        current.errors.computeIfAbsent(id, ignored -> new AtomicLong()).incrementAndGet();
        FullLog.error("MIXIN " + site.source.name + "#" + site.method, error);
    }

    static List<Report> snapshot(long now) {
        Session current = session;
        if (current == null) return List.of();
        for (Totals total : current.totals.values()) total.prepare();
        for (Bank bank : current.banks) {
            Thread owner = bank.owner.get();
            boolean finished = owner == null || !owner.isAlive();
            boolean outstanding = false;
            Slot[] slots = bank.slots;
            for (int index = 0; index < slots.length; index++) {
                Slot slot = (Slot) ELEMENT.getAcquire(slots, index);
                if (slot == null || slot.gate != slot.site.gate || (slot.gate & 1) == 0) continue;
                Totals total = current.totals.computeIfAbsent(slot.site.id, ignored -> new Totals(slot.site));
                long expected = (long) EXPECTED_COUNT.getAcquire(slot);
                long calls = (long) CALL_COUNT.getAcquire(slot);
                long returns = (long) RETURN_COUNT.getAcquire(slot);
                total.expected += expected - slot.seenExpected;
                total.calls += calls - slot.seenCalls;
                total.returns += returns - slot.seenReturns;
                total.thread = slot.thread;
                long pending = (long) PENDING.getAcquire(slot);
                if (pending == 0) { slot.missingSince = slot.seenPending = 0; }
                else {
                    outstanding = true;
                    if (pending != slot.seenPending) { slot.seenPending = pending; slot.missingSince = now; }
                    if (now - slot.missingSince >= java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(FullLog.INTERVAL_MILLIS)) total.missing = true;
                }
                slot.seenExpected = expected;
                slot.seenCalls = calls;
                slot.seenReturns = returns;
            }
            if (finished && !outstanding) current.banks.remove(bank);
        }
        current.errors.forEach((id, errors) -> {
            long count = errors.getAndSet(0);
            if (count != 0) current.totals.computeIfAbsent(id, ignored -> new Totals(sites[id])).errors += count;
        });
        List<Report> reports = new ArrayList<>();
        Map<Source, List<Totals>> mixins = new LinkedHashMap<>();
        for (Totals total : current.totals.values()) {
            if (total.site.feature) featureReports(total, reports);
            else mixins.computeIfAbsent(total.site.source, ignored -> new ArrayList<>()).add(total);
        }
        mixins.forEach((source, methods) -> {
            long calls = 0, returns = 0, errors = 0, expected = 0;
            boolean missing = false;
            String owners = "";
            StringBuilder invoked = new StringBuilder();
            for (Totals total : methods) {
                calls += total.calls;
                returns += total.returns;
                errors += total.errors;
                expected += total.expected;
                if (!total.site.owners.isEmpty()) owners = total.site.owners;
                if (total.missing) {
                    missing = true;
                    if (!invoked.isEmpty()) invoked.append(", ");
                    invoked.append(total.site.method).append("=EXPECTED_CALLBACK_NOT_CALLED");
                }
                if (total.calls != 0) {
                    if (!invoked.isEmpty()) invoked.append(", ");
                    invoked.append(total.site.method).append('=').append(total.calls);
                }
            }
            if (calls != 0 || returns != 0 || errors != 0 || missing) {
                boolean failed = missing || errors != 0;
                reports.add(new Report(failed ? "ERROR" : "INFO", "MIXIN_STATUS", "summary",
                        "status=" + (failed ? "ERROR" : "OK") + " mixin=" + source.id + " calls=" + calls
                                + " RETURN_OK=" + returns + " errors=" + errors + " expectedTotal=" + expected
                                + " features=" + FullLog.enabledOwners(owners) + " methods={" + invoked + '}', failed));
            }
        });
        return reports;
    }

    private static void featureReports(Totals total, List<Report> reports) {
        Site site = total.site;
        String detail = site.owners.substring(site.owners.lastIndexOf('/') + 1) + "#" + site.method
                + " via=" + site.source.id + "#" + site.via;
        if (total.calls != 0) reports.add(new Report("TRACE", "FEATURE_CALL", total.thread, "ENTER " + detail + " count=" + total.calls, false));
        if (total.returns != 0) reports.add(new Report("TRACE", "FEATURE_CALL", total.thread, "RETURN_OK " + detail + " count=" + total.returns, false));
    }
}
