package vorga.phazeclient.implement.features.modules.other;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.sun.management.ThreadMXBean;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;

/** Native-buffer replay benchmark through the public reference Mesh API; no reference code inspection. */
final class SkinLayersExternalCpu {
    private static volatile long consumed;

    static void compare(String name, Class<?> meshType, Object[] reference, MatrixStack[] matrices,
                        ThreeDSkinsMesh[] production, int vertices) throws ReflectiveOperationException {
        MethodHandle render = MethodHandles.publicLookup().unreflect(meshType.getMethod("render", ModelPart.class,
                MatrixStack.class, VertexConsumer.class, int.class, int.class, int.class)).asType(MethodType.methodType(
                void.class, Object.class, ModelPart.class, MatrixStack.class, VertexConsumer.class, int.class, int.class, int.class));
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for (int players : new int[]{1, 32, 128}) {
            try (BufferAllocator allocator = new BufferAllocator(vertices * players * 36)) {
                double[][] times = new double[2][7];
                long[][] allocations = new long[2][7];
                for (int round = -5; round < 7; round++) for (int order = 0; order < 2; order++) {
                    int path = (round + order) & 1;
                    long bytes = bean.getCurrentThreadAllocatedBytes(), start = System.nanoTime();
                    BufferBuilder buffer = new BufferBuilder(allocator, VertexFormat.DrawMode.QUADS,
                            VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL);
                    for (int player = 0; player < players; player++) for (int part = 0; part < 6; part++) {
                        if (path == 1) production[part].render(matrices[6 + part].peek(), buffer, 15728880, 655360, -1);
                        else {
                            try { render.invokeExact(reference[part], (ModelPart)null, matrices[part], (VertexConsumer)buffer, 15728880, 655360, -1); }
                            catch (Throwable failure) { throw new AssertionError("Public reference Mesh.render failed", failure); }
                        }
                    }
                    try (var built = buffer.end()) { consumed += built.getBuffer().remaining(); }
                    long elapsed = System.nanoTime() - start, allocated = bean.getCurrentThreadAllocatedBytes() - bytes;
                    if (round >= 0) { times[path][round] = elapsed / 1e6; allocations[path][round] = allocated; }
                    allocator.clear();
                }
                for (int path = 0; path < 2; path++) { Arrays.sort(times[path]); Arrays.sort(allocations[path]); }
                System.out.printf(Locale.ROOT, "EXTERNAL_CPU,%s,%d,%d,%.4f,%.4f,%d,%d%n", name, players,
                        vertices * players, times[0][3], times[1][3], allocations[0][3], allocations[1][3]);
            }
        }
    }
}
