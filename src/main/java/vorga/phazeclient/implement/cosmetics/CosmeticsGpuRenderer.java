package vorga.phazeclient.implement.cosmetics;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import vorga.phazeclient.api.system.render.IrisCompat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.*;

import static vorga.phazeclient.implement.cosmetics.BlockbenchWingModel.GeometryBatch;

final class CosmeticsGpuRenderer {
    private static final int MAX_BONES = 170, BYTES = MAX_BONES * 96;
    private static final boolean ENABLED = !Boolean.getBoolean("phaze.cosmetics.cpu");
    private static boolean compatible;

    static void beginFrame() { compatible = ENABLED && !IrisCompat.isShaderPackInUse(); }
    private static final RenderPipeline PIPELINE = pipeline(false);
    private static final RenderPipeline TRAILS = pipeline(true);

    private static RenderPipeline pipeline(boolean trail) {
        var builder = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", trail ? "pipeline/cosmetic_trails" : "pipeline/cosmetic_instances"))
            .withVertexShader(Identifier.of("phaze", "core/cosmetics_instanced"))
            .withFragmentShader(Identifier.ofVanilla("core/entity"))
            .withShaderDefine("ALPHA_CUTOUT", .1f).withShaderDefine("NO_OVERLAY")
            .withShaderDefine("PER_FACE_LIGHTING")
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
            .withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
            .withUniform("Fog", UniformType.UNIFORM_BUFFER)
            .withUniform("Bones", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0").withSampler("Sampler2")
            .withVertexFormat(VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL, VertexFormat.DrawMode.QUADS)
            .withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
            .withDepthWrite(!trail).withCull(false);
        if (trail) builder.withBlend(com.mojang.blaze3d.pipeline.BlendFunction.TRANSLUCENT);
        return builder.build();
    }
    private static final Map<List<GeometryBatch>, Mesh> meshes = new IdentityHashMap<>();
    private static final List<Mesh> active = new ArrayList<>();
    private static final List<TrailRun> trailRuns = new ArrayList<>();
    private static final List<TrailDraw> trailDraws = new ArrayList<>();
    private static int trailRunCount;
    private static Boolean ready;
    static long draws, instances;

    static Mesh begin(List<GeometryBatch> parts, Identifier texture, int light, boolean trail) {
        return begin(parts, texture, light, trail, parts);
    }

    static Mesh begin(List<GeometryBatch> parts, Identifier texture, int light, boolean trail,
                      List<GeometryBatch> visible) {
        if (!compatible) return null;
        if (ready == null) ready = RenderSystem.getDevice().precompilePipeline(PIPELINE).isValid()
                && RenderSystem.getDevice().precompilePipeline(TRAILS).isValid();
        if (!ready) return null;
        Mesh mesh = meshes.get(parts);
        if (mesh == null) {
            mesh = new Mesh(parts, texture, trail);
            meshes.put(parts, mesh);
        }
        if (mesh.capacity == 0) return null;
        if (mesh.count == 0) active.add(mesh);
        int instance = mesh.count++;
        int page = instance / mesh.capacity;
        if (page == mesh.pages.size()) mesh.pages.add(new Page());
        mesh.target = mesh.pages.get(page).data;
        mesh.light = light;
        if (trail) {
            if (mesh.selections.size() == instance) mesh.selections.add(null);
            mesh.selections.set(instance, mesh.selection(parts, visible));
            TrailRun last = trailRunCount == 0 ? null : trailRuns.get(trailRunCount - 1);
            if (last != null && last.mesh == mesh && last.first + last.count == instance) last.count++;
            else {
                if (trailRunCount == trailRuns.size()) trailRuns.add(new TrailRun());
                TrailRun run = trailRuns.get(trailRunCount++);
                run.mesh = mesh;
                run.first = instance;
                run.count = 1;
            }
        }
        return mesh;
    }

    private static final class TrailRun {
        Mesh mesh;
        int first, count;
    }

    private static final class TrailDraw {
        Mesh mesh;
        int page, firstIndex, indexCount, instances;
    }

    private static final class Page {
        final ByteBuffer data = MemoryUtil.memAlloc(BYTES);
        final GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "Phaze bone palette",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, BYTES);
    }

