package vorga.phazeclient.util;

import com.sun.management.ThreadMXBean;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.util.math.Box;
import net.minecraft.world.debug.gizmo.Gizmo;
import net.minecraft.world.debug.gizmo.GizmoCollector;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import net.minecraft.world.debug.gizmo.VisibilityConfigurable;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;

/** Optional CPU-only current-path measurement; no v1.2/FPS/GPU comparison is implied. */
public final class HitboxPerformanceBench {
    private static volatile long sink;
    private static final int FRAMES = 100_000;

    public static void main(String[] args) {
        System.out.println("Current CPU path only; cached styles and native primary-box enqueue. No full entity draw, GPU or FPS claim.");
        HitboxRenderStats.setEnabled(false);
        for (int count : new int[]{1, 10, 50}) {
            for (boolean filled : new boolean[]{false, true}) {
                Work work = new Work(count, filled);
                try (var scope = GizmoDrawing.using(work)) {
                    benchmark(count + " entities, " + (filled ? "fill+outline" : "outline") + ", style lookup", work::styles);
                    benchmark(count + " entities, " + (filled ? "fill+outline" : "outline") + ", native box enqueue", work::boxes);
                }
            }
        }
        if (sink == 0) throw new AssertionError("Benchmark output must be consumed");
    }

    private static void benchmark(String name, Runnable work) {
        for (int i = 0; i < FRAMES; i++) work.run();
        double[] nanos = new double[7], bytes = new double[7];
        var bean = ManagementFactory.getThreadMXBean();
        ThreadMXBean memory = bean instanceof ThreadMXBean supported && supported.isThreadAllocatedMemorySupported() ? supported : null;
        if (memory != null && !memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        for (int round = 0; round < nanos.length; round++) {
            long allocated = memory == null ? 0 : memory.getThreadAllocatedBytes(thread);
            long start = System.nanoTime();
            for (int i = 0; i < FRAMES; i++) work.run();
            nanos[round] = (System.nanoTime() - start) / (double) FRAMES;
            bytes[round] = memory == null ? Double.NaN : (memory.getThreadAllocatedBytes(thread) - allocated) / (double) FRAMES;
        }
        Arrays.sort(nanos);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "%s: %.1f ns/frame, %.1f B/frame%n", name, nanos[3], bytes[3]);
    }

    private static final class Work implements GizmoCollector {
        private final HitboxStyleCache styles = new HitboxStyleCache();
        private final Box[] boxes;
        private final DrawStyle[] retainedStyles;
        private final Gizmo[] retainedGizmos;
        private final boolean filled;
        private int cursor;

        Work(int count, boolean filled) {
            this.filled = filled;
            boxes = new Box[count];
            retainedStyles = new DrawStyle[count];
            retainedGizmos = new Gizmo[count];
            for (int i = 0; i < count; i++) boxes[i] = new Box(i - 0.3, 64, -12.3, i + 0.3, 65.8, -11.7);
        }

        void styles() {
            for (int i = 0; i < boxes.length; i++) retainedStyles[i] = style(i);
            sink += retainedStyles[0].stroke();
        }

        void boxes() {
            cursor = 0;
            for (int i = 0; i < boxes.length; i++) GizmoDrawing.box(boxes[i], style(i));
            sink += cursor;
        }

        private DrawStyle style(int entity) {
            boolean target = entity == 0;
            return styles.get(target, target ? 0xFFFF3030 : -1, 1.5F, filled, 0.3F);
        }

        @Override
        public VisibilityConfigurable collect(Gizmo gizmo) {
            retainedGizmos[cursor++] = gizmo;
            return GizmoCollector.NOOP_CONFIGURABLE;
        }
    }
}
