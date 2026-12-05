package vorga.phazeclient.implement.features.modules.other;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.sun.management.ThreadMXBean;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Quaternionf;
import vorga.phazeclient.api.system.render.QueuedVertexConsumers;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Optional CPU/allocation comparison with the previous packed replay path, writing the
 * same vertices to real native BufferBuilders. No window, GPU submission or FPS claim.
 * Geometry creation, texture loading, model posing and pixel comparisons are outside samples.
 */
public final class ThreeDSkinsCpuBenchmark {
    private static final MatrixStack IDENTITY = new MatrixStack();
    private static volatile long consumedBytes;

    public static void main(String[] args) throws Exception {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemorySupported()) throw new IllegalStateException("Thread allocation counters unavailable");
        bean.setThreadAllocatedMemoryEnabled(true);
        int rounds = Integer.getInteger("phaze.skins.bench.rounds", 7);
        int warmups = Integer.getInteger("phaze.skins.bench.warmups", 5);
        int frames = Integer.getInteger("phaze.skins.bench.frames", 2);
        if (rounds < 3 || warmups < 1 || frames < 1) throw new IllegalArgumentException("Invalid benchmark sampling settings");
        System.out.println("3D Skins CPU benchmark; previous packed versus indexed point replay; native BufferBuilder output; no GPU/FPS measurement");
        System.out.printf(Locale.ROOT, "JVM=%s; VM=%s; OS=%s %s; processors=%d; rounds=%d; warmups=%d; frames=%d%n",
                System.getProperty("java.version"), System.getProperty("java.vm.name"), System.getProperty("os.name"),
                System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors(), rounds, warmups, frames);
        System.out.println("comparison,case,players,before_vertices,after_vertices,before_upload_bytes,after_upload_bytes,before_ms,after_ms,cpu_ratio,before_alloc_bytes,after_alloc_bytes");
        for (boolean sameGeometry : new boolean[]{true, false}) {
        for (int pattern : new int[]{1, 2, 3}) {
            for (int players : new int[]{1, 32, 128}) {
                Fixture fixture = new Fixture(pattern, players, sameGeometry);
                try (BufferAllocator allocator = new BufferAllocator(Math.max(fixture.vertices, fixture.beforeVertices) * 36)) {
                    ThreeDSkinsReference.Queue queue = new ThreeDSkinsReference.Queue();
                    for (int warmup = 0; warmup < warmups; warmup++) {
                        run(fixture, false, frames, queue, allocator);
                        run(fixture, true, frames, queue, allocator);
                    }
                    double[] before = new double[rounds], after = new double[rounds];
                    long[] beforeAlloc = new long[rounds], afterAlloc = new long[rounds];
                    for (int round = 0; round < rounds; round++) {
                        // Alternate paired order so the optimized version does not always run hotter.
                        for (int order = 0; order < 2; order++) {
                            boolean optimized = ((round + order) & 1) != 0;
                            long allocated = bean.getCurrentThreadAllocatedBytes();
                            long start = System.nanoTime();
                            run(fixture, optimized, frames, queue, allocator);
                            long elapsed = System.nanoTime() - start;
                            long bytes = bean.getCurrentThreadAllocatedBytes() - allocated;
                            (optimized ? after : before)[round] = elapsed / (frames * 1e6);
                            (optimized ? afterAlloc : beforeAlloc)[round] = bytes / frames;
                        }
                    }
                    Arrays.sort(before); Arrays.sort(after); Arrays.sort(beforeAlloc); Arrays.sort(afterAlloc);
                    int middle = rounds / 2;
                    System.out.printf(Locale.ROOT, "%s,%s,%d,%d,%d,%d,%d,%.4f,%.4f,%.3f,%d,%d%n",
                            sameGeometry ? "same-reference-geometry" : "previous-release-to-current",
                            new String[]{"", "dense-wide", "holes-slim", "patches-wide"}[pattern],
                            players, fixture.beforeVertices, fixture.vertices, fixture.beforeVertices * 36L, fixture.vertices * 36L, before[middle], after[middle],
                            before[middle] / after[middle], beforeAlloc[middle], afterAlloc[middle]);
                }
            }
        }
        }
        System.out.println("Consumed native bytes: " + consumedBytes);
    }

    private static void run(Fixture fixture, boolean optimized, int frames, ThreeDSkinsReference.Queue queue,
                            BufferAllocator allocator) {
        for (int frame = 0; frame < frames; frame++) {
            BufferBuilder buffer = new BufferBuilder(allocator, VertexFormat.DrawMode.QUADS,
                    VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL);
            for (int player = 0; player < fixture.poses.length; player++) {
                int light = 0x00B00070 + (player % 4) * 0x100010;
                int overlay = 0x000A0003;
                int color = (player & 1) == 0 ? 0xFFFFFFFF : 0x26FFFFFF;
                RenderLayer layer = fixture.layers[player & 1];
                {
                    // This is the new production ownership boundary: six poses and shared geometry.
                    MatrixStack.Entry[] poses = new MatrixStack.Entry[6];
                    for (int part = 0; part < 6; part++) poses[part] = fixture.poses[player][part].copy();
                    queue.api.submitCustom(IDENTITY, layer, (ignored, consumer) -> {
                        for (int part = 0; part < 6; part++) {
                            if (optimized) fixture.meshes[part].render(poses[part], consumer, light, overlay, color);
                            else fixture.baselines[part].render(poses[part], consumer, light, overlay, color);
                        }
                    });
                }
            }
            queue.replay(ignored -> buffer);
            try (BuiltBuffer built = buffer.end()) { consumedBytes += built.getBuffer().remaining(); }
            allocator.clear();
        }
    }

    private static final class Fixture {
        private final List<List<ThreeDSkinsVoxelizer.VoxelQuad>> quads = new ArrayList<>();
        private final ThreeDSkinsMesh[] meshes = new ThreeDSkinsMesh[6];
        private final ThreeDSkinsPackedBaseline[] baselines = new ThreeDSkinsPackedBaseline[6];
        private final MatrixStack.Entry[][] poses;
        private final RenderLayer[] layers;
        private int vertices;
        private int beforeVertices;

        private Fixture(int pattern, int players, boolean sameGeometry) throws Exception {
            int[] parts = pattern == 2 ? new int[]{0, 1, 3, 5, 6, 7} : new int[]{0, 1, 2, 4, 6, 7};
            for (int part = 0; part < 6; part++) {
                var geometry = ThreeDSkinsGeometryChecks.currentGeometry(pattern, ThreeDSkinsGeometryChecks.PARTS[parts[part]]);
                quads.add(geometry);
                meshes[part] = geometry;
                var baseline = sameGeometry ? geometry : ThreeDSkinsGeometryChecks.geometry(pattern, .65f, ThreeDSkinsGeometryChecks.PARTS[parts[part]]);
                baselines[part] = new ThreeDSkinsPackedBaseline(baseline);
                beforeVertices += baseline.size() * 4 * players;
                vertices += geometry.size() * 4 * players;
            }
            Identifier skin = Identifier.of("phaze", "tests/skins-cpu-benchmark");
            layers = new RenderLayer[]{RenderLayers.entityCutoutNoCull(skin), RenderLayers.itemEntityTranslucentCull(skin)};
            poses = new MatrixStack.Entry[players][6];
            for (int player = 0; player < players; player++) for (int part = 0; part < 6; part++) {
                MatrixStack matrices = new MatrixStack();
                matrices.translate((player % 8) * 1.25, part * .17, -(player / 8) * 1.25);
                matrices.multiply(new Quaternionf().rotationXYZ(part * .21f, player * .13f, -.14f));
                matrices.scale(.0625f, .0625f, .0625f);
                poses[player][part] = matrices.peek().copy();
            }
        }
    }
}
