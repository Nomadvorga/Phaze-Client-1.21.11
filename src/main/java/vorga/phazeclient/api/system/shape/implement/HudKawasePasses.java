package vorga.phazeclient.api.system.shape.implement;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import org.lwjgl.system.MemoryStack;
import vorga.phazeclient.api.system.hud.HudBlurPassPlan;
import vorga.phazeclient.api.system.hud.HudBlurPlanner;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.OptionalInt;

/** Render-thread companion to the CPU planner. A plan owns all geometry and uniforms for its passes. */
final class HudKawasePasses {
    private static final RenderPipeline HUD_KAWASE_PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/hud_blur_regions"))
            .withVertexShader(Identifier.of("phaze", "core/blur_regions"))
            .withFragmentShader(Identifier.of("phaze", "core/blur_dual_kawase"))
            .withSampler("Sampler0")
            .withUniform("DualKawaseConfig", UniformType.UNIFORM_BUFFER)
            .withoutBlend().withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false).withColorWrite(true, true).withCull(false)
            .withVertexFormat(VertexFormats.POSITION, VertexFormat.DrawMode.QUADS)
            .build();

    private final BlurFramebuffers targets;
    private final HudBlurPassPlan.Cache hudPassPlans = new HudBlurPassPlan.Cache();
    private final CachedHudBlurPlan[] hudGpuPlans = new CachedHudBlurPlan[HudBlurPassPlan.CACHE_CAPACITY];

    HudKawasePasses(BlurFramebuffers targets) {
        this.targets = targets;
    }

    void detachBuffers(List<GpuBuffer> buffers) {
        for (CachedHudBlurPlan plan : hudGpuPlans) if (plan != null) plan.collectBuffers(buffers);
        java.util.Arrays.fill(hudGpuPlans, null);
        hudPassPlans.clear();
    }

    void run(Framebuffer output, float radius, List<HudBlurPlanner.Rect> regions) {
        GuiBatch.flush();
        int index = hudPassPlans.select(targets.input.textureWidth, targets.input.textureHeight, radius, regions);
        HudBlurPassPlan plan = hudPassPlans.get(index);
        CachedHudBlurPlan cached = hudGpuPlans[index];
        if (cached == null || cached.plan != plan) {
            hudGpuPlans[index] = null;
            if (cached != null) cached.close();
            cached = new CachedHudBlurPlan(plan);
            hudGpuPlans[index] = cached;
        }
        int passes = plan.passes.size() - 2;
        runHudKawasePass(targets.hudHalfInput, targets.quarterA, cached.passes[0]);
        Framebuffer src = targets.quarterA, dst = targets.quarterB;
        for (int i = 0; i < passes; i++) {
            runHudKawasePass(src, dst, cached.passes[i + 1]);
            Framebuffer swap = src; src = dst; dst = swap;
        }
        runHudKawasePass(src, output, cached.passes[passes + 1]);
    }

    private void runHudKawasePass(Framebuffer source, Framebuffer target, CachedHudBlurPass prepared) {
        var indices = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS);
        GpuBuffer indexBuffer = indices.getIndexBuffer(prepared.plan.indexCount());
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "phaze/hud sparse blur", target.getColorAttachmentView(), OptionalInt.empty())) {
            pass.setPipeline(HUD_KAWASE_PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DualKawaseConfig", prepared.uniform.slice());
            pass.bindTexture("Sampler0", source.getColorAttachmentView(),
                    RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
            pass.setVertexBuffer(0, prepared.vertices);
            pass.setIndexBuffer(indexBuffer, indices.getIndexType());
            pass.drawIndexed(0, 0, prepared.plan.indexCount(), 1);
        }
    }

    void clear() {
        hudPassPlans.clear();
        Throwable failure = null;
        for (int i = 0; i < hudGpuPlans.length; i++) {
            CachedHudBlurPlan plan = hudGpuPlans[i];
            hudGpuPlans[i] = null;
            if (plan == null) continue;
            try { plan.close(); }
            catch (RuntimeException | Error problem) {
                if (failure == null) failure = problem;
                else if (failure != problem) failure.addSuppressed(problem);
            }
        }
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException exception) throw exception;
    }

    private static final class CachedHudBlurPlan implements AutoCloseable {
        final HudBlurPassPlan plan;
        final CachedHudBlurPass[] passes;
        CachedHudBlurPlan(HudBlurPassPlan plan) {
            this.plan = plan;
            passes = new CachedHudBlurPass[plan.passes.size()];
            try {
                for (int i = 0; i < passes.length; i++) passes[i] = new CachedHudBlurPass(plan.passes.get(i));
            } catch (RuntimeException | Error failure) {
                try { close(); } catch (RuntimeException | Error cleanup) { if (failure != cleanup) failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
        void collectBuffers(List<GpuBuffer> buffers) {
            for (CachedHudBlurPass pass : passes) if (pass != null) {
                buffers.add(pass.vertices); buffers.add(pass.uniform);
            }
        }
        @Override public void close() {
            Throwable failure = null;
            for (CachedHudBlurPass pass : passes) {
                if (pass == null) continue;
                for (GpuBuffer buffer : new GpuBuffer[] { pass.vertices, pass.uniform }) {
                    try { buffer.close(); }
                    catch (RuntimeException | Error problem) {
                        if (failure == null) failure = problem;
                        else if (failure != problem) failure.addSuppressed(problem);
                    }
                }
            }
            if (failure instanceof Error error) throw error;
            if (failure instanceof RuntimeException exception) throw exception;
        }
    }

    private static final class CachedHudBlurPass {
        final HudBlurPassPlan.Pass plan;
        final GpuBuffer vertices, uniform;
        CachedHudBlurPass(HudBlurPassPlan.Pass plan) {
            this.plan = plan;
            GpuBuffer createdVertices = null;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer data = stack.malloc(plan.vertexBytes());
                for (float value : plan.vertices()) data.putFloat(value);
                data.flip();
                createdVertices = RenderSystem.getDevice().createBuffer(() -> "phaze/hud blur geometry", GpuBuffer.USAGE_VERTEX, data);
                ByteBuffer config = Std140Builder.onStack(stack, Blur.DUAL_KAWASE_UBO_SIZE)
                        .putVec2(1.0F / plan.sourceWidth(), 1.0F / plan.sourceHeight())
                        .putFloat(plan.offset()).putInt(plan.downsample() ? 1 : 0).get();
                uniform = RenderSystem.getDevice().createBuffer(() -> "phaze/hud blur config", GpuBuffer.USAGE_UNIFORM, config);
                vertices = createdVertices;
            } catch (RuntimeException | Error failure) {
                if (createdVertices != null) {
                    try { createdVertices.close(); } catch (RuntimeException | Error cleanup) { if (failure != cleanup) failure.addSuppressed(cleanup); }
                }
                throw failure;
            }
        }
    }
}
