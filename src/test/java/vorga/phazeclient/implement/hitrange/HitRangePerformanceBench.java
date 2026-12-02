package vorga.phazeclient.implement.hitrange;

import com.sun.management.ThreadMXBean;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import vorga.phazeclient.implement.features.modules.other.HitRange;

import java.lang.invoke.MethodHandle;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;

/** CPU-only comparison of 1/10/50 complete circles, including Filled's separate outline and quad sorting. */
public final class HitRangePerformanceBench {
    private static volatile long sink;

    public static void main(String[] args) throws Throwable {
        System.out.println("CPU-only geometry benchmark. Excludes player model updates, GL and GPU: NOT in-game FPS.");
        String baselineName = System.getProperty("hitrange.baselineClass");
        Class<?> baselineClass = baselineName == null ? null : Class.forName(baselineName);
        boolean checkBudgets = Boolean.getBoolean("hitrange.checkBudgets");
        System.out.println("Reference: " + (baselineName == null ? "legacy geometry" : baselineName));
        HitRange config = HitRange.getInstance();
        String oldMode = config.renderMode.getSelected();
        float oldSegments = config.circleSegments.getValue(), oldRadius = config.radius.getValue(), oldThickness = config.thickness.getValue();
        try {
            config.circleSegments.setValue(60); config.radius.setValue(3); config.thickness.setValue(0.15F);
            for (String mode : new String[]{"Line", "Thick", "Filled"}) {
                config.renderMode.setSelected(mode);
                MethodHandle emitter = HitRangeGeometryChecks.emitter(mode);
                MethodHandle outline = HitRangeGeometryChecks.emitter("Line");
                if (baselineClass != null) baselineClass.getMethod("computeAngles").invoke(null);
                MethodHandle baseline = baselineClass == null ? null : HitRangeGeometryChecks.emitter(mode, baselineClass);
                MethodHandle baselineOutline = baselineClass == null ? null : HitRangeGeometryChecks.emitter("Line", baselineClass);
                HitRangeGeometryChecks.LegacyGeometry legacy = new HitRangeGeometryChecks.LegacyGeometry(config);
                for (boolean transformed : new boolean[]{false, true}) {
                    for (int players : new int[]{1, 10, 50}) {
                        MatrixStack[] matrices = new MatrixStack[players];
                        for (int p = 0; p < players; p++) {
                            matrices[p] = new MatrixStack(); matrices[p].translate(p * 5.25, -1.5, -8.25);
                            if (transformed) matrices[p].multiplyPositionMatrix(new org.joml.Matrix4f().rotateXYZ(0.13F, 1.27F, -0.45F));
                        }
                        try (BufferAllocator allocator = new BufferAllocator(262144);
                             BufferAllocator outlineAllocator = new BufferAllocator(131072)) {
                            Work old = () -> frame(mode, matrices, allocator, outlineAllocator, baselineClass == null ? legacy : null, baseline, baselineOutline);
                            Work current = () -> frame(mode, matrices, allocator, outlineAllocator, null, emitter, outline);
                            for (int warm = 0; warm < 10000; warm++) { old.run(); current.run(); }
                            double[] before = new double[7], after = new double[7], beforeBytes = new double[7], afterBytes = new double[7];
                            for (int round = 0; round < 7; round++) {
                                if ((round & 1) == 0) { before[round] = measure(old, beforeBytes, round); after[round] = measure(current, afterBytes, round); }
                                else { after[round] = measure(current, afterBytes, round); before[round] = measure(old, beforeBytes, round); }
                            }
                            Arrays.sort(before); Arrays.sort(after); Arrays.sort(beforeBytes); Arrays.sort(afterBytes);
                            System.out.printf(Locale.ROOT, "%s, %s, %d circles x 60 segments: %.3f -> %.3f us/frame, heap %.0f -> %.0f B/frame%n",
                                    mode, transformed ? "rotated" : "translated", players, before[3] / 1000, after[3] / 1000, beforeBytes[3], afterBytes[3]);
                            if (checkBudgets) {
                                double heapBudget = mode.equals("Thick") ? 1024 + 32 * 60 * players : 1024;
                                if (afterBytes[3] > heapBudget) throw new AssertionError("Frame allocation budget exceeded: " + mode);
                                double timeBudget = before[3] * 1.25 + (players == 1 ? 1000 : 0);
                                if (after[3] > timeBudget)
                                    throw new AssertionError("CPU median exceeded 25% regression budget (+1 us for a single circle): " + mode + ", population=" + players);
                            }
                        }
                    }
                }
            }
            if (checkBudgets) System.out.println("CPU median/allocation budgets passed (timing checks require a quiet machine).");
        } finally {
            config.renderMode.setSelected(oldMode); config.circleSegments.setValue(oldSegments);
            config.radius.setValue(oldRadius); config.thickness.setValue(oldThickness);
        }
    }

    private static void frame(String mode, MatrixStack[] matrices, BufferAllocator allocator, BufferAllocator outlineAllocator,
                              HitRangeGeometryChecks.LegacyGeometry legacy, MethodHandle current, MethodHandle outline) throws Throwable {
        BufferBuilder builder = new BufferBuilder(allocator, HitRangeGeometryChecks.drawMode(mode), VertexFormats.POSITION_COLOR);
        BufferBuilder outlineBuilder = mode.equals("Filled")
                ? new BufferBuilder(outlineAllocator, HitRangeGeometryChecks.drawMode("Line"), VertexFormats.POSITION_COLOR) : null;
        for (MatrixStack matrix : matrices) {
            if (legacy != null) legacy.emit(mode, matrix, builder, 0.125F, 0x804080C0);
            else current.invokeExact(matrix, builder, 0.125F, 0x804080C0);
            if (outlineBuilder != null) {
                if (legacy != null) legacy.emit("Line", matrix, outlineBuilder, 0.125F + 0.0015F, 0x804080C0);
                else outline.invokeExact(matrix, outlineBuilder, 0.125F + 0.0015F, 0x804080C0);
            }
        }
        if (outlineBuilder != null) {
            try (BuiltBuffer built = outlineBuilder.end()) {
                if (built.getDrawParameters().vertexCount() != 120 * matrices.length)
                    throw new AssertionError("Missing Filled outline geometry");
                sink += built.getDrawParameters().vertexCount();
            }
        }
        try (BuiltBuffer built = builder.end()) {
            int verticesPerCircle = mode.equals("Line") ? 120 : mode.equals("Thick") ? 240 : 180;
            if (built.getDrawParameters().vertexCount() != verticesPerCircle * matrices.length)
                throw new AssertionError("Missing circle geometry: " + mode);
            if (mode.equals("Thick")) built.sortQuads(allocator, com.mojang.blaze3d.systems.VertexSorter.BY_DISTANCE);
            sink += Float.floatToIntBits(built.getBuffer().getFloat(0));
        }
        allocator.clear();
        outlineAllocator.clear();
    }

    private static double measure(Work work, double[] allocations, int round) throws Throwable {
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId(), bytes = bean.getThreadAllocatedBytes(thread), start = System.nanoTime();
        for (int frame = 0; frame < 2000; frame++) work.run();
        long elapsed = System.nanoTime() - start;
        allocations[round] = (double) (bean.getThreadAllocatedBytes(thread) - bytes) / 2000;
        return (double) elapsed / 2000;
    }
    private interface Work { void run() throws Throwable; }
}