    static final class Mesh {
        private record BoneKey(List<?> parents, boolean emissive) {}
        final List<GeometryBatch> bones = new ArrayList<>();
        final List<Page> pages = new ArrayList<>();
        final List<int[]> selections = new ArrayList<>();
        final Map<List<GeometryBatch>, int[]> selectionCache = new IdentityHashMap<>();
        final Map<GeometryBatch, Integer> quadStarts = new IdentityHashMap<>();
        final Identifier texture;
        final int capacity;
        GpuBuffer vertices;
        int indices, light, count;
        final boolean trail;
        float[] centers;
        int[] centerBones;
        int[] depthKeys = new int[0];
        int[] order = new int[0];
        int[] sortWork = new int[0], quadIds = new int[0];
        final int[] radixCounts = new int[256];
        ByteBuffer indexData;
        GpuBuffer sortedIndices;
        ByteBuffer target;

        Mesh(List<GeometryBatch> parts, Identifier texture, boolean trail) {
            this.texture = texture;
            this.trail = trail;
            Map<BoneKey,Integer> ids = new HashMap<>();
            for (GeometryBatch part : parts) {
                BoneKey key = new BoneKey(part.parents(), part.emissive());
                if (!ids.containsKey(key)) {
                    ids.put(key, bones.size());
                    bones.add(part);
                }
                quadStarts.put(part, indices / 6);
                indices += part.vertices().length / 23 * 6;
            }
            capacity = MAX_BONES / bones.size();
            if (capacity == 0) return;
            int copies = trail ? capacity : 1;
            var data = MemoryUtil.memAlloc(indices / 6 * 4 * 36 * copies);
            if (trail) {
                centers = new float[indices / 6 * 6];
                centerBones = new int[indices / 6];
                int q = 0;
                for (GeometryBatch part : parts) {
                    float[] v = part.vertices();
                    for (int i = 0; i < v.length; i += 23, q++) {
                        centers[q * 6] = v[i];
                        centers[q * 6 + 1] = v[i + 1];
                        centers[q * 6 + 2] = v[i + 2];
                        centers[q * 6 + 3] = v[i + 10];
                        centers[q * 6 + 4] = v[i + 11];
                        centers[q * 6 + 5] = v[i + 12];
                        centerBones[q] = ids.get(new BoneKey(part.parents(), part.emissive()));
                    }
                }
            }
            try {
              for (int instance = 0; instance < copies; instance++) {
                for (GeometryBatch part : parts) {
                    int bone = instance * bones.size() + ids.get(new BoneKey(part.parents(), part.emissive()));
                    float[] v = part.vertices();
                    for (int i = 0; i < v.length; i += 23) {
                        for (int k = i; k < i + 20; k += 5) {
                            data.putFloat(v[k]).putFloat(v[k+1]).putFloat(v[k+2]).putInt(-1);
                            data.putFloat(v[k+3]).putFloat(v[k+4]);
                            data.putShort((short)bone).putShort((short)bones.size());
                            data.putShort((short)Math.round(part.detailSize()*4096)).putShort((short)0);
                            for (int n = 20; n < 23; n++) data.put((byte)Math.round(v[i+n]*127));
                            data.put((byte)0);
                        }
                    }
                }
              }
                vertices = RenderSystem.getDevice().createBuffer(() -> "Phaze " + texture, GpuBuffer.USAGE_VERTEX, data.flip());
            } finally { MemoryUtil.memFree(data); }
        }

        int[] selection(List<GeometryBatch> parts, List<GeometryBatch> visible) {
            if (parts == visible) return null;
            int[] cached = selectionCache.get(visible);
            if (cached != null) return cached;
            int size = 0;
            for (GeometryBatch part : visible) size += part.vertices().length / 23;
            int[] selected = new int[size];
            int i = 0;
            for (GeometryBatch part : visible) {
                int first = quadStarts.get(part);
                for (int q = 0, n = part.vertices().length / 23; q < n; q++) selected[i++] = first + q;
            }
            selectionCache.put(visible, selected);
            return selected;
        }

        void prepareIndices() {
            int bytes = Math.multiplyExact(count * indices, Integer.BYTES);
            if (indexData == null || indexData.capacity() < bytes) {
                if (indexData != null) MemoryUtil.memFree(indexData);
                if (sortedIndices != null) sortedIndices.close();
                indexData = MemoryUtil.memAlloc(Integer.highestOneBit(Math.max(256, bytes - 1)) << 1);
                sortedIndices = RenderSystem.getDevice().createBuffer(() -> "Phaze sorted trail indices",
                        GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST, indexData.capacity());
            }
            indexData.clear();
        }

