package vorga.phazeclient.testsupport;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.fps.HudWorkload;
import vorga.phazeclient.implement.hud.CustomHudRenderer;
import vorga.phazeclient.implement.hud.HudBenchmarkLayout;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class HudEffectsBenchmarkProbe {
    private static HudEffectsBenchmarkProbe active;
    private static boolean frameHookSeen;
    private final HudEffectsBenchmarkData.Frames frames;
    private final boolean diagnostics;
    private final boolean off;
    private final boolean chat;
    private final boolean fpsOnly;
    private FpsCheck fpsCheck;
    private HudFrameExercise exercise;

    private HudCapture batch, child;
    private boolean newBlur, readyBatch, readyBlur, presentedBatch, presentedBlur;
    private long commits, snapshots;
    private final Module[] owners = new Module[64];
    private final long[] layouts = new long[64];
    private final float[][] bounds = new float[64][4];
    private final long[] batchIntervals = new long[8192];
    private final long[] blurIntervals = new long[8192];
    private int batchIntervalCount;
    private int blurIntervalCount;
    private long previousBatch;
    private long previousBlur;
    private long batchCaptures;
    private long childCaptures;
    private long blurSnapshots;
    private long kawaseRuns, kawaseFrames, lastKawaseFrame = -1;
    private long guiSubmissions;
    private static final String[] CPU_SECTIONS = {"beginFrame", "renderFrame", "renderHudInternal", "batchBlit", "blurSnapshot", "guiRender",
            "worldInput", "kawaseFilter", "textLayout", "panelVertices", "captureGui"};
    private HudGpuTimers gpu;
    private final long[] cpuStarted = new long[CPU_SECTIONS.length];
    private final long[] cpuElapsed = new long[CPU_SECTIONS.length];
    private final long[] cpuCalls = new long[CPU_SECTIONS.length];
    private final int[] cpuDepth = new int[CPU_SECTIONS.length];
    private long diagnosticFrames;
    private String failure;
    private Module[] checkedWidgets;
    private boolean[] checkedWidgetStates;

    public HudEffectsBenchmarkProbe(long warmup, long sample, int capacity, boolean diagnostics,
                                    boolean off, boolean chat, boolean fpsOnly) {
        this.off = off;
        this.chat = chat;
        this.fpsOnly = fpsOnly;
        this.frames = new HudEffectsBenchmarkData.Frames(warmup, sample, capacity);
        this.diagnostics = diagnostics;
    }

    public static boolean isHud(Module module) {
        return HudWorkload.isHud(module);
    }

    private boolean forceLiveFilter;

    public static boolean forceLiveFilter() { return active != null && active.forceLiveFilter; }

    public void start() { start(null, false); }

    public void start(HudFrameExercise exercise, boolean forceLiveFilter) {
        this.forceLiveFilter = forceLiveFilter;
        HudEffectsBenchmarkData.check(frameHookSeen, "Benchmark frame mixin missing; register the test-only mixin config");
        HudEffectsBenchmarkData.check(active == null, "A benchmark probe is already active");
        checkedWidgets = vorga.phazeclient.core.Main.getInstance().getModuleProvider().getModules().stream()
                .filter(HudEffectsBenchmarkProbe::isHud).toArray(Module[]::new);
        HudEffectsBenchmarkData.check(checkedWidgets.length > 0, "HUD registry is empty");
        checkedWidgetStates = new boolean[checkedWidgets.length];
        for (int i = 0; i < checkedWidgets.length; i++) {
            checkedWidgetStates[i] = checkedWidgets[i].isEnabled();
            HudEffectsBenchmarkData.check(!off || !checkedWidgetStates[i], "HUD off control has an enabled widget");
        }
        this.exercise = exercise;
        if (diagnostics && fpsOnly) fpsCheck = new FpsCheck();
        if (diagnostics && Boolean.getBoolean("phaze.hudEffectsBench.gpuTimers")) gpu = new HudGpuTimers(CPU_SECTIONS.length);
        active = this;
    }

    public void stop() {
        if (active != this) return;
        active = null;
        if (gpu != null) gpu.close();
    }
    public static void stopAll() { if (active != null) active.stop(); }
    public HudEffectsBenchmarkData.Frames frames() { return frames; }
    public boolean finished() { return failure != null || frames.done(); }
    public void verify() {
        HudEffectsBenchmarkData.check(failure == null, failure == null ? "" : failure);
        HudEffectsBenchmarkData.check(frames.done(), "Frame window did not finish");
        if (diagnostics && !off) {
            HudEffectsBenchmarkData.check((fpsOnly || batchCaptures > 0) && commits >= batchCaptures,
                    "Missing completed HUD batch in diagnostics");
            HudEffectsBenchmarkData.check(cpuCalls[4] >= snapshots,
                    "Missing blur preparation hook for a captured world input");
        }
    }

    public static void frame(MinecraftClient client, boolean tick) {
        frameHookSeen = true;
        HudEffectsBenchmarkProbe probe = active;
        if (probe == null || probe.finished()) return;
        long now = System.nanoTime();
        boolean chat = probe.exercise == null ? probe.chat : probe.exercise.chat();
        if (!tick || client.world == null || client.player == null || (chat ? !(client.currentScreen instanceof ChatScreen) : client.currentScreen != null)
                || client.getOverlay() != null || client.isPaused() || client.options.hudHidden
                || client.getWindow().isMinimized()) {
            probe.failure = "Normal, unpaused in-world frame conditions changed";
            return;
        }
        for (int i = 0; i < probe.checkedWidgets.length; i++)
            if (probe.checkedWidgets[i].isEnabled() != probe.checkedWidgetStates[i]) {
                probe.failure = "HUD widget state changed during frame window";
                return;
            }
        if (recordingDiagnostics()) {
            probe.diagnosticFrames++;
            if (probe.gpu != null) probe.gpu.poll();
            // Motion and transitions use large radii. A new source alone does not prove the filter ran.
            if (probe.exercise != null) probe.exercise.observed(client, now, probe.presentedBatch,
                    probe.presentedBlur && probe.lastKawaseFrame == probe.diagnosticFrames - 1,
                    probe.cpuElapsed[1]); // cumulative CustomHudRenderer.renderFrame time
            if (probe.presentedBatch) probe.batchCapture(now);
            if (probe.presentedBlur) probe.blurPresented(now);
            probe.presentedBatch = probe.presentedBlur = false;
        }
        try {
            probe.frames.frame(now);
            if (probe.exercise != null && !probe.finished()) probe.exercise.next(client, now, probe.cpuElapsed[1]);
        } catch (IllegalArgumentException e) {
            probe.failure = e.getMessage();
        }
    }

    public static boolean recordingDiagnostics() {
        return active != null && active.diagnostics && active.frames.sampling() && active.failure == null;
    }

    public static void beginCpuSection(int section) {
        if (!recordingDiagnostics()) return;
        HudEffectsBenchmarkProbe p = active;
        if (p.cpuDepth[section]++ == 0) {
            if (p.gpu != null && (section == 1 || section == 3 || section == 6 || section == 7 || section == 10)) p.gpu.begin(section);
            p.cpuStarted[section] = System.nanoTime();
        }
    }

    public static void endCpuSection(int section) {
        HudEffectsBenchmarkProbe p = active;
        if (p == null || p.cpuDepth[section] == 0) return;
        if (--p.cpuDepth[section] == 0) {
            p.cpuElapsed[section] += System.nanoTime() - p.cpuStarted[section];
            p.cpuCalls[section]++;
            if (p.gpu != null) p.gpu.end(section);
            if (section == 1 && p.fpsCheck != null) p.fpsCheck.observe(p.presentedBatch);
        }
    }

    // Read at renderFrame RETURN. Minecraft can update its counter before MinecraftClient.render TAIL.
    private static final class FpsCheck {
        private final Object labels;
        private final Field frames;
        private boolean blitted;
        private int lastSource, lastLabel;
        private long checked, changes, mismatches, missedCompositions, missingBlits;

        FpsCheck() {
            try {
                Field cache = CustomHudRenderer.class.getDeclaredField("LABELS");
                cache.setAccessible(true);
                labels = cache.get(null);
                frames = labels.getClass().getDeclaredField("frames");
                frames.setAccessible(true);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Cannot locate cached HUD FPS label", e);
            }
        }

        void observe(boolean presentedBatch) {
            int source = MinecraftClient.getInstance().getCurrentFps();
            try {
                lastLabel = frames.getInt(labels);
            } catch (IllegalAccessException e) {
                throw new AssertionError("Cannot read cached HUD FPS label", e);
            }
            if (checked == 0 && blitted) HudBenchmarkLayout.observeCachedFps();
            if (checked > 0 && source != lastSource) {
                changes++;
                if (!presentedBatch) missedCompositions++;
            }
            if (!blitted) missingBlits++;
            if (lastLabel != source) mismatches++;
            lastSource = source;
            checked++;
            blitted = false;
        }

        void report(Map<String, Object> result, long diagnosticFrames, double seconds, long captures) {
            // The first observed frame may have crossed an FPS boundary before the sample began.
            boolean onChangeOnly = changes <= captures && captures <= changes + 1;
            result.put("fpsLabelOnlyOnChange", onChangeOnly);
            result.put("fpsLabelVerified", onChangeOnly && checked == diagnosticFrames && checked > 0
                    && mismatches == 0 && missedCompositions == 0 && missingBlits == 0);
            result.put("fpsLabelCheckedFrames", checked);
            result.put("fpsSourceChanges", changes);
            result.put("fpsSourceChangesPerSecond", changes / seconds);
            result.put("fpsLabelMismatches", mismatches);
            result.put("fpsLabelMissedCompositions", missedCompositions);
            result.put("fpsLabelMissingBlits", missingBlits);
            result.put("fpsSourceLastValue", lastSource);
            result.put("fpsLabelLastValue", lastLabel);
        }
    }

    public static void opened(HudCapture capture, boolean isBatch) {
        if (capture == null || !recordingDiagnostics()) return;
        if (isBatch) active.batch = capture;
        else active.child = capture;
    }

    public static void closed(HudCapture capture) {
        if (!recordingDiagnostics()) return;
        HudEffectsBenchmarkProbe p = active;
        if (capture == p.batch) {
            p.batch = null;
            p.readyBatch = capture.wasSuccessful();
            p.readyBlur = p.readyBatch && p.newBlur;
            if (p.readyBatch) {
                p.commits++;
                p.newBlur = false;
            }
        } else if (capture == p.child) {
            p.child = null;
            if (capture.wasSuccessful()) p.childCaptures++;
        }
    }

    public static void composed() {
        if (!recordingDiagnostics()) return;
        if (active.fpsCheck != null) active.fpsCheck.blitted = BatchedHudBuffer.INSTANCE.hasContent();
        if (!active.readyBatch || !BatchedHudBuffer.INSTANCE.hasContent()) return;
        active.presentedBatch = true;
        active.presentedBlur |= active.readyBlur;
        active.readyBatch = active.readyBlur = false;
    }

    private void batchCapture(long now) {
        if (previousBatch != 0 && batchIntervalCount < batchIntervals.length)
            batchIntervals[batchIntervalCount++] = now - previousBatch;
        previousBatch = now;
        batchCaptures++;
    }

    public static void guiSubmission() {
        if (recordingDiagnostics()) active.guiSubmissions++;
    }

    public static void blurSnapshot() {
        if (recordingDiagnostics()) {
            active.newBlur = true;
            active.snapshots++;
        }
    }

    public static void kawaseRun() {
        if (!recordingDiagnostics()) return;
        active.kawaseRuns++;
        if (active.lastKawaseFrame != active.diagnosticFrames) {
            active.kawaseFrames++;
            active.lastKawaseFrame = active.diagnosticFrames;
        }
    }

    private void blurPresented(long now) {
        if (previousBlur != 0 && blurIntervalCount < blurIntervals.length)
            blurIntervals[blurIntervalCount++] = now - previousBlur;
        previousBlur = now;
        blurSnapshots++;
    }

    public static void layout(int index, Module owner, float x, float y, float width, float height, boolean cached) {
        if (!recordingDiagnostics() || index < 0 || index >= active.owners.length || owner == null
                || !owner.isEnabled() || width <= 0 || height <= 0) return;
        HudEffectsBenchmarkProbe p = active;
        p.owners[index] = owner;
        if (!cached) p.layouts[index]++;
        float[] b = p.bounds[index];
        b[0] = x; b[1] = y; b[2] = width; b[3] = height;
    }

    public Map<String, Object> diagnosticResult(List<String> expectedWidgets, int width, int height) {
        verify();
        if (off) {
            HudEffectsBenchmarkData.check(diagnosticFrames > 0 && cpuCalls[1] > 0, "No HUD frame hook in off control");
            HudEffectsBenchmarkData.check(expectedWidgets.isEmpty() && commits == 0 && childCaptures == 0
                    && snapshots == 0 && guiSubmissions == 0 && cpuCalls[2] == 0 && cpuCalls[3] == 0,
                    "HUD-off control rendered, captured or replayed panel content");
        }
        double seconds = frames.sampleSeconds();
        List<Map<String, Object>> observed = new ArrayList<>();
        List<String> visible = new ArrayList<>();
        for (int i = 0; i < owners.length; i++) {
            if (owners[i] == null) continue;
            float[] b = bounds[i];
            boolean intersects = b[0] + b[2] > 0 && b[1] + b[3] > 0 && b[0] < width && b[1] < height;
            Map<String, Object> widget = new LinkedHashMap<>();
            widget.put("module", owners[i].getName());
            widget.put("layoutCallbacks", layouts[i]);
            widget.put("boundsPixels", List.of(b[0], b[1], b[2], b[3]));
            widget.put("intersectsFramebuffer", intersects);
            widget.put("fullyInsideFramebuffer", b[0] >= 0 && b[1] >= 0 && b[0] + b[2] <= width && b[1] + b[3] <= height);
            observed.add(widget);
            if (intersects) visible.add(owners[i].getName());
        }
        List<String> missing = expectedWidgets.stream().filter(name -> !visible.contains(name)).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("actualSeconds", seconds);
        result.put("checkedHudModuleCount", checkedWidgets.length);
        result.put("diagnosticFrames", diagnosticFrames);
        result.put("successfulBatchCommits", commits);
        result.put("successfulWorldInputs", snapshots);
        result.put("batchCaptures", batchCaptures);
        result.put("batchCapturesPerSecond", batchCaptures / seconds);
        result.put("batchCaptureIntervals", eventIntervals(batchIntervals, batchIntervalCount, batchCaptures));
        result.put("aggregateChildCaptures", childCaptures);
        result.put("capturedGuiSubmissions", guiSubmissions);
        result.put("guiSubmissionsPerBatchCapture", batchCaptures == 0 ? 0 : guiSubmissions / (double) batchCaptures);
        result.put("hudBlurWorldSnapshots", blurSnapshots);
        result.put("hudBlurWorldSnapshotsPerSecond", blurSnapshots / seconds);
        result.put("kawaseRuns", kawaseRuns);
        result.put("kawaseFramesPerSecond", kawaseFrames / seconds);
        result.put("hudBlurWorldSnapshotIntervals", eventIntervals(blurIntervals, blurIntervalCount, blurSnapshots));
        result.put("widgets", observed);
        result.put("observedWidgetCount", visible.size());
        result.put("missingOrOffscreenWidgets", missing);
        result.put("visibilityVerified", missing.isEmpty());
        if (exercise != null) exercise.report(result);
        if (fpsCheck != null) fpsCheck.report(result, diagnosticFrames, seconds, batchCaptures);
        List<Map<String, Object>> cpu = new ArrayList<>();
        for (int section = 0; section < CPU_SECTIONS.length; section++) {
            Map<String, Object> timing = new LinkedHashMap<>();
            timing.put("section", CPU_SECTIONS[section]);
            timing.put("calls", cpuCalls[section]);
            timing.put("meanCallUs", cpuCalls[section] == 0 ? 0 : cpuElapsed[section] / (double) cpuCalls[section] / 1e3);
            timing.put("meanFrameUs", diagnosticFrames == 0 ? 0 : cpuElapsed[section] / (double) diagnosticFrames / 1e3);
            cpu.add(timing);
        }
        result.put("cpuWallTime", cpu);
        if (gpu != null) gpu.report(result, CPU_SECTIONS);
        result.put("cpuTimingScope", "Nested CPU wall times during separate diagnostics only; includes scheduling/driver waits, not GPU execution time");
        result.put("scope", "Distinct committed compositions at client frame end. Blur counts new input revisions in those compositions. Excludes monitor scanout.");
        return result;
    }

    private static Map<String, Object> eventIntervals(long[] intervals, int count, long events) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("retainedIntervals", count);
        result.put("unretainedIntervals", Math.max(0, events - 1 - count));
        if (count > 0) {
            long[] sorted = Arrays.copyOf(intervals, count);
            Arrays.sort(sorted);
            result.put("p95Ms", sorted[(int) Math.ceil(count * 0.95) - 1] / 1e6);
            result.put("p99Ms", sorted[(int) Math.ceil(count * 0.99) - 1] / 1e6);
            result.put("maxMs", sorted[count - 1] / 1e6);
            result.put("medianMs", (sorted[(count - 1) / 2] / 2.0 + sorted[count / 2] / 2.0) / 1e6);
        }
        return result;
    }
}
