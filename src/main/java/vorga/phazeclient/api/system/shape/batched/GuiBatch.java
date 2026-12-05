package vorga.phazeclient.api.system.shape.batched;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.GpuSampler;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.render.fog.FogRenderer;
import org.joml.Matrix4f;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.hud.HudPassState;
import vorga.phazeclient.mixins.GameRendererGuiAccessor;

/** Orders the coalesced Phaze stream against Minecraft's deferred GUI render state. */
public final class GuiBatch {
    public static final int UV_SWAP = 1 << 7;
    private static final Run RUN = new Run();
    private static DrawContext context;
    private static boolean flushing, pending;
    private static int rendererDepth;
    private static int flushHold;

    private GuiBatch() {}

    public static void use(DrawContext value) {
        if (context == value) return;
        flush();
        context = value;
    }

    public static void queued(DrawContext value) {
        if (flushing) return;
        if (context != value) use(value);
        queuedState(value.state);
    }

    public static boolean isFlushing() { return flushing; }
    public static boolean isRenderingVanillaGui() { return rendererDepth > 0; }
    public static void enterVanillaGuiRender() { rendererDepth++; }
    public static void exitVanillaGuiRender() { if (rendererDepth > 0) rendererDepth--; }
    public static boolean hasPending() { return NativeGuiStream.hasPending(); }
    public static DrawContext currentContext() { return context; }

    public static void holdFlush() { flushHold++; flushing = true; }
    public static void dropFlush() { if (flushHold > 0) flushHold--; flushing = flushHold > 0; }

    public static void queuedState(GuiRenderState state) {
        if (flushing) return;
        var client = MinecraftClient.getInstance();
        if (client != null && client.gameRenderer != null
                && state == ((GameRendererGuiAccessor) client.gameRenderer).phaze$getGuiState()) {
            BatchedRectangle.flushIfBatching();
            pending = true;
        }
    }

    public static void clearedState(GuiRenderState state) {
        var client = MinecraftClient.getInstance();
        if (client != null && client.gameRenderer != null
                && state == ((GameRendererGuiAccessor) client.gameRenderer).phaze$getGuiState()) pending = false;
    }

    public static Run msdf(GpuTextureView atlas, float range, float thickness, float smoothness,
                           float fadeLeft, float fadeRight, float fadeWidth,
                           float fadeLeftStrength, float fadeRightStrength) {
        return msdf(atlas, range, thickness, smoothness,
                fadeEffects(fadeLeft, fadeRight, fadeWidth, fadeLeftStrength, fadeRightStrength), 0);
    }

    /** All shader parameters are copied into each quad; atlas/clip/effect changes do not drain the stream. */
    public static Run msdf(GpuTextureView atlas, float range, float thickness, float smoothness,
                           MsdfRenderer.TextEffects effects, float textX) {
        RenderSystem.assertOnRenderThread();
        if (atlas == null) throw new IllegalArgumentException("MSDF atlas is required");
        if (effects == null) effects = MsdfRenderer.TextEffects.NONE;
        if (!Float.isFinite(range) || !Float.isFinite(thickness) || !Float.isFinite(smoothness)
                || !Float.isFinite(textX) || !Float.isFinite(effects.outlineThickness())
                || !Float.isFinite(effects.fadeStart()) || !Float.isFinite(effects.fadeEnd())
                || !Float.isFinite(effects.maxWidth()) || !Float.isFinite(effects.left())
                || !Float.isFinite(effects.right()) || !Float.isFinite(effects.fadeWidth())
                || !Float.isFinite(effects.leftStrength()) || !Float.isFinite(effects.rightStrength()))
            throw new IllegalArgumentException("MSDF parameters must be finite");
        return RUN.assign(NativeGuiStream.MSDF, atlas, RenderSystem.getSamplerCache().get(FilterMode.LINEAR),
                range, thickness, smoothness, effects, textX);
    }

