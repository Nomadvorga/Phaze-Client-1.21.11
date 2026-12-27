package vorga.phazeclient.api.system.shape.implement;

import vorga.phazeclient.implement.features.modules.overlay.HudOptimizer;
import vorga.phazeclient.base.util.render.GuiMatrix;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import vorga.phazeclient.api.system.shape.implement.BlurFramebuffers.MenuBlurSlot;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import vorga.phazeclient.api.system.draw.DrawEngineImpl;
import vorga.phazeclient.api.system.shape.Shape;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.color.ColorUtil;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudBlurPlanner;
import vorga.phazeclient.api.system.hud.HudBlurResolveKey;
import vorga.phazeclient.api.system.hud.MenuBlurCache;
import vorga.phazeclient.implement.features.modules.client.Theme;

import net.minecraft.client.gl.UniformType;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

public class Blur implements Shape {
    public static final Blur INSTANCE = new Blur();

    public static boolean hudImmediateDrawsSuppressed = false;
    private static final float HUD_GAUSSIAN_STRENGTH_MULTIPLIER = 2.5F;
    private static final int MAX_PREPARED_HUD_KAWASE_REGIONS = 32;
    private static final float HUD_FINE_KAWASE_THRESHOLD = 8.0F;

    private static final long NAMETAG_BLUR_REFRESH_INTERVAL_NS = 16_666_667L;
    static final int HUD_BLUR_CACHE_SLOTS = 4;
    private static final int INITIAL_HUD_BLUR_STATES = 64;

    private static final RenderPipeline COPY_PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/blur_copy"))
            .withVertexShader(Identifier.of("minecraft", "core/screenquad"))
            .withFragmentShader(Identifier.of("minecraft", "core/blit_screen"))
            .withSampler("InSampler")

            .withoutBlend()
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withColorWrite(true, true)

            .withCull(false)
            .withVertexFormat(VertexFormats.EMPTY, VertexFormat.DrawMode.TRIANGLES)
            .build();

    private static final RenderPipeline DUAL_KAWASE_PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/blur_dual_kawase"))
            .withVertexShader(Identifier.of("phaze", "core/blur_dual_kawase"))
            .withFragmentShader(Identifier.of("phaze", "core/blur_dual_kawase"))
            .withSampler("Sampler0")
            .withUniform("DualKawaseConfig", UniformType.UNIFORM_BUFFER)
            .withoutBlend()
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withColorWrite(true, true)
            .withCull(false)
            .withVertexFormat(VertexFormats.EMPTY, VertexFormat.DrawMode.TRIANGLES)
            .build();

    private static final RenderPipeline COMPOSITE_PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/blur_composite"))
            .withVertexShader(Identifier.of("phaze", "core/blur"))
            .withFragmentShader(Identifier.of("phaze", "core/blur"))
            .withSampler("Sampler0")
            .withSampler("Sampler1")
            .withUniform("BlurCompositeConfig", UniformType.UNIFORM_BUFFER)
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
            .withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withBlend(BlendFunction.TRANSLUCENT)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withCull(false)
            .withVertexFormat(VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS)
            .build();

    private static final RenderPipeline WORLD_COMPOSITE_PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/world_blur_composite"))
            .withVertexShader(Identifier.of("phaze", "core/blur"))
            .withFragmentShader(Identifier.of("phaze", "core/blur"))
            .withSampler("Sampler0")
            .withSampler("Sampler1")
            .withUniform("BlurCompositeConfig", UniformType.UNIFORM_BUFFER)
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
            .withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withBlend(BlendFunction.TRANSLUCENT)
            .withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
            .withDepthWrite(false)
            .withCull(false)
            .withVertexFormat(VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS)
            .build();

    static final int DUAL_KAWASE_UBO_SIZE = 16;
    private static final int COMPOSITE_UBO_SIZE = 80;

    private GpuBuffer compositeUbo;

    private GpuBuffer dualKawaseUbo;

    private final DrawEngineImpl drawEngine = new DrawEngineImpl();
    private final BlurFramebuffers targets = new BlurFramebuffers();
    private final MenuBlurCache<BlurRegion> menuBlurCache = new MenuBlurCache<>();

    private boolean cachedFramePrepared = false;
    private boolean hudBatchMode = false;
    private boolean forceHudRefresh = true;
    private double lastPlayerX = Double.NaN;
    private double lastPlayerY = Double.NaN;
    private double lastPlayerZ = Double.NaN;
    private long lastSpeedCheckTime = 0L;
    private float cachedPlayerSpeed = 0.0f;
    private boolean worldSpaceSpeedPrepared = false;
    private long[] hudStateKeys = new long[INITIAL_HUD_BLUR_STATES];
    private boolean[] hudStateInitialized = new boolean[INITIAL_HUD_BLUR_STATES];
    private int lastWorldCaptureWidth = -1;
    private int lastWorldCaptureHeight = -1;
    private boolean worldSpaceFramePrepared = false;
    private boolean nametagBlurWasActive = false;
    private long lastNametagBlurRefreshNs = 0L;
    private boolean hudInputValid = false;
    private long hudInputRevision = 0L;
    private long hudHalfInputRevision = Long.MIN_VALUE;
    private final HudBlurCache hudBlurCache = new HudBlurCache();
    private final HudBlurPlanner hudBlurPlanner = new HudBlurPlanner();
    private final HudKawasePasses hudPasses = new HudKawasePasses(targets);
    private boolean hudGroupsPrepared;
    private int hudBackgroundFps = 120;
    private final vorga.phazeclient.api.system.hud.HudAnimationRefreshClock hudRefreshClock =
            new vorga.phazeclient.api.system.hud.HudAnimationRefreshClock(120);
    private boolean stableHudCapturePoint = false;
    private Object lastObservedScreen = null;
    private final Vector3f scratchScale = new Vector3f();
    private final Vector3f scratchPosition = new Vector3f();
    private final Vector4f scratchRound = new Vector4f();
    private static final Vector4f ZERO_ROUND = new Vector4f();

    public void setHudBackgroundFps(int fps) {
        int clamped = MathHelper.clamp(fps, 10, 360);
        if (hudBackgroundFps == clamped) return;
        hudBackgroundFps = clamped;
        hudRefreshClock.setFps(clamped);
        forceHudRefresh = true;
    }

    public int getHudBackgroundFps() { return hudBackgroundFps; }

    public void beginCachedFrame() {
        MinecraftClient client = MinecraftClient.getInstance();
        observeScreen(client == null ? null : client.currentScreen);
        cachedFramePrepared = false;
        hudBatchMode = true;
        hudGroupsPrepared = false;
        hudBlurPlanner.beginFrame();
    }

