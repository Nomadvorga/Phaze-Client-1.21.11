package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import org.lwjgl.system.MemoryStack;

import java.util.List;
import java.util.OptionalInt;

final class HudBlitMesh implements AutoCloseable {
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/hud_blit_regions"))
            .withVertexShader(Identifier.of("phaze", "core/blur_regions"))
            .withFragmentShader(Identifier.of("minecraft", "core/blit_screen"))
            .withSampler("InSampler")
            .withVertexFormat(VertexFormats.POSITION, VertexFormat.DrawMode.QUADS)
            .withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false).withCull(false).build();
    private List<HudBlurPlanner.Rect> regions;
    private GpuBuffer vertices;
    private int width, height;

    void update(int width, int height, List<HudBlurPlanner.Rect> regions) {
        if (this.width == width && this.height == height && regions.equals(this.regions)) return;
        close();
        this.width = width;
        this.height = height;
        this.regions = List.copyOf(regions);
    }

    // Queued replay emits into Minecraft's own buffer. Only an immediate draw needs a GPU mesh.
    private void upload() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var data = stack.malloc(regions.size() * 4 * 3 * Float.BYTES);
            for (var region : regions) {
                float left = region.x() * 2.0F / width - 1, right = (region.x() + region.width()) * 2.0F / width - 1;
                float top = 1 - region.y() * 2.0F / height, bottom = 1 - (region.y() + region.height()) * 2.0F / height;
                data.putFloat(left).putFloat(top).putFloat(0).putFloat(left).putFloat(bottom).putFloat(0);
                data.putFloat(right).putFloat(bottom).putFloat(0).putFloat(right).putFloat(top).putFloat(0);
            }
            data.flip();
            vertices = RenderSystem.getDevice().createBuffer(() -> "phaze/hud occupied regions", GpuBuffer.USAGE_VERTEX, data);
        }
    }

    List<HudBlurPlanner.Rect> regions() { return regions; }

    void draw(Framebuffer source, FilterMode filter) {
        if (regions == null || regions.isEmpty()) return;
        if (vertices == null) upload();
        vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
        var target = net.minecraft.client.MinecraftClient.getInstance().getFramebuffer();
        int count = regions.size() * 6;
        var indices = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS);
        var indexBuffer = indices.getIndexBuffer(count);
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "phaze/hud occupied blit", RenderSystem.outputColorTextureOverride != null
                        ? RenderSystem.outputColorTextureOverride : target.getColorAttachmentView(), OptionalInt.empty())) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.bindTexture("InSampler", source.getColorAttachmentView(), RenderSystem.getSamplerCache().get(filter));
            pass.setVertexBuffer(0, vertices);
            pass.setIndexBuffer(indexBuffer, indices.getIndexType());
            pass.drawIndexed(0, 0, count, 1);
        }
    }

    @Override public void close() {
        if (vertices != null) vertices.close();
        vertices = null;
        regions = null;
    }
}
