package vorga.phazeclient.api.system.shape.batched;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.GpuSampler;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import vorga.phazeclient.api.system.draw.GpuDraw;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudPassState;

import java.util.Arrays;

/**
 * One ordered native QUADS upload for rectangles, MSDF and images. Minecraft's vertex format
 * exposes no instance divisor: repeating flat primitive data at four vertices preserves the
 * source stream's ordering/coalescing without a private GL VAO, thread, or upload path.
 * Clip, text effects and texture slot are primitive data, never batch keys.
 */
final class NativeGuiStream {
    static final int RECT = 0, MSDF = 1, TEXTURE = 2;
    private static final int MAX_QUADS = 8192;
    private static final VertexFormatElement SHAPE_A = element();
    private static final VertexFormatElement SHAPE_B = element();
    private static final VertexFormatElement SHAPE_C = element();
    private static final VertexFormatElement OUTLINE = element();
    private static final VertexFormatElement CLIP = element();
    private static final VertexFormatElement EFFECTS = element();
    static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("UV0", VertexFormatElement.UV0)
            .add("Color", VertexFormatElement.COLOR).add("ShapeA", SHAPE_A).add("ShapeB", SHAPE_B)
            .add("ShapeC", SHAPE_C).add("OutlineColor", OUTLINE).add("Clip", CLIP).add("Effects", EFFECTS).build();
    static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/gui_batched"))
            .withVertexShader(Identifier.of("phaze", "core/gui_batched"))
            .withFragmentShader(Identifier.of("phaze", "core/gui_batched"))
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
            .withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0").withSampler("Sampler1").withSampler("Sampler2").withSampler("Sampler3")
            .withSampler("Sampler4").withSampler("Sampler5").withSampler("Sampler6").withSampler("Sampler7")
            .withVertexFormat(FORMAT, VertexFormat.DrawMode.QUADS).withBlend(BlendFunction.TRANSLUCENT)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false).withCull(false).build();

    private static BufferAllocator allocator;
    private static BufferBuilder builder;
    private static int count, textureCount;
    private static final GpuTextureView[] textures = new GpuTextureView[8];
    private static final GpuSampler[] samplers = new GpuSampler[8];
    private static GpuTextureView colorTarget, depthTarget;
    private static net.minecraft.client.gl.Framebuffer captureFramebuffer;
    private static int captureTarget;
    private static float clipLeft, clipBottom, clipRight, clipTop;
    private static boolean drawing, validated;
    private static final Matrix4f POSE = new Matrix4f();

    private NativeGuiStream() {}

    private static VertexFormatElement element() {
        for (int id = 7; id < 32; id++) {
            if (VertexFormatElement.byId(id) == null) return VertexFormatElement.register(id, 0,
                    VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, 4);
        }
        throw new IllegalStateException("No vertex attribute slot for native GUI stream");
    }

    static boolean hasPending() { return count != 0; }

    private static void prepare() {
        RenderSystem.assertOnRenderThread();
        if (drawing) throw new IllegalStateException("Reentrant native GUI submission");
        if (builder != null && (count >= MAX_QUADS || colorTarget != RenderSystem.outputColorTextureOverride
                || depthTarget != RenderSystem.outputDepthTextureOverride || captureTarget != HudBuffer.activeCaptureTarget
                || captureFramebuffer != HudBuffer.activeCaptureFramebuffer)) flush();
        GuiBatch.flushVanilla();
        if (builder == null) {
            if (allocator == null) allocator = new BufferAllocator(128 * 1024);
            builder = new BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, FORMAT);
            colorTarget = RenderSystem.outputColorTextureOverride;
            depthTarget = RenderSystem.outputDepthTextureOverride;
            captureTarget = HudBuffer.activeCaptureTarget;
            captureFramebuffer = HudBuffer.activeCaptureFramebuffer;
        }
        // This is RenderSystem's CPU-owned pass state, not a GL state query. Capture/vanilla
        // scopes may temporarily disable the hardware clip while preserving GuiClipState.
        var clip = RenderSystem.getScissorStateForRenderTypeDraws();
        clipLeft = clip.isEnabled() ? clip.getX() : -Float.MAX_VALUE;
        clipBottom = clip.isEnabled() ? clip.getY() : -Float.MAX_VALUE;
        clipRight = clip.isEnabled() ? (float) clip.getX() + clip.getWidth() : Float.MAX_VALUE;
        clipTop = clip.isEnabled() ? (float) clip.getY() + clip.getHeight() : Float.MAX_VALUE;
    }

    private static int slot(GpuTextureView view, GpuSampler sampler) {
        for (int slot = 0; slot < textureCount; slot++) {
            if (textures[slot] == view && samplers[slot] == sampler) return slot;
        }
        if (textureCount == textures.length) { flush(); prepare(); }
        int slot = textureCount++;
        textures[slot] = view;
        samplers[slot] = sampler;
        return slot;
    }

    static void rect(Matrix4f matrix, float x, float y, float width, float height,
                     int color00, int color10, int color01, int color11,
                     float baseX, float baseY, float sizeX, float sizeY,
                     float r0, float r1, float r2, float r3, float thickness, float softness, int outline) {
        prepare();
        vertex(matrix, x, y, 0, 0, 0, color00, RECT, 0, baseX, baseY, sizeX, sizeY,
                r0, r1, r2, r3, thickness, softness, outline, MsdfRenderer.TextEffects.NONE);
        vertex(matrix, x, y + height, 0, 0, 1, color01, RECT, 0, baseX, baseY, sizeX, sizeY,
                r0, r1, r2, r3, thickness, softness, outline, MsdfRenderer.TextEffects.NONE);
        vertex(matrix, x + width, y + height, 0, 1, 1, color11, RECT, 0, baseX, baseY, sizeX, sizeY,
                r0, r1, r2, r3, thickness, softness, outline, MsdfRenderer.TextEffects.NONE);
        vertex(matrix, x + width, y, 0, 1, 0, color10, RECT, 0, baseX, baseY, sizeX, sizeY,
                r0, r1, r2, r3, thickness, softness, outline, MsdfRenderer.TextEffects.NONE);
        count++;
    }

    static void quad(Matrix4f matrix, float x, float y, float width, float height, float z,
                     float u0, float v0, float u1, float v1, int color, boolean swap,
                     int kind, GpuTextureView view, GpuSampler sampler, float range, float thickness,
                     float smoothness, MsdfRenderer.TextEffects effects, float textX) {
        prepare();
        int slot = slot(view, sampler);
        float outlineWidth = effects.outline() ? effects.outlineThickness() : 0;
        vertex(matrix, x, y, z, u0, v0, color, kind, slot, effects.left(), effects.right(), effects.fadeWidth(), range,
                effects.leftStrength(), effects.rightStrength(), thickness, smoothness, outlineWidth, textX, effects.outlineColor(), effects);
        vertex(matrix, x, y + height, z, swap ? u1 : u0, swap ? v0 : v1, color, kind, slot,
                effects.left(), effects.right(), effects.fadeWidth(), range, effects.leftStrength(), effects.rightStrength(),
                thickness, smoothness, outlineWidth, textX, effects.outlineColor(), effects);
        vertex(matrix, x + width, y + height, z, u1, v1, color, kind, slot, effects.left(), effects.right(), effects.fadeWidth(), range,
                effects.leftStrength(), effects.rightStrength(), thickness, smoothness, outlineWidth, textX, effects.outlineColor(), effects);
        vertex(matrix, x + width, y, z, swap ? u0 : u1, swap ? v1 : v0, color, kind, slot,
                effects.left(), effects.right(), effects.fadeWidth(), range, effects.leftStrength(), effects.rightStrength(),
                thickness, smoothness, outlineWidth, textX, effects.outlineColor(), effects);
        count++;
    }

    private static void vertex(Matrix4f matrix, float x, float y, float z, float u, float v, int color,
                               int kind, int slot, float ax, float ay, float az, float aw,
                               float bx, float by, float bz, float bw, float p0, float p1, int outline,
                               MsdfRenderer.TextEffects effects) {
        builder.vertex(matrix, x, y, z).texture(u, v).color(color);
        floats(builder.beginElement(SHAPE_A), ax, ay, az, aw);
        floats(builder.beginElement(SHAPE_B), bx, by, bz, bw);
        floats(builder.beginElement(SHAPE_C), kind, slot, p0, p1);
        floats(builder.beginElement(OUTLINE), ((outline >> 16) & 255) / 255F, ((outline >> 8) & 255) / 255F,
                (outline & 255) / 255F, (outline >>> 24) / 255F);
        floats(builder.beginElement(CLIP), clipLeft, clipBottom, clipRight, clipTop);
        floats(builder.beginElement(EFFECTS), effects.fadeStart(), effects.fadeEnd(), effects.maxWidth(),
                (effects.outline() ? 1 : 0) | (effects.fadeout() ? 2 : 0));
    }

    private static void floats(long pointer, float x, float y, float z, float w) {
        MemoryUtil.memPutFloat(pointer, x); MemoryUtil.memPutFloat(pointer + 4, y);
        MemoryUtil.memPutFloat(pointer + 8, z); MemoryUtil.memPutFloat(pointer + 12, w);
    }

    static void flush() {
        if (builder == null || drawing) return;
        RenderSystem.assertOnRenderThread();
        BufferBuilder pending = builder;
        int instances = count;
        builder = null;
        count = 0;
        drawing = true;
        try (BuiltBuffer built = pending.endNullable()) {
            if (built == null || instances == 0) return;
            if (!validated) {
                if (!RenderSystem.getDevice().precompilePipeline(PIPELINE).isValid())
                    throw new IllegalStateException("Native GUI pipeline failed: " + PIPELINE.getLocation());
                validated = true;
            }
            // All declared samplers must be bound even when the stream contains only rectangles.
            GpuTextureView fallback = textureCount == 0 ? MinecraftClient.getInstance().getTextureManager()
                    .getTexture(Identifier.ofVanilla("missingno")).getGlTextureView() : textures[0];
            GpuSampler fallbackSampler = textureCount == 0 ? RenderSystem.getSamplerCache()
                    .get(com.mojang.blaze3d.textures.FilterMode.LINEAR) : samplers[0];
            for (int slot = textureCount; slot < 8; slot++) { textures[slot] = fallback; samplers[slot] = fallbackSampler; }
            GuiBatch.holdFlush();
            try (HudPassState ignored = HudPassState.capture()) {
                RenderSystem.outputColorTextureOverride = colorTarget;
                RenderSystem.outputDepthTextureOverride = depthTarget;
                // Clipping is primitive-local; the caller's most recent hardware scissor is irrelevant.
                RenderSystem.disableScissorForRenderTypeDraws();
                GuiProjection.begin();
                try { GpuDraw.drawTextureSlots(PIPELINE, built, textures, samplers, GuiProjection.guiModelView(POSE)); }
                finally { GuiProjection.end(); }
                GuiDrawStats.rectDraws++;
                GuiDrawStats.batchInstances += instances;
            } finally { GuiBatch.dropFlush(); }
        } finally {
            drawing = false;
            textureCount = 0;
            Arrays.fill(textures, null); Arrays.fill(samplers, null);
            colorTarget = depthTarget = null;
            captureFramebuffer = null;
            drain();
        }
    }

    static void discard() {
        if (drawing) return;
        builder = null; count = textureCount = 0;
        Arrays.fill(textures, null); Arrays.fill(samplers, null);
        colorTarget = depthTarget = null; captureFramebuffer = null;
        drain();
    }

    private static void drain() {
        if (allocator == null) return;
        try (var unused = allocator.getAllocated()) {} finally { allocator.clear(); }
    }

    static void close() {
        discard(); validated = false;
        if (allocator != null) { allocator.close(); allocator = null; }
    }
}
