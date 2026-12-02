package vorga.phazeclient.implement.features.modules.other;

import com.sun.management.ThreadMXBean;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Controlled CPU microbenchmark only; the real-entity/full-frame benchmark belongs to the client suite. */
public final class PredictionOptimizationBench {
    private static final Matrix4f PROJECTION = new Matrix4f().perspective((float) Math.toRadians(70), 16F / 9, .05F, 1024);
    private static final Matrix4f LINE_CLIP = new Matrix4f(PROJECTION).scale(PredictionLineCuller.VIEW_SHRINK);
    private static volatile long sink;

    public static void main(String[] args) throws Exception {
        Class<?> beforeType = beforeType();
        System.out.println("CPU-only synthetic 300-segment paths; 20 Hz result publication / six 120 Hz render iterations, moving heads.");
        System.out.println("Baseline batch: " + beforeType.getSimpleName() + "; original copy/full scan vs indexed view + reject-only culling.");
        System.out.println("No entity scene, GL context, GPU timing, full-frame timing or FPS measurement is performed here.");
        for (String visibility : new String[]{"all-visible", "mixed", "offscreen"}) for (int count : new int[]{1, 10, 50}) {
            try (Work work = new Work(count, visibility, beforeType)) {
                int frames = Math.max(60, 1800 / count);
                for (int i = 0; i < frames * 3; i++) { work.frame(false); work.frame(true); }
                double[] before = new double[7], after = new double[7], beforeBytes = new double[7], afterBytes = new double[7];
                for (int round = 0; round < 7; round++) {
                    if ((round & 1) == 0) {
                        before[round] = measure(work, false, frames, beforeBytes, round);
                        after[round] = measure(work, true, frames, afterBytes, round);
                    } else {
                        after[round] = measure(work, true, frames, afterBytes, round);
                        before[round] = measure(work, false, frames, beforeBytes, round);
                    }
                }
                Arrays.sort(before); Arrays.sort(after); Arrays.sort(beforeBytes); Arrays.sort(afterBytes);
                System.out.printf(Locale.ROOT, "%s paths=%d: %.3f -> %.3f us/iteration (%.2fx), heap %.0f -> %.0f B/iteration%n",
                        visibility, count, before[3] / 1000, after[3] / 1000,
                        before[3] / after[3], beforeBytes[3], afterBytes[3]);
            }
        }
        if (sink == 0) throw new AssertionError("Native geometry work was not consumed");
    }

    private static Class<?> beforeType() throws Exception {
        String path = System.getProperty("phaze.prediction.optimizationBaseline");
        if (path == null || path.isBlank()) {
            System.out.println("No captured pre-change class supplied; comparing current uncull/copy route only (endpoint reuse in both).");
            return PredictionRenderBatch.class;
        }
        String original = PredictionRenderBatch.class.getName().replace('.', '/');
        String renamed = original + "BeforeOptimization";
        ClassWriter writer = new ClassWriter(0);
        new ClassReader(Files.readAllBytes(Path.of(path))).accept(new ClassRemapper(writer, new SimpleRemapper(original, renamed)), 0);
        return MethodHandles.lookup().defineClass(writer.toByteArray());
    }

    private static double measure(Work work, boolean optimized, int frames, double[] bytes, int round) {
        var bean = ManagementFactory.getThreadMXBean();
        ThreadMXBean memory = bean instanceof ThreadMXBean supported && supported.isThreadAllocatedMemorySupported() ? supported : null;
        if (memory != null && !memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        long allocated = memory == null ? 0 : memory.getThreadAllocatedBytes(thread), start = System.nanoTime();
        for (int i = 0; i < frames; i++) work.frame(optimized);
        long elapsed = System.nanoTime() - start;
        bytes[round] = memory == null ? Double.NaN : (double) (memory.getThreadAllocatedBytes(thread) - allocated) / frames;
        return (double) elapsed / frames;
    }

    private static final class Work implements AutoCloseable {
        private final Predictions.ProjectileTrail[] trails;
        private final Vec3d[] positions;
        private final Driver before, after;
        private final MatrixStack matrices = new MatrixStack();
        private final Quaternionf rotation = new Quaternionf();
        private int oldFrame, newFrame;

        Work(int count, String visibility, Class<?> beforeType) throws Exception {
            before = new Driver(beforeType);
            after = new Driver(PredictionRenderBatch.class);
            trails = new Predictions.ProjectileTrail[count];
            positions = new Vec3d[count];
            for (int i = 0; i < count; i++) {
                // Mixed includes edge-crossing paths even at N=1; larger sets also include inside/outside paths.
                double x = switch (visibility) {
                    case "all-visible" -> 0;
                    case "offscreen" -> 100;
                    case "mixed" -> switch (i % 3) { case 0 -> 20; case 1 -> 0; default -> 100; };
                    default -> throw new IllegalArgumentException("Unknown visibility: " + visibility);
                };
                var path = PredictionOptimizationChecks.path(x + i * .01, 300);
                trails[i] = new Predictions.ProjectileTrail(null, PredictionOptimizationChecks.result(path));
                positions[i] = path.getFirst().lerp(path.get(1), .4);
            }
        }

        void frame(boolean optimized) {
            Driver batch = optimized ? after : before;
            try {
                int frame = optimized ? newFrame++ : oldFrame++;
                batch.begin.invoke(batch.value, matrices, rotation, PROJECTION, 800F, 2F, true);
                if (optimized) batch.cull.invoke(batch.value, LINE_CLIP, 1920, 1080);
                for (int i = 0; i < trails.length; i++) {
                    if (frame % 6 == 0) {
                        // Charge the index rebuild at 20 Hz / six 120 Hz frames, as on real result publication.
                        trails[i].result = PredictionOptimizationChecks.result(trails[i].result.path());
                    }
                    positions[i] = trails[i].result.path().getFirst().lerp(trails[i].result.path().get(1), (frame % 6) / 6.0);
                    var points = optimized ? trails[i].renderPath(positions[i]) : trails[i].getRemainingPath(positions[i]);
                    batch.trail.invoke(batch.value, points, Vec3d.ZERO, 0xC04287C9, 2F);
                }
                try (BuiltBuffer built = (BuiltBuffer) batch.end.invoke(batch.value)) {
                    sink += built == null ? 1 : built.getDrawParameters().vertexCount() + built.getBuffer().remaining();
                }
            } catch (Throwable failure) { throw new RuntimeException(failure); }
        }

        @Override public void close() throws Exception { try { before.close.close(); } finally { after.close.close(); } }
    }

    private static final class Driver {
        final Object value;
        final AutoCloseable close;
        final MethodHandle begin, cull, trail, end;

        Driver(Class<?> type) throws Exception {
            var constructor = type.getDeclaredConstructor(); constructor.setAccessible(true);
            value = constructor.newInstance();
            close = (AutoCloseable) value;
            begin = method(type, "begin", void.class, MatrixStack.class, Quaternionf.class, Matrix4f.class, float.class, float.class, boolean.class);
            trail = method(type, "trail", void.class, List.class, Vec3d.class, int.class, float.class);
            end = method(type, "endLines", BuiltBuffer.class);
            cull = type == PredictionRenderBatch.class ? method(type, "cullLines", void.class, Matrix4f.class, int.class, int.class) : null;
        }

        private static MethodHandle method(Class<?> type, String name, Class<?> result, Class<?>... parameters) throws Exception {
            return MethodHandles.lookup().findVirtual(type, name, MethodType.methodType(result, parameters));
        }
    }
}