        int sortIndices(int first, int instances) {
            int quads = centers.length / 6, maximum = quads * instances;
            if (order.length < maximum) {
                order = new int[maximum]; depthKeys = new int[maximum];
                sortWork = new int[maximum]; quadIds = new int[maximum];
            }
            boolean perspective = RenderSystem.getProjectionType() == com.mojang.blaze3d.systems.ProjectionType.PERSPECTIVE;
            ByteBuffer palette = pages.get(first / capacity).data;
            int slot = first % capacity;
            int size = 0;
            for (int instance = 0; instance < instances; instance++) {
              int[] selected = selections.get(first + instance);
              int selectedSize = selected == null ? quads : selected.length;
              for (int j = 0; j < selectedSize; j++) {
                int i = size++, q = selected == null ? j : selected[j];
                int p = ((slot + instance) * bones.size() + centerBones[q]) * 96;
                float x = centers[q * 6], y = centers[q * 6 + 1], z = centers[q * 6 + 2];
                float x2 = centers[q * 6 + 3], y2 = centers[q * 6 + 4], z2 = centers[q * 6 + 5];
                float px = (palette.getFloat(p) * x + palette.getFloat(p + 4) * y + palette.getFloat(p + 8) * z + palette.getFloat(p + 12)
                        + (palette.getFloat(p) * x2 + palette.getFloat(p + 4) * y2 + palette.getFloat(p + 8) * z2 + palette.getFloat(p + 12))) * .5f;
                float py = (palette.getFloat(p + 16) * x + palette.getFloat(p + 20) * y + palette.getFloat(p + 24) * z + palette.getFloat(p + 28)
                        + (palette.getFloat(p + 16) * x2 + palette.getFloat(p + 20) * y2 + palette.getFloat(p + 24) * z2 + palette.getFloat(p + 28))) * .5f;
                float pz = (palette.getFloat(p + 32) * x + palette.getFloat(p + 36) * y + palette.getFloat(p + 40) * z + palette.getFloat(p + 44)
                        + (palette.getFloat(p + 32) * x2 + palette.getFloat(p + 36) * y2 + palette.getFloat(p + 40) * z2 + palette.getFloat(p + 44))) * .5f;
                depthKeys[i] = CosmeticsDepthSort.key(perspective ? px * px + py * py + pz * pz : -pz);
                order[i] = i;
                quadIds[i] = (slot + instance) * quads + q;
              }
            }
            CosmeticsDepthSort.sort(depthKeys, order, sortWork, radixCounts, size);
            for (int i = 0; i < size; i++) {
                int vertex = quadIds[order[i]] * 4;
                indexData.putInt(vertex).putInt(vertex + 1).putInt(vertex + 2);
                indexData.putInt(vertex + 2).putInt(vertex + 3).putInt(vertex);
            }
            return size * 6;
        }

        void bone(Matrix4f p, Matrix3f n, float threshold, float brightness, float opacity) {
            target.putFloat(p.m00()).putFloat(p.m10()).putFloat(p.m20()).putFloat(p.m30());
            target.putFloat(p.m01()).putFloat(p.m11()).putFloat(p.m21()).putFloat(p.m31());
            target.putFloat(p.m02()).putFloat(p.m12()).putFloat(p.m22()).putFloat(p.m32());
            float side = p.determinant3x3() < 0 ? -1f : 1f;
            target.putFloat(side * n.m00).putFloat(side * n.m10).putFloat(side * n.m20).putFloat(trail ? -brightness : brightness);
            target.putFloat(side * n.m01).putFloat(side * n.m11).putFloat(side * n.m21).putFloat(trail ? opacity : Float.intBitsToFloat(light));
            target.putFloat(side * n.m02).putFloat(side * n.m12).putFloat(side * n.m22).putFloat(threshold);
        }

        void close() {
            if (vertices != null) vertices.close();
            if (indexData != null) MemoryUtil.memFree(indexData);
            if (sortedIndices != null) sortedIndices.close();
            for (Page page : pages) {
                MemoryUtil.memFree(page.data);
                page.buffer.close();
            }
        }
    }