    /** Texture view and native sampler are retained until the stream is submitted. */
    public static Run texture(GpuTextureView view, GpuSampler sampler) {
        RenderSystem.assertOnRenderThread();
        if (view == null || sampler == null) throw new IllegalArgumentException("Texture and sampler are required");
        return RUN.assign(NativeGuiStream.TEXTURE, view, sampler, 0, 0, 0, MsdfRenderer.TextEffects.NONE, 0);
    }

    public static void discard() {
        vorga.phazeclient.api.system.font.msdf.MsdfBatch.discard();
        if (pending) ((GameRendererGuiAccessor) MinecraftClient.getInstance().gameRenderer).phaze$getGuiState().clear();
        pending = false;
    }

    /** The stream is indivisible: aborting a capture drops every kind of queued primitive. */
    public static void discardMsdf() { NativeGuiStream.discard(); RUN.atlas = null; }

    public static void flush() {
        if (flushing) return;
        vorga.phazeclient.api.system.font.msdf.MsdfBatch.flush();
        flushVanilla();
    }

    public static void flushMsdf() { if (!flushing) NativeGuiStream.flush(); }

    public static void flushVanilla() {
        // Rendering the same shared GuiRenderState recursively can mutate command lists while
        // their renderers are iterating them (and crashes with Exordium's render wrapper).
        // Leave pending set; the next safe GUI boundary can consume any newly queued state.
        if (flushing || rendererDepth > 0 || !pending) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.gameRenderer == null) return;
        RenderSystem.assertOnRenderThread();
        pending = false;
        holdFlush();
        try (HudPassState ignored = HudPassState.capture()) {
            // Vanilla GUI records its own scissor. A Phaze clip must not crop special-element textures.
            RenderSystem.disableScissorForRenderTypeDraws();
            GameRendererGuiAccessor access = (GameRendererGuiAccessor) client.gameRenderer;
            access.phaze$getGuiRenderer().render(access.phaze$getFogRenderer().getFogBuffer(FogRenderer.FogType.NONE));
        } finally { dropFlush(); }
    }

    public static void close() {
        discard(); NativeGuiStream.close();
        context = null; pending = flushing = false; flushHold = rendererDepth = 0;
    }

    private static MsdfRenderer.TextEffects cachedFade = MsdfRenderer.TextEffects.NONE;
    private static MsdfRenderer.TextEffects fadeEffects(float left, float right, float width,
                                                        float leftStrength, float rightStrength) {
        if (left == 0 && right == 0 && width <= 0 && leftStrength == 0 && rightStrength == 0)
            return MsdfRenderer.TextEffects.NONE;
        MsdfRenderer.TextEffects cached = cachedFade;
        if (cached.left() == left && cached.right() == right && cached.fadeWidth() == width
                && cached.leftStrength() == leftStrength && cached.rightStrength() == rightStrength) return cached;
        return cachedFade = new MsdfRenderer.TextEffects(false, 0, 0, false, 0, 1, 0,
                left, right, width, leftStrength, rightStrength);
    }

    /** Shared submission cursor, valid until the next call to msdf/texture. Slot allocation happens per quad. */
    public static final class Run {
        private GpuTextureView atlas;
        private GpuSampler sampler;
        private int kind;
        private float range, thickness, smoothness, textX;
        private MsdfRenderer.TextEffects effects;

        private Run() {}

        private Run assign(int type, GpuTextureView view, GpuSampler textureSampler, float msdfRange,
                           float msdfThickness, float msdfSmoothness, MsdfRenderer.TextEffects textEffects, float originX) {
            kind = type; atlas = view; sampler = textureSampler; range = msdfRange;
            thickness = msdfThickness; smoothness = msdfSmoothness; effects = textEffects; textX = originX;
            return this;
        }

        public void quad(Matrix4f matrix, float x, float y, float w, float h, float z,
                         float u0, float v0, float u1, float v1, int color, int flags) {
            if (atlas == null || flushing || matrix == null) return;
            NativeGuiStream.quad(matrix, x, y, w, h, z, u0, v0, u1, v1, color, (flags & UV_SWAP) != 0,
                    kind, atlas, sampler, range, thickness, smoothness, effects, textX);
            if (!BatchedRectangle.isBatching()) NativeGuiStream.flush();
        }
    }
}