    private void observeScreen(Object screen) {
        if (screen == lastObservedScreen) return;
        lastObservedScreen = screen;
        forceHudRefresh = true;
        BatchedHudBuffer.INSTANCE.invalidate();
        invalidateSnapshots();
    }

    private void invalidateSnapshots() {
        cachedFramePrepared = hudInputValid = hudGroupsPrepared = false;
        hudHalfInputRevision = Long.MIN_VALUE;
        invalidateHudKawaseCache();
        invalidateMenuBlurCache();
        hudBlurPlanner.reset();
    }

    public void captureBaseFrameForBlur() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }

        stableHudCapturePoint = true;
        try {
            prepareFramebuffers(client, true, false);
        } finally {
            stableHudCapturePoint = false;
        }
    }

    public void endCachedFrame() {
        hudBatchMode = false;
        hudBlurPlanner.endFrame();
    }

    public void cleanup() {
        RenderSystem.assertOnRenderThread();
        vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
        List<Framebuffer> released = targets.detach();

        List<GpuBuffer> buffers = new ArrayList<>();
        java.util.Collections.addAll(buffers, compositeUbo, dualKawaseUbo);
        hudPasses.detachBuffers(buffers);

        compositeUbo = dualKawaseUbo = null;

        hudBatchMode = false;
        forceHudRefresh = true;
        lastPlayerX = lastPlayerY = lastPlayerZ = Double.NaN;
        lastSpeedCheckTime = 0L;
        cachedPlayerSpeed = 0;
        worldSpaceSpeedPrepared = worldSpaceFramePrepared = nametagBlurWasActive = false;
        lastWorldCaptureWidth = lastWorldCaptureHeight = -1;
        lastNametagBlurRefreshNs = 0L;
        hudInputRevision = 0L;
        stableHudCapturePoint = false;
        invalidateSnapshots();
        hudRefreshClock.reset();
        lastObservedScreen = null;
        java.util.Arrays.fill(hudStateKeys, 0L);
        java.util.Arrays.fill(hudStateInitialized, false);

        Throwable failure = BlurFramebuffers.delete(released, null);

        for (GpuBuffer buffer : buffers) {
            if (buffer == null) continue;
            try { buffer.close(); }
            catch (RuntimeException | Error problem) {
                if (failure == null) failure = problem;
                else failure.addSuppressed(problem);
            }
        }
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException exception) throw exception;
    }

    public void registerHudBlurState(int slot, long stateKey) {
        if (slot < 0) {
            forceHudRefresh = true;
            return;
        }
        if (slot >= hudStateKeys.length) {
            int capacity = Math.max(slot + 1, hudStateKeys.length * 2);
            hudStateKeys = java.util.Arrays.copyOf(hudStateKeys, capacity);
            hudStateInitialized = java.util.Arrays.copyOf(hudStateInitialized, capacity);
        }
        if (!hudStateInitialized[slot] || hudStateKeys[slot] != stateKey) {
            hudStateInitialized[slot] = true;
            hudStateKeys[slot] = stateKey;
            forceHudRefresh = true;
        }
    }

    @Override
    public void render(ShapeProperties shape) {
        render(shape, false);
    }

    public void renderGaussian(ShapeProperties shape) {
        renderGaussian(shape, false);
    }

    public void renderGaussianOverlay(ShapeProperties shape) {
        renderGaussian(shape, true);
    }

    private void renderGaussian(ShapeProperties shape, boolean overlaySource) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }
        vorga.phazeclient.api.system.shape.batched.BatchedRectangle.flushIfBatching();
        observeScreen(client.currentScreen);
        if (!prepareFramebuffers(client, false, false)) {
            return;
        }
        Theme theme = Theme.getInstance();
        float blurRadius = Math.max(0.0F, shape.getQuality()) * theme.getHudBlurRadiusMultiplier();
        BlurRegion blurRegion = computeHudGaussianRegion(client, shape, blurRadius);
        long now = System.nanoTime();

        boolean useOverlay = overlaySource && menuBlurCache.hasOverlay() && targets.menuOverlayInput != null;
        if (!useOverlay && menuBlurCache.needsCapture(now)) {
            captureFramebufferInput(client, targets.menuInput);
            menuBlurCache.captured(now);
        }

        MenuBlurCache.Entry<BlurRegion> entry = menuBlurCache.select(blurRegion, useOverlay, blurRadius);
        MenuBlurSlot slot = targets.acquireMenuBlurSlot(entry);
        if (!entry.valid()) {
            slot.resolvedKey = null;
            Framebuffer source = useOverlay ? targets.menuOverlayInput : targets.menuInput;
            if (!applyDualKawaseBlur(source, blurRadius, blurRegion, slot.framebuffer)) return;
            entry.prepared(now);
        }
        float scale = (float) client.getWindow().getScaleFactor();
        float alpha = vorga.phazeclient.api.system.draw.PhazeAlpha.get();
        Matrix4f matrix4f = GuiMatrix.mat4(shape.getMatrix());
        Vector3f size = matrix4f.getScale(scratchScale).mul(scale);
        Vector4f round = scratchRound.set(shape.getRound()).mul(size.y);
        float softness = Math.max(0.001F, shape.getSoftness());
        float width = shape.getWidth() * size.x;
        float height = shape.getHeight() * size.y;
        float padX = Math.max(0.5F, softness * size.x * 0.5F);
        float padY = Math.max(0.5F, softness * size.y * 0.5F);
        float localPadX = padX / Math.max(0.001F, size.x);
        float localPadY = padY / Math.max(0.001F, size.y);
        int color = ColorUtil.multAlpha(shape.getColor().x, alpha);
        int blurMode = theme.getHudBlurMode();
        GpuTextureView compositeSource = slot.framebuffer.getColorAttachmentView();
        float compositeRadius = blurRadius;
        if (blurMode != 5) {
            GpuTextureView resolved = resolveMenuBlur(slot, shape, matrix4f, localPadX, localPadY,
                    width, height, blurRadius, blurMode);
            if (resolved != null) {
                compositeSource = resolved;
                compositeRadius = 0;
                blurMode = 0;
            }
        }

        drawComposite(
                gaussianQuad(shape, matrix4f, localPadX, localPadY, color),
                matrix4f,
                compositeSource,
                null,
                width, height,
                round,
                softness,
                compositeRadius,
                blurMode,
                noTint(),
                1.0F,
                false,
                true,
                padX,
                padY);
    }

    private BuiltBuffer gaussianQuad(ShapeProperties shape, Matrix4f matrix, float padX, float padY, int color) {
        BufferBuilder buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        drawEngine.quad(matrix, buffer, shape.getX() - padX, shape.getY() - padY,
                shape.getWidth() + padX * 2.0F, shape.getHeight() + padY * 2.0F, color);
        return buffer.end();
    }

    private GpuTextureView resolveMenuBlur(MenuBlurSlot slot, ShapeProperties shape, Matrix4f matrix,
                                          float padX, float padY, float width, float height, float radius, int mode) {
        if (mode == 5 || !slot.entry.valid() || slot.framebuffer == null) return null;
        MinecraftClient client = MinecraftClient.getInstance();
        Framebuffer main = client.getFramebuffer();
        GpuTextureView target = RenderSystem.outputColorTextureOverride != null
                ? RenderSystem.outputColorTextureOverride : main.getColorAttachmentView();
        Framebuffer blurred = slot.framebuffer;
        GpuTextureView source = blurred.getColorAttachmentView();
        if (source == null || source.isClosed() || target == null || target.isClosed()
                || target.getWidth(0) != blurred.textureWidth || target.getHeight(0) != blurred.textureHeight
                || main.textureWidth != blurred.textureWidth || main.textureHeight != blurred.textureHeight) return null;
        slot.ensureResolve();
        float guiWidth = vorga.phazeclient.api.system.draw.GuiProjection.width(
                (float) client.getWindow().getFramebufferWidth() / Math.max(1, client.getWindow().getScaleFactor()));
        float guiHeight = vorga.phazeclient.api.system.draw.GuiProjection.height(
                (float) client.getWindow().getFramebufferHeight() / Math.max(1, client.getWindow().getScaleFactor()));
        float x = shape.getX() - padX, y = shape.getY() - padY;
        float quadWidth = shape.getWidth() + padX * 2.0F, quadHeight = shape.getHeight() + padY * 2.0F;
        if (slot.resolvedKey != null && slot.resolvedKey.matches(source, target, slot.entry.sourceRevision(), slot.entry.lastRefreshNs(),
                radius, mode, x, y, quadWidth, quadHeight, main.textureWidth, main.textureHeight, guiWidth, guiHeight, matrix))
            return slot.resolved.getColorAttachmentView();

        vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
        GpuTextureView previousColor = RenderSystem.outputColorTextureOverride;
        GpuTextureView previousDepth = RenderSystem.outputDepthTextureOverride;
        var scissor = RenderSystem.getScissorStateForRenderTypeDraws();
        boolean clipped = scissor.isEnabled();
        int clipX = scissor.getX(), clipY = scissor.getY(), clipWidth = scissor.getWidth(), clipHeight = scissor.getHeight();
        slot.resolvedKey = null;
        RenderSystem.outputColorTextureOverride = slot.resolved.getColorAttachmentView();
        RenderSystem.outputDepthTextureOverride = null;
        RenderSystem.disableScissorForRenderTypeDraws();
        try {
            drawComposite(gaussianQuad(shape, matrix, padX, padY, 0xFFFFFFFF), matrix, source, null,
                    width, height, ZERO_ROUND, 1, radius, mode, noTint(), 1, true, true, 0, 0);
        } finally {
            RenderSystem.outputColorTextureOverride = previousColor;
            RenderSystem.outputDepthTextureOverride = previousDepth;
            if (clipped) RenderSystem.enableScissorForRenderTypeDraws(clipX, clipY, clipWidth, clipHeight);
            else RenderSystem.disableScissorForRenderTypeDraws();
        }
        slot.resolvedKey = new HudBlurResolveKey(source, target, slot.entry.sourceRevision(), slot.entry.lastRefreshNs(), radius, mode,
                x, y, quadWidth, quadHeight, main.textureWidth, main.textureHeight, guiWidth, guiHeight, matrix);
        return slot.resolved.getColorAttachmentView();
    }

    public void renderCached(ShapeProperties shape) {
        if (hudImmediateDrawsSuppressed) {
            return;
        }
        render(shape, true);
    }

    public void prepareWorldRectInput() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }
        if (!prepareFramebuffers(client, false, false)) {
            return;
        }
        prepareNametagInput(client);
    }

    public void renderWorldRect(
            Matrix4f matrix,
            float x,
            float y,
            float width,
            float height,
            float quality,
            int tintColor,
            boolean drawFallback,
            float opacity
    ) {
        float clampedOpacity = MathHelper.clamp(opacity, 0.0F, 1.0F);
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            if (drawFallback) {
                drawWorldFallbackRect(matrix, x, y, width, height, tintColor);
            }
            return;
        }
        if (!prepareFramebuffers(client, false, false)) {
            if (drawFallback) {
                drawWorldFallbackRect(matrix, x, y, width, height, tintColor);
            }
            return;
        }

        prepareNametagInput(client);

        if (drawFallback) {
            drawWorldFallbackRect(matrix, x, y, width, height, tintColor);
        }

        if (clampedOpacity <= 0.001F) {
            return;
        }

        BufferBuilder buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        int blurColor = (MathHelper.clamp(Math.round(clampedOpacity * 255.0F), 0, 255) << 24) | 0x00FFFFFF;
        drawEngine.quad(matrix, buffer, x, y, width, height, blurColor);

        Theme theme = Theme.getInstance();

        float compositeBlurRadius = MathHelper.clamp(quality * 4.0F, 0.0F, 16.0F);
        drawComposite(
                buffer.end(),
                matrix,
                targets.nametagInput != null ? targets.nametagInput.getColorAttachmentView() : null,
                null,
                width, height,
                scratchRound.set(0.0F, 0.0F, 0.0F, 0.0F),
                0.001F,
                compositeBlurRadius,
                theme.getHudBlurMode(),
                tintVector(tintColor, scratchTint),
                1.0F,
                true,
                false,
                0.0F,
                0.0F);
    }

    private void prepareNametagInput(MinecraftClient client) {
        int framebufferWidth = Math.max(1, client.getWindow().getFramebufferWidth());
        int framebufferHeight = Math.max(1, client.getWindow().getFramebufferHeight());

        if (!worldSpaceFramePrepared
                || framebufferWidth != lastWorldCaptureWidth
                || framebufferHeight != lastWorldCaptureHeight) {
            long now = System.nanoTime();
            boolean refresh = !nametagBlurWasActive
                    || framebufferWidth != lastWorldCaptureWidth
                    || framebufferHeight != lastWorldCaptureHeight
                    || now - lastNametagBlurRefreshNs >= NAMETAG_BLUR_REFRESH_INTERVAL_NS;
            nametagBlurWasActive = true;
            if (refresh) {
                captureFramebufferInput(client, targets.nametagInput);
                lastNametagBlurRefreshNs = now;
                lastWorldCaptureWidth = framebufferWidth;
                lastWorldCaptureHeight = framebufferHeight;
            }
            worldSpaceFramePrepared = true;
        }
    }

    private void drawWorldFallbackRect(Matrix4f matrix, float x, float y, float width, float height, int tintColor) {
        if (((tintColor >>> 24) & 0xFF) == 0 || width <= 0.0F || height <= 0.0F) {
            return;
        }
        BufferBuilder fallback = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        drawEngine.quad(matrix, fallback, x, y, width, height, tintColor);
        vorga.phazeclient.util.render.PhazeRenderLayers.getHitboxFill().draw(fallback.end());
    }

    public void beginWorldSpaceFrame(boolean enabled) {
        worldSpaceFramePrepared = false;
        worldSpaceSpeedPrepared = false;
        if (!enabled) {
            nametagBlurWasActive = false;
        }
    }

    public void renderCachedBatch(List<ShapeProperties> shapes) {
        if (hudImmediateDrawsSuppressed || shapes == null || shapes.isEmpty()) {
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }
        vorga.phazeclient.api.system.shape.batched.BatchedRectangle.flushIfBatching();
        if (!prepareFramebuffers(client, true, true)) {
            return;
        }

        PreparedBlurState batchState = resolvePreparedBatchBlurState(client, shapes);
        for (ShapeProperties shape : shapes) {
            if (shape == null) continue;
            if (batchState != null && computeHudGaussianRegion(client, shape, 0.0F) == null) continue;
            renderPreparedShape(client, shape, true, batchState);
        }
    }

    private void render(ShapeProperties shape, boolean cacheFrame) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }

        vorga.phazeclient.api.system.shape.batched.BatchedRectangle.flushIfBatching();

        if (!prepareFramebuffers(client, cacheFrame, true)) {
            return;
        }

        renderPreparedShape(client, shape, cacheFrame, null);
    }

    private void renderPreparedShape(MinecraftClient client, ShapeProperties shape, boolean useHudCache,
                                     PreparedBlurState batchState) {
        PreparedBlurState preparedState = batchState != null ? batchState : resolvePreparedBlurState(client, shape, useHudCache);
        if (preparedState == null) return;

        float scale = (float) client.getWindow().getScaleFactor();
        float alpha = vorga.phazeclient.api.system.draw.PhazeAlpha.get();
        Matrix4f matrix4f = GuiMatrix.mat4(shape.getMatrix());
        Vector3f size = matrix4f.getScale(scratchScale).mul(scale);
        Vector4f round = scratchRound.set(shape.getRound()).mul(size.y);
        float softness = Math.max(0.001F, shape.getSoftness());
        float width = shape.getWidth() * size.x;
        float height = shape.getHeight() * size.y;
        float padX = Math.max(0.5F, softness * size.x * 0.5F);
        float padY = Math.max(0.5F, softness * size.y * 0.5F);
        float localPadX = padX / Math.max(0.001F, size.x);
        float localPadY = padY / Math.max(0.001F, size.y);
        int color = ColorUtil.multAlpha(shape.getColor().x, alpha);

        if (useHudCache && queueHudComposite(shape, preparedState, color, round, width, height, softness,
                padX, padY, localPadX, localPadY)) return;

        BufferBuilder buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        drawEngine.quad(
                matrix4f,
                buffer,
                shape.getX() - localPadX,
                shape.getY() - localPadY,
                shape.getWidth() + localPadX * 2.0F,
                shape.getHeight() + localPadY * 2.0F,
                color
        );

        drawComposite(
                buffer.end(),
                matrix4f,
                preparedState.sourceTexture(),
                null,
                width, height,
                round,
                softness,
                preparedState.blurRadius(),
                preparedState.blurMode(),
                noTint(),
                1.0F,
                false,
                true,
                padX,
                padY);
    }

    private boolean queueHudComposite(ShapeProperties shape, PreparedBlurState preparedState, int color, Vector4f round,
                                       float width, float height, float softness, float padX, float padY,
                                       float localPadX, float localPadY) {
        var context = vorga.phazeclient.api.system.shape.batched.GuiBatch.currentContext();
        if (!hudBatchMode || !vorga.phazeclient.api.system.hud.HudCapture.isActive() || context == null) return false;
        var target = MinecraftClient.getInstance().getFramebuffer();
        vorga.phazeclient.api.system.hud.HudBlurBackground.draw(context, shape.getMatrix(), context.scissorStack.peekLast(),
                shape.getX(), shape.getY(), shape.getWidth(), shape.getHeight(), color, round,
                width, height, softness, preparedState.blurRadius(), preparedState.blurMode(),
                padX, padY, localPadX, localPadY, preparedState.sourceTexture(), targets.input.getColorAttachmentView(),
                target.textureWidth, target.textureHeight);
        return true;
    }

    private PreparedBlurState resolvePreparedBlurState(MinecraftClient client, ShapeProperties shape, boolean useHudCache) {
        if (client == null || shape == null || targets.input == null || targets.hudHalfInput == null) {
            return null;
        }

        Theme theme = Theme.getInstance();
        int blurMode = theme.getHudBlurMode();
        float blurRadius = Math.max(0.0F, shape.getQuality()) * theme.getHudBlurRadiusMultiplier();
        float hudGaussianRadius = blurRadius * HUD_GAUSSIAN_STRENGTH_MULTIPLIER;
        int effectiveBlurMode = blurMode;
        float effectiveBlurRadius = blurRadius;

        Framebuffer sourceInput = useHudCache ? targets.input : targets.immediateInput;
        if (sourceInput == null) return null;
        GpuTextureView sourceTexture = sourceInput.getColorAttachmentView();

        BlurRegion visibleRegion = computeHudGaussianRegion(client, shape, 0.0f);
        if (visibleRegion == null) {
            return null;
        }

        if (useHudCache && blurMode == 2 && blurRadius > 0.0f && cacheFrameReadyForHud()) {
            BlurRegion blurRegion = computeHudGaussianRegion(client, shape, hudGaussianRadius);
            hudBlurPlanner.remember(Math.min(hudGaussianRadius, 24.0F), plannerRect(blurRegion));
            if (hudGaussianRadius <= HUD_FINE_KAWASE_THRESHOLD) {
                return new PreparedBlurState(sourceTexture, 4, hudGaussianRadius / HUD_FINE_KAWASE_THRESHOLD);
            }
            prepareHudBlurGroups();
            Framebuffer prepared = applyOptimizedHudKawaseBlur(hudGaussianRadius, blurRegion);
            if (prepared != null) {
                sourceTexture = prepared.getColorAttachmentView();
                effectiveBlurMode = hudGaussianRadius < 12.0F ? 5 : 0;
                effectiveBlurRadius = effectiveBlurMode == 5 ? hudGaussianRadius : 0.0F;
            } else {
                effectiveBlurMode = 2;
                effectiveBlurRadius = blurRadius;
            }
        }

        return new PreparedBlurState(sourceTexture, effectiveBlurMode, effectiveBlurRadius);
    }

    private PreparedBlurState resolvePreparedBatchBlurState(MinecraftClient client, List<ShapeProperties> shapes) {
        if (client == null || shapes == null || shapes.isEmpty() || !cacheFrameReadyForHud()) {
            return null;
        }
        Theme theme = Theme.getInstance();
        if (theme == null || theme.getHudBlurMode() != 2) {
            return null;
        }

        float sharedRadius = -1.0f;
        BlurRegion union = null;
        long regionArea = 0L;
        for (ShapeProperties shape : shapes) {
            if (shape == null) continue;
            float radius = Math.max(0.0F, shape.getQuality()) * theme.getHudBlurRadiusMultiplier();
            if (radius <= 0.0f) return null;
            if (sharedRadius < 0.0f) {
                sharedRadius = radius;
            } else if (Math.abs(sharedRadius - radius) >= 0.01f) {
                return null;
            }
            BlurRegion region = computeHudGaussianRegion(client, shape, radius * HUD_GAUSSIAN_STRENGTH_MULTIPLIER);
            if (region != null) {
                union = union == null ? region : unionBlurRegions(union, region);
                regionArea += (long) region.width * region.height;
            }
        }
        if (sharedRadius <= 0.0f || union == null) {
            return null;
        }
        if ((long) union.width * union.height > regionArea) return null;

        float hudRadius = sharedRadius * HUD_GAUSSIAN_STRENGTH_MULTIPLIER;
        hudBlurPlanner.remember(Math.min(hudRadius, 24.0F), plannerRect(union));
        if (hudRadius <= HUD_FINE_KAWASE_THRESHOLD) {
            return new PreparedBlurState(targets.input.getColorAttachmentView(), 4, hudRadius / HUD_FINE_KAWASE_THRESHOLD);
        }
        prepareHudBlurGroups();
        Framebuffer prepared = applyOptimizedHudKawaseBlur(hudRadius, union);
        if (prepared == null) {
            return null;
        }
        return new PreparedBlurState(prepared.getColorAttachmentView(), hudRadius < 12.0F ? 5 : 0,
                hudRadius < 12.0F ? hudRadius : 0.0F);
    }

    private boolean cacheFrameReadyForHud() {
        return hudInputValid && targets.hudHalfInput != null;
    }

    private boolean prepareFramebuffers(MinecraftClient client, boolean cacheFrame, boolean refreshNonCachedInput) {
        int framebufferWidth = Math.max(1, client.getWindow().getFramebufferWidth());
        int framebufferHeight = Math.max(1, client.getWindow().getFramebufferHeight());
        boolean resized = targets.needsResize(framebufferWidth, framebufferHeight);
        if (resized) {
            if (targets.input != null) {
                vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
                hudPasses.clear();
            }
            // Revoke all previous captures even when a driver fails halfway through resizing.
            invalidateSnapshots();
            worldSpaceFramePrepared = nametagBlurWasActive = false;
            lastWorldCaptureWidth = lastWorldCaptureHeight = -1;
            targets.resize(framebufferWidth, framebufferHeight);
        }

        if (cacheFrame) {
            if (cachedFramePrepared && hudInputValid && !resized && !forceHudRefresh) {
                return true;
            }
            long now = System.nanoTime();

            HudOptimizer optimizer = HudOptimizer.getInstance();
            setHudBackgroundFps(optimizer.blurBackgroundFps.getInt());
            boolean refreshDue = !optimizer.isEnabled() || hudRefreshClock.due(now);

            boolean guiOpen = client.currentScreen != null;
            boolean needsCapture = !hudInputValid
                    || resized
                    || ((!guiOpen || stableHudCapturePoint) && refreshDue);
            if (needsCapture) {
                captureHudInput(client);
                hudRefreshClock.captured(now);
            }
            if (forceHudRefresh) {
                invalidateHudKawaseCache();
                forceHudRefresh = false;
            }
            cachedFramePrepared = true;
            return true;
        }

        if (refreshNonCachedInput) {
            captureFramebufferInput(client, targets.immediateInput);
        }
        return true;
    }

    public void captureMenuOverlayFrame() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }

        vorga.phazeclient.api.system.shape.batched.BatchedRectangle.flushIfBatching();
        observeScreen(client.currentScreen);
        if (!prepareFramebuffers(client, false, false)) {
            return;
        }

        captureFramebufferInput(client, targets.overlay());
        menuBlurCache.capturedOverlay();
    }

    private void captureHudInput(MinecraftClient client) {
        vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
        hudInputValid = false;
        cachedFramePrepared = false;
        invalidateHudKawaseCache();
        hudHalfInputRevision = Long.MIN_VALUE;
        hudGroupsPrepared = false;
        captureFramebufferInput(client, targets.input);
        hudInputValid = true;
        hudInputRevision++;
    }

    private void captureFramebufferInput(MinecraftClient client, Framebuffer target) {
        Framebuffer framebuffer = vorga.phazeclient.api.system.hud.HudCapture.isActive()
                ? BatchedHudBuffer.INSTANCE.getRealMainFramebuffer()
                : client.getFramebuffer();
        if (framebuffer == null) {
            framebuffer = client.getFramebuffer();
        }
        if (framebuffer == null || target == null) {
            throw new IllegalStateException("Blur snapshot has no source/target framebuffer");
        }

        blitFramebuffer(framebuffer, target, FilterMode.NEAREST, null);
    }

    private static void blitFramebuffer(Framebuffer source, Framebuffer target, FilterMode filter, BlurRegion targetScissor) {
        if (source == null || target == null) {
            return;
        }
        RenderSystem.assertOnRenderThread();

        if (targetScissor == null
                && filter == FilterMode.NEAREST
                && source.textureWidth == target.textureWidth
                && source.textureHeight == target.textureHeight) {
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(
                    source.getColorAttachment(),
                    target.getColorAttachment(),
                    0,
                    0,
                    0,
                    0,
                    0,
                    source.textureWidth,
                    source.textureHeight
            );
            return;
        }

        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "phaze/blur copy",
                target.getColorAttachmentView(),
                OptionalInt.empty())) {
            pass.setPipeline(COPY_PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            if (targetScissor != null) {
                pass.enableScissor(targetScissor.x, targetScissor.y, targetScissor.width, targetScissor.height);
            }

            pass.bindTexture("InSampler", source.getColorAttachmentView(), RenderSystem.getSamplerCache().get(filter));
            pass.draw(0, 3);
        }
    }

    private boolean applyDualKawaseBlur(
            Framebuffer sourceInput,
            float blurRadius,
            BlurRegion region,
            Framebuffer output
    ) {
        if (sourceInput == null || output == null || targets.halfA == null || targets.halfB == null || targets.quarterA == null || targets.quarterB == null) {
            return false;
        }

        float quantizedRadius = MathHelper.clamp(blurRadius, 0.0f, 24.0f);

        float normalized = MathHelper.clamp(quantizedRadius / 8.0f, 0.0f, 1.0f);
        float downOffset1 = quantizedRadius * 0.08f;
        float downOffset2 = quantizedRadius * 0.10f;
        runDualKawasePass(sourceInput, targets.halfA, downOffset1, true, region);
        runDualKawasePass(targets.halfA, targets.quarterA, downOffset2, true, region);

        int passes = 2;
        Framebuffer src = targets.quarterA;
        Framebuffer dst = targets.quarterB;
        for (int i = 0; i < passes; i++) {
            float offset = quantizedRadius * (0.18f + i * (0.02f + normalized * 0.015f));
            runDualKawasePass(src, dst, offset, true, region);
            Framebuffer tmp = src;
            src = dst;
            dst = tmp;
        }

        float upOffset1 = quantizedRadius * 0.09f;
        runDualKawasePass(src, targets.halfB, upOffset1, false, region);
        blitColorRegion(targets.halfB, output, region, FilterMode.LINEAR);

        return true;
    }

    private void blitColorRegion(Framebuffer source, Framebuffer target, BlurRegion region, FilterMode filter) {

        BlurRegion targetRegion = scaleBlurRegion(region, target.textureWidth, target.textureHeight);
        blitFramebuffer(source, target, filter, targetRegion);
    }

    private BlurRegion scaleBlurRegion(BlurRegion region, int targetWidth, int targetHeight) {
        if (region == null || targets.input == null) {
            return new BlurRegion(0, 0, targetWidth, targetHeight);
        }

        float scaleX = targetWidth / (float) targets.input.textureWidth;
        float scaleY = targetHeight / (float) targets.input.textureHeight;
        int left = MathHelper.clamp(MathHelper.floor(region.x * scaleX) - 2, 0, targetWidth);
        int bottom = MathHelper.clamp(MathHelper.floor(region.y * scaleY) - 2, 0, targetHeight);
        int right = MathHelper.clamp(MathHelper.ceil((region.x + region.width) * scaleX) + 2, 0, targetWidth);
        int top = MathHelper.clamp(MathHelper.ceil((region.y + region.height) * scaleY) + 2, 0, targetHeight);
        return new BlurRegion(left, bottom, Math.max(1, right - left), Math.max(1, top - bottom));
    }

    private Framebuffer applyOptimizedHudKawaseBlur(float blurRadius, BlurRegion region) {
        if (targets.hudHalfInput == null || targets.quarterA == null || targets.quarterB == null || targets.halfB == null || region == null) {
            return null;
        }
        float radius = MathHelper.clamp(blurRadius, 0.0f, 24.0f);
        BlurRegion write = hudWriteRegion(region);
        int index = hudBlurCache.select(2, radius, region, write, hudInputRevision);
        Framebuffer target = targets.acquireHudBlurSlot(index);
        if (hudBlurCache.selectedPrepared) return target;
        ensureHudHalfInput();
        hudBlurCache.discardOverlapping(index, write);
        hudPasses.run(target, radius, List.of(plannerRect(region)));
        hudBlurCache.remember(index, 2, radius, region, write);
        return target;
    }

    private void prepareHudBlurGroups() {
        if (hudGroupsPrepared) return;
        hudGroupsPrepared = true;
        for (HudBlurPlanner.Group group : hudBlurPlanner.groups()) {
            if (group.regions().size() <= 1) continue;
            List<BlurRegion> regions = new ArrayList<>(group.regions().size());
            BlurRegion union = null, writeUnion = null;
            boolean allPrepared = true;
            for (HudBlurPlanner.Rect rect : group.regions()) {
                BlurRegion region = blurRegion(rect);
                regions.add(region);
                union = union == null ? region : unionBlurRegions(union, region);
                BlurRegion write = hudWriteRegion(region);
                writeUnion = writeUnion == null ? write : unionBlurRegions(writeUnion, write);
                allPrepared &= hudBlurCache.hasPrepared(2, group.radius(), region, hudInputRevision);
            }
            if (allPrepared) continue;
            int index = hudBlurCache.select(2, group.radius(), union, writeUnion, hudInputRevision);
            Framebuffer target = targets.acquireHudBlurSlot(index);
            ensureHudHalfInput();
            hudBlurCache.discardOverlapping(index, writeUnion);
            hudPasses.run(target, group.radius(), group.regions());
            for (BlurRegion region : regions) {
                hudBlurCache.remember(index, 2, group.radius(), region, hudWriteRegion(region));
            }
        }
    }

    private void ensureHudHalfInput() {
        if (hudHalfInputRevision == hudInputRevision) return;
        blitFramebuffer(targets.input, targets.hudHalfInput, FilterMode.LINEAR, null);
        hudHalfInputRevision = hudInputRevision;
    }

    private BlurRegion hudWriteRegion(BlurRegion region) {
        HudBlurPlanner.Rect half = HudBlurPlanner.scale(plannerRect(region), targets.input.textureWidth,
                targets.input.textureHeight, targets.hudHalfInput.textureWidth, targets.hudHalfInput.textureHeight);
        return blurRegion(HudBlurPlanner.scale(half, targets.hudHalfInput.textureWidth, targets.hudHalfInput.textureHeight,
                targets.input.textureWidth, targets.input.textureHeight));
    }

    private static HudBlurPlanner.Rect plannerRect(BlurRegion region) {
        return new HudBlurPlanner.Rect(region.x, region.y, region.width, region.height);
    }

    private static BlurRegion blurRegion(HudBlurPlanner.Rect rect) {
        return new BlurRegion(rect.x(), rect.y(), rect.width(), rect.height());
    }

    public void invalidateHudKawaseCachePublic() {
        invalidateHudKawaseCache();
        forceHudRefresh = true;
    }

    private void invalidateHudKawaseCache() {
        hudBlurCache.invalidate();
    }

    private void invalidateMenuBlurCache() {
        menuBlurCache.invalidate();
        targets.invalidateMenuResolves();
    }

    private static BlurRegion unionBlurRegions(BlurRegion a, BlurRegion b) {
        int left = Math.min(a.x, b.x);
        int bottom = Math.min(a.y, b.y);
        int right = Math.max(a.x + a.width, b.x + b.width);
        int top = Math.max(a.y + a.height, b.y + b.height);
        return new BlurRegion(left, bottom, right - left, top - bottom);
    }

    private void runDualKawasePass(
            Framebuffer source,
            Framebuffer target,
            float offset,
            boolean downsample,
            BlurRegion region
    ) {
        if (source == null || target == null) {
            return;
        }

        writeDualKawaseConfig(source, offset, downsample);
        runFullscreenPass(DUAL_KAWASE_PIPELINE, "phaze/blur dual kawase",
                source, target, dualKawaseUbo, "DualKawaseConfig", region);
    }

    private void writeDualKawaseConfig(Framebuffer source, float offset, boolean downsample) {
        dualKawaseUbo = ensureUbo(dualKawaseUbo, "phaze/blur dual kawase", DUAL_KAWASE_UBO_SIZE);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, DUAL_KAWASE_UBO_SIZE)
                    .putVec2(1.0F / source.textureWidth, 1.0F / source.textureHeight)
                    .putFloat(offset)
                    .putInt(downsample ? 1 : 0)
                    .get();
            RenderSystem.getDevice().createCommandEncoder()
                    .writeToBuffer(dualKawaseUbo.slice(), data);
        }
    }

    private void runFullscreenPass(
            RenderPipeline pipeline,
            String label,
            Framebuffer source,
            Framebuffer target,
            GpuBuffer ubo,
            String uniformName,
            BlurRegion region
    ) {
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> label,
                target.getColorAttachmentView(),
                OptionalInt.empty())) {
            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform(uniformName, ubo.slice());
            pass.bindTexture("Sampler0", source.getColorAttachmentView(),
                    RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
            if (region != null) {
                BlurRegion scaled = scaleBlurRegion(region, target.textureWidth, target.textureHeight);
                pass.enableScissor(scaled.x(), scaled.y(), scaled.width(), scaled.height());
            }
            pass.draw(0, 3);
        }
    }

    private void drawComposite(
            BuiltBuffer built,
            Matrix4f modelView,
            GpuTextureView blurred,
            GpuTextureView previous,
            float sizeX, float sizeY,
            Vector4f radius,
            float smoothness,
            float blurRadius,
            int blurMode,
            Vector4f tintColor,
            float frameMix,
            boolean rectMask,
            boolean guiSpace,
            float maskPadX,
            float maskPadY
    ) {
        if (built == null) {
            return;
        }
        try (built) {
            if (blurred == null) return;
            float effectiveMix = previous == null ? 1.0F : MathHelper.clamp(frameMix, 0.0F, 1.0F);

            compositeUbo = ensureUbo(compositeUbo, "phaze/blur composite", COMPOSITE_UBO_SIZE);
            if (compositeUbo == null) return;
            Framebuffer drawTarget = MinecraftClient.getInstance().getFramebuffer();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer data = Std140Builder.onStack(stack, COMPOSITE_UBO_SIZE)
                        .putVec4(radius.x, radius.y, radius.z, radius.w)
                        .putVec4(tintColor.x, tintColor.y, tintColor.z, tintColor.w)
                        .putVec2(sizeX, sizeY)
                        .putFloat(smoothness)
                        .putFloat(blurRadius)
                        .putFloat(effectiveMix)
                        .putInt(rectMask ? 1 : 0)
                        .putInt(blurMode)
                        .putVec2(drawTarget.textureWidth, drawTarget.textureHeight)
                        .putVec2(maskPadX, maskPadY)
                        .get();
                RenderSystem.getDevice().createCommandEncoder()
                        .writeToBuffer(compositeUbo.slice(), data);
            }

            GpuTextureView previousView = blurMode == 5 ? targets.input.getColorAttachmentView()
                    : previous != null ? previous : blurred;

            if (guiSpace) {
                vorga.phazeclient.api.system.draw.GuiProjection.begin();
            }
            try {
                Matrix4f pose = guiSpace
                        ? vorga.phazeclient.api.system.draw.GuiProjection.guiModelView(scratchCompositePose)
                        : scratchCompositePose.set(RenderSystem.getModelViewMatrix());
                vorga.phazeclient.api.system.draw.GpuDraw.drawWithUniforms(
                        guiSpace ? COMPOSITE_PIPELINE : WORLD_COMPOSITE_PIPELINE,
                        built,
                        "Sampler0", blurred,
                        "Sampler1", previousView,
                        FilterMode.LINEAR,
                        pose,
                        new Vector4f(1.0F, 1.0F, 1.0F, 1.0F),
                        "BlurCompositeConfig", compositeUbo);
            } finally {
                if (guiSpace) {
                    vorga.phazeclient.api.system.draw.GuiProjection.end();
                }
            }
        }
    }

    private final Matrix4f scratchCompositePose = new Matrix4f();

    private static GpuBuffer ensureUbo(GpuBuffer existing, String label, int size) {
        if (existing != null && !existing.isClosed()) {
            return existing;
        }

        return RenderSystem.getDevice().createBuffer(
                () -> label,
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                size);
    }

    public float getPlayerSpeed(MinecraftClient client) {
        if (client == null || client.player == null) {
            return 0.0f;
        }
        if (worldSpaceSpeedPrepared) {
            return cachedPlayerSpeed;
        }
        worldSpaceSpeedPrepared = true;

        var playerPos = client.player.getEntityPos();
        long currentTime = System.currentTimeMillis();

        if (Double.isNaN(lastPlayerX)) {
            lastPlayerX = playerPos.x;
            lastPlayerY = playerPos.y;
            lastPlayerZ = playerPos.z;
            lastSpeedCheckTime = currentTime;
            return 0.0f;
        }

        double deltaTime = (currentTime - lastSpeedCheckTime) / 1000.0;
        if (deltaTime < 0.05) {
            return cachedPlayerSpeed;
        }

        double dx = playerPos.x - lastPlayerX;
        double dy = playerPos.y - lastPlayerY;
        double dz = playerPos.z - lastPlayerZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        cachedPlayerSpeed = (float) (distance / deltaTime);

        lastPlayerX = playerPos.x;
        lastPlayerY = playerPos.y;
        lastPlayerZ = playerPos.z;
        lastSpeedCheckTime = currentTime;

        return cachedPlayerSpeed;
    }

    private BlurRegion computeHudGaussianRegion(MinecraftClient client, ShapeProperties shape, float blurRadius) {
        if (client == null || client.getWindow() == null || shape == null || shape.getMatrix() == null) {
            return null;
        }

        float scale = (float) client.getWindow().getScaleFactor();
        Matrix4f matrix4f = GuiMatrix.mat4(shape.getMatrix());
        float softness = Math.max(0.001F, shape.getSoftness());
        Vector3f pos = matrix4f.transformPosition(
                shape.getX() - softness / 2.0F,
                shape.getY() - softness / 2.0F,
                0.0F,
                scratchPosition
        ).mul(scale);
        Vector3f size = matrix4f.getScale(scratchScale).mul(scale);
        float width = (shape.getWidth() + softness) * size.x;
        float height = (shape.getHeight() + softness) * size.y;
        int margin = Math.max(2, MathHelper.ceil(blurRadius) + 2);

        int framebufferWidth = Math.max(1, client.getWindow().getFramebufferWidth());
        int framebufferHeight = Math.max(1, client.getWindow().getFramebufferHeight());
        int left = MathHelper.clamp(MathHelper.floor(pos.x) - margin, 0, framebufferWidth);
        int top = MathHelper.clamp(MathHelper.floor(pos.y) - margin, 0, framebufferHeight);
        int right = MathHelper.clamp(MathHelper.ceil(pos.x + width) + margin, 0, framebufferWidth);
        int bottom = MathHelper.clamp(MathHelper.ceil(pos.y + height) + margin, 0, framebufferHeight);

        if (right <= left || bottom <= top) {
            return null;
        }

        return new BlurRegion(left, framebufferHeight - bottom, right - left, bottom - top);
    }

    record BlurRegion(int x, int y, int width, int height) {
        private boolean contains(BlurRegion other) {
            return other.x >= x && other.y >= y
                    && other.x + other.width <= x + width && other.y + other.height <= y + height;
        }
        private boolean intersects(BlurRegion other) {
            return x < other.x + other.width && other.x < x + width
                    && y < other.y + other.height && other.y < y + height;
        }
    }

    private static final class HudBlurCache {
        private final BlurRegion[][] regions = new BlurRegion[HUD_BLUR_CACHE_SLOTS][MAX_PREPARED_HUD_KAWASE_REGIONS];
        private final BlurRegion[][] writes = new BlurRegion[HUD_BLUR_CACHE_SLOTS][MAX_PREPARED_HUD_KAWASE_REGIONS];
        private final int[][] modes = new int[HUD_BLUR_CACHE_SLOTS][MAX_PREPARED_HUD_KAWASE_REGIONS];
        private final float[][] radii = new float[HUD_BLUR_CACHE_SLOTS][MAX_PREPARED_HUD_KAWASE_REGIONS];
        private final int[] counts = new int[HUD_BLUR_CACHE_SLOTS];
        private final long[] lastUse = new long[HUD_BLUR_CACHE_SLOTS];
        private long revision = Long.MIN_VALUE;
        private long sequence;
        private boolean selectedPrepared;

        private void invalidate() {
            revision = Long.MIN_VALUE;
            selectedPrepared = false;
            java.util.Arrays.fill(counts, 0);
            for (BlurRegion[] slot : regions) java.util.Arrays.fill(slot, null);
            for (BlurRegion[] slot : writes) java.util.Arrays.fill(slot, null);
        }

        private boolean contains(int slot, int mode, float radius, BlurRegion region) {
            for (int i = 0; i < counts[slot]; i++) {
                if (modes[slot][i] == mode && Float.floatToIntBits(radii[slot][i]) == Float.floatToIntBits(radius)
                        && regions[slot][i].contains(region)) return true;
            }
            return false;
        }

        private boolean hasPrepared(int mode, float radius, BlurRegion region, long sourceRevision) {
            if (revision != sourceRevision) return false;
            for (int slot = 0; slot < regions.length; slot++) {
                if (contains(slot, mode, radius, region)) return true;
            }
            return false;
        }

        private int select(int mode, float radius, BlurRegion region, BlurRegion write, long sourceRevision) {
            selectedPrepared = false;
            if (revision != sourceRevision) {
                invalidate();
                revision = sourceRevision;
            }
            int best = 0, bestOverlaps = Integer.MAX_VALUE;
            for (int slot = 0; slot < regions.length; slot++) {
                if (contains(slot, mode, radius, region)) {
                    selectedPrepared = true;
                    lastUse[slot] = ++sequence;
                    return slot;
                }
                int overlaps = 0;
                for (int i = 0; i < counts[slot]; i++) {
                    if (write.intersects(writes[slot][i])) overlaps++;
                }
                if (overlaps == 0 && counts[slot] == regions[slot].length) overlaps = 1;
                if (overlaps < bestOverlaps || (overlaps == bestOverlaps
                        && (overlaps == 0 ? counts[slot] > counts[best] : lastUse[slot] < lastUse[best]))) {
                    best = slot;
                    bestOverlaps = overlaps;
                }
            }
            lastUse[best] = ++sequence;
            return best;
        }

        private void discardOverlapping(int slot, BlurRegion write) {
            int kept = 0;
            for (int i = 0; i < counts[slot]; i++) {
                if (write.intersects(writes[slot][i])) continue;
                regions[slot][kept] = regions[slot][i];
                writes[slot][kept] = writes[slot][i];
                modes[slot][kept] = modes[slot][i];
                radii[slot][kept++] = radii[slot][i];
            }
            if (kept < counts[slot]) {
                java.util.Arrays.fill(regions[slot], kept, counts[slot], null);
                java.util.Arrays.fill(writes[slot], kept, counts[slot], null);
            }
            counts[slot] = kept;
        }

        private void remember(int slot, int mode, float radius, BlurRegion region, BlurRegion write) {
            int kept = counts[slot];
            if (kept == regions[slot].length) {
                System.arraycopy(regions[slot], 1, regions[slot], 0, --kept);
                System.arraycopy(writes[slot], 1, writes[slot], 0, kept);
                System.arraycopy(modes[slot], 1, modes[slot], 0, kept);
                System.arraycopy(radii[slot], 1, radii[slot], 0, kept);
            }
            regions[slot][kept] = region;
            writes[slot][kept] = write;
            modes[slot][kept] = mode;
            radii[slot][kept++] = radius;
            counts[slot] = kept;
        }
    }

    private record PreparedBlurState(GpuTextureView sourceTexture, int blurMode, float blurRadius) {}

    private static Vector4f tintVector(int argb, Vector4f dest) {
        return dest.set(
                ((argb >>> 16) & 0xFF) / 255.0F,
                ((argb >>> 8) & 0xFF) / 255.0F,
                (argb & 0xFF) / 255.0F,
                ((argb >>> 24) & 0xFF) / 255.0F);
    }

    private final Vector4f scratchTint = new Vector4f();

    private Vector4f noTint() {
        return scratchTint.set(0.0F, 0.0F, 0.0F, 0.0F);
    }

}