    static void draw(boolean trail) {
        if (active.isEmpty()) return;
        try {
            var client = MinecraftClient.getInstance();
            var target = client.getFramebuffer();
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            int largest = 0;
            for (Mesh mesh : active) {
                largest = Math.max(largest, mesh.indices);
                for (Page page : mesh.pages) {
                    if (page.data.position() == 0) break;
                    encoder.writeToBuffer(page.buffer.slice(), page.data.flip());
                }
            }
            var indices = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS);
            var ib = indices.getIndexBuffer(largest);
            var transform = RenderSystem.getDynamicUniforms().write(RenderSystem.getModelViewMatrix(),
                    new Vector4f(1), new Vector3f(), new Matrix4f());
            int preparedDraws = 0;
            if (trail) {
                for (Mesh mesh : active) mesh.prepareIndices();
                for (int r = 0; r < trailRunCount; r++) {
                    TrailRun run = trailRuns.get(r);
                    Mesh mesh = run.mesh;
                    for (int i = run.first, end = i + run.count; i < end;) {
                        int slot = i % mesh.capacity;
                        int n = Math.min(mesh.capacity - slot, end - i);
                        if (preparedDraws == trailDraws.size()) trailDraws.add(new TrailDraw());
                        TrailDraw draw = trailDraws.get(preparedDraws++);
                        draw.mesh = mesh;
                        draw.page = i / mesh.capacity;
                        draw.firstIndex = mesh.indexData.position() / Integer.BYTES;
                        draw.indexCount = mesh.sortIndices(i, n);
                        draw.instances = n;
                        i += n;
                    }
                }
                for (Mesh mesh : active) encoder.writeToBuffer(mesh.sortedIndices.slice(), mesh.indexData.flip());
            }
            var sampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST);
            try (var pass = encoder.createRenderPass(() -> "Phaze accessories", target.getColorAttachmentView(),
                    OptionalInt.empty(), target.getDepthAttachmentView(), OptionalDouble.empty())) {
                pass.setPipeline(trail ? TRAILS : PIPELINE);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms",transform);
                pass.bindTexture("Sampler2",client.gameRenderer.getLightmapTextureManager().getGlTextureView(),sampler);
                pass.setIndexBuffer(ib,indices.getIndexType());
                if (trail) {
                    Mesh bound = null;
                    for (int r = 0; r < preparedDraws; r++) {
                        TrailDraw draw = trailDraws.get(r);
                        Mesh mesh = draw.mesh;
                        if (bound != mesh) {
                            pass.bindTexture("Sampler0",client.getTextureManager().getTexture(mesh.texture).getGlTextureView(),sampler);
                            pass.setVertexBuffer(0,mesh.vertices);
                            pass.setIndexBuffer(mesh.sortedIndices, VertexFormat.IndexType.INT);
                            bound = mesh;
                        }
                        pass.setUniform("Bones",mesh.pages.get(draw.page).buffer);
                        pass.drawIndexed(0,draw.firstIndex,draw.indexCount,1);
                        instances += draw.instances;
                        draws++;
                    }
                } else {
                    for (Mesh mesh : active) {
                        pass.bindTexture("Sampler0",client.getTextureManager().getTexture(mesh.texture).getGlTextureView(),sampler);
                        pass.setVertexBuffer(0,mesh.vertices);
                        for (int i = 0; i < mesh.count; i += mesh.capacity) {
                            int n = Math.min(mesh.capacity,mesh.count-i);
                            pass.setUniform("Bones",mesh.pages.get(i/mesh.capacity).buffer);
                            pass.drawIndexed(0,0,mesh.indices,n);
                            instances += n;
                            draws++;
                        }
                    }
                }
            }
        } finally { resetFrame(); }
    }

    static void resetFrame() {
        for (Mesh mesh : active) {
            mesh.count = 0;
            for (Page page : mesh.pages) page.data.clear();
        }
        active.clear();
        trailRunCount = 0;
    }

    /** Model replacement runs between frames. Parts shared by static and animated poses are released once. */
    static void release(List<GeometryBatch> parts) {
        Mesh mesh = meshes.remove(parts);
        if (mesh == null) return;
        assert !active.contains(mesh) : "Cannot retire a mesh during a draw";
        if (mesh.trail) {
            for (TrailRun run : trailRuns) if (run.mesh == mesh) run.mesh = null;
            for (TrailDraw draw : trailDraws) if (draw.mesh == mesh) draw.mesh = null;
        }
        mesh.close();
    }

    static void clear() {
        resetFrame();
        meshes.values().forEach(Mesh::close);
        meshes.clear();
        trailRuns.clear();
        trailDraws.clear();
        ready = null;
    }
}
