package vorga.phazeclient.api.system.shape.implement;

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
import net.minecraft.client.gui.screen.ChatScreen;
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
import vorga.phazeclient.api.system.hud.HudBlurBackground;
import vorga.phazeclient.api.system.hud.HudBlurPlanner;
import vorga.phazeclient.api.system.hud.HudBlurResolveKey;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.hud.MenuBlurCache;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.implement.features.modules.client.Theme;

import net.minecraft.client.gl.UniformType;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.OptionalInt;

public class Blur implements Shape {
    public static final Blur INSTANCE = new Blur();

    public static boolean hudImmediateDrawsSuppressed = false;
    private static final float HUD_GAUSSIAN_STRENGTH_MULTIPLIER = 2.5F;
    private static final float HUD_FINE_KAWASE_THRESHOLD = 8.0F;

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

    private boolean hudBatchMode = false;
    private final NametagBlurState nametags = new NametagBlurState();
    private boolean hudInputValid = false;
    private long hudInputRevision = 0L;
    private boolean useLiveHudSource;
    private final HudBlurCache hudBlurCache = new HudBlurCache();
    // Only CPU geometry is shared across captures. Resizing invalidates the entire map.
    private final IdentityHashMap<HudBlurPlanner.Group, HudGroupBounds> groupGeometry = new IdentityHashMap<>();
    private final HudBlurCadence blurCadence = new HudBlurCadence();
    private final HudBlurPlanner worldBlurPlanner = new HudBlurPlanner();
    private final HudBlurPlanner chatBlurPlanner = new HudBlurPlanner();
    private HudBlurPlanner hudBlurPlanner = worldBlurPlanner;
    private final HudKawasePasses hudPasses = new HudKawasePasses(targets);
    private boolean hudGroupsPrepared;
    private Object lastObservedScreen = null;
    private final Vector3f scratchScale = new Vector3f();
    private final Vector4f scratchRound = new Vector4f();
    private static final Vector4f ZERO_ROUND = new Vector4f();

    public void beginCachedFrame() {
        releaseLiveHudSource();
        MinecraftClient client = MinecraftClient.getInstance();
        observeScreen(client == null ? null : client.currentScreen);
        hudInputValid = false;
        hudBatchMode = true;
        hudGroupsPrepared = false;
        hudBlurPlanner.beginFrame();
    }

    private void observeScreen(Object screen) {
        if (screen == lastObservedScreen) return;
        // Only share region hints. Every transition still requires fresh world input and fresh resolves.
        boolean keepRegions = isWorldOrChat(lastObservedScreen) && isWorldOrChat(screen);
        lastObservedScreen = screen;
        BatchedHudBuffer.INSTANCE.invalidate();
        HudBlurPlanner next = screen != null && screen.getClass() == ChatScreen.class ? chatBlurPlanner : worldBlurPlanner;
        if (keepRegions) {
            invalidatePixels();
            next.seedIfEmpty(hudBlurPlanner);
            next.beginFrame();
        } else {
            invalidateSnapshots();
        }
        hudBlurPlanner = next;
    }

    private static boolean isWorldOrChat(Object screen) {
        return screen == null || screen.getClass() == ChatScreen.class;
    }

    private void invalidatePixels() {
        hudInputValid = hudGroupsPrepared = false;
        useLiveHudSource = false;
        invalidateHudKawaseCache();
        invalidateMenuBlurCache();
    }

    private void invalidateSnapshots() {
        invalidatePixels();
        groupGeometry.clear();
        worldBlurPlanner.reset();
        chatBlurPlanner.reset();
    }

    public void captureBaseFrameForBlur(boolean allowReuse) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return;
        }

        ensureTargets(client);
        if (!hudInputValid) captureHudInput(client, allowReuse);
    }

    public void endCachedFrame() {
        releaseLiveHudSource();
        hudBatchMode = false;
        hudBlurPlanner.endFrame();
    }

    private void releaseLiveHudSource() {
        if (useLiveHudSource) useLiveHudSource = hudInputValid = false;
    }

    public void cleanup() {
        RenderSystem.assertOnRenderThread();
        Throwable failure = null;
        try {
            vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
        } catch (RuntimeException | Error problem) {
            failure = problem;
        }
        List<Framebuffer> released = targets.detach();

        List<GpuBuffer> buffers = new ArrayList<>();
        java.util.Collections.addAll(buffers, compositeUbo, dualKawaseUbo);
        hudPasses.detachBuffers(buffers);

        compositeUbo = dualKawaseUbo = null;

        hudBatchMode = false;
        nametags.reset();
        hudInputRevision = 0L;
        invalidateSnapshots();
        hudBlurPlanner = worldBlurPlanner;
        lastObservedScreen = null;

        failure = BlurFramebuffers.delete(released, failure);

        for (GpuBuffer buffer : buffers) {
            if (buffer == null) continue;
            try { buffer.close(); }
            catch (RuntimeException | Error problem) {
                if (failure == null) failure = problem;
                else if (failure != problem) failure.addSuppressed(problem);
            }
        }
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException exception) throw exception;
    }

    @Override
    public void render(ShapeProperties shape) {
        render(shape, false, false, 0, 0, 0);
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
        render(shape, true, false, 0, 0, 0);
    }

    /** Returns true when the queued blur also owns the fill and border. Otherwise the caller draws both. */
    public boolean renderCachedPanel(ShapeProperties shape, int fillColor, int borderColor, float borderThickness) {
        return !hudImmediateDrawsSuppressed && render(shape, true, true, fillColor, borderColor, borderThickness);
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

        if (nametags.prepared(framebufferWidth, framebufferHeight)) return;
        long now = System.nanoTime();
        if (nametags.needsCapture(framebufferWidth, framebufferHeight, now)) {
            captureFramebufferInput(client, targets.nametagInput);
            nametags.captured(framebufferWidth, framebufferHeight, now);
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
        MinecraftClient client = enabled ? MinecraftClient.getInstance() : null;
        nametags.begin(client == null ? null : client.player);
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
            renderPreparedShape(client, shape, true, batchState, false, 0, 0, 0);
        }
    }

    private boolean render(ShapeProperties shape, boolean cacheFrame, boolean panel,
                           int fillColor, int borderColor, float borderThickness) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null || client.getFramebuffer() == null) {
            return false;
        }

        vorga.phazeclient.api.system.shape.batched.BatchedRectangle.flushIfBatching();

        if (!prepareFramebuffers(client, cacheFrame, true)) {
            return false;
        }

        return renderPreparedShape(client, shape, cacheFrame, null, panel, fillColor, borderColor, borderThickness);
    }

    private boolean renderPreparedShape(MinecraftClient client, ShapeProperties shape, boolean useHudCache,
                                        PreparedBlurState batchState, boolean panel,
                                        int fillColor, int borderColor, float borderThickness) {
        PreparedBlurState preparedState = batchState != null ? batchState : resolvePreparedBlurState(client, shape, useHudCache);
        if (preparedState == null) return false;

        float scale = (float) client.getWindow().getScaleFactor();
        float alpha = vorga.phazeclient.api.system.draw.PhazeAlpha.get();
        Vector3f size = GuiMatrix.getScale(shape.getMatrix(), scratchScale).mul(scale);
        Vector4f round = scratchRound.set(shape.getRound()).mul(size.y);
        float softness = Math.max(0.001F, shape.getSoftness());
        float width = shape.getWidth() * size.x;
        float height = shape.getHeight() * size.y;
        float padX = Math.max(0.5F, softness * size.x * 0.5F);
        float padY = Math.max(0.5F, softness * size.y * 0.5F);
        float localPadX = padX / Math.max(0.001F, size.x);
        float localPadY = padY / Math.max(0.001F, size.y);
        int color = ColorUtil.multAlpha(shape.getColor().x, alpha);

        var context = GuiBatch.currentContext();
        if (useHudCache && hudBatchMode && context != null && (panel || HudCapture.isActive())) {
            Framebuffer target = client.getFramebuffer();
            HudBlurBackground.draw(context, shape.getMatrix(), context.scissorStack.peekLast(),
                    shape.getX(), shape.getY(), shape.getWidth(), shape.getHeight(), color, round,
                    width, height, softness, preparedState.blurRadius(), preparedState.blurMode(),
                    padX, padY, localPadX, localPadY, preparedState.sourceTexture(), hudSource().getColorAttachmentView(),
                    target.textureWidth, target.textureHeight, ColorUtil.multAlpha(fillColor, alpha),
                    ColorUtil.multAlpha(borderColor, alpha), Math.max(0, borderThickness) * size.y);
            return true;
        }

        Matrix4f matrix4f = GuiMatrix.mat4(shape.getMatrix());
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
        return false;
    }

    private PreparedBlurState resolvePreparedBlurState(MinecraftClient client, ShapeProperties shape, boolean useHudCache) {
        BlurRegion visible = computeHudGaussianRegion(client, shape, 0.0F);
        if (visible == null) return null;
        Theme theme = Theme.getInstance();
        int mode = theme.getHudBlurMode();
        float radius = Math.max(0.0F, shape.getQuality()) * theme.getHudBlurRadiusMultiplier();
        if (useHudCache && mode == 2 && radius > 0 && hudInputValid) {
            PreparedBlurState prepared = resolveHudFilter(radius, visible);
            if (prepared != null) return prepared;
        }
        Framebuffer source = useHudCache ? hudSource() : targets.immediateInput;
        return source == null ? null : new PreparedBlurState(source.getColorAttachmentView(), mode, radius);
    }

    private PreparedBlurState resolveHudFilter(float radius, BlurRegion visible) {
        // The pass plan already expands each source footprint for every tap, including bilinear reads.
        float requested = radius * HUD_GAUSSIAN_STRENGTH_MULTIPLIER;
        blurCadence.observe(requested);
        float strength = Math.min(requested, 24.0F);
        hudBlurPlanner.remember(strength, plannerRect(visible));
        if (strength <= HUD_FINE_KAWASE_THRESHOLD) {
            return new PreparedBlurState(hudSource().getColorAttachmentView(), 4, strength);
        }
        prepareHudBlurGroups();
        Framebuffer prepared = applyOptimizedHudKawaseBlur(strength, visible);
        if (prepared == null) return null;
        return new PreparedBlurState(prepared.getColorAttachmentView(), strength < 12.0F ? 5 : 0,
                strength < 12.0F ? strength : 0.0F);
    }

    private PreparedBlurState resolvePreparedBatchBlurState(MinecraftClient client, List<ShapeProperties> shapes) {
        if (client == null || shapes == null || shapes.isEmpty() || !hudInputValid) {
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
            } else if (sharedRadius != radius) {
                return null;
            }
            BlurRegion region = computeHudGaussianRegion(client, shape, 0.0F);
            if (region != null) {
                union = union == null ? region : unionBlurRegions(union, region);
                regionArea += (long) region.width * region.height;
            }
        }
        if (sharedRadius <= 0.0f || union == null) {
            return null;
        }
        if ((long) union.width * union.height > regionArea) return null;

        return resolveHudFilter(sharedRadius, union);
    }

    private boolean prepareFramebuffers(MinecraftClient client, boolean cacheFrame, boolean refreshNonCachedInput) {
        ensureTargets(client);
        if (cacheFrame) {
            if (useLiveHudSource && !BatchedHudBuffer.INSTANCE.isCaptureActive()) releaseLiveHudSource();
            if (!hudInputValid) captureHudInput(client, false);
        } else if (refreshNonCachedInput) {
            captureFramebufferInput(client, targets.immediateInput);
        }
        return true;
    }

    private void ensureTargets(MinecraftClient client) {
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
            nametags.invalidateCapture();
            targets.resize(framebufferWidth, framebufferHeight);
        }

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

    private void captureHudInput(MinecraftClient client, boolean allowReuse) {
        GuiBatch.flush();
        hudInputValid = false;
        hudGroupsPrepared = false;
        // During a full batched redraw the main attachment is read-only until HudCapture flushes.
        // Direct rendering writes to the main attachment and needs an owned snapshot.
        BatchedHudBuffer batch = BatchedHudBuffer.INSTANCE;
        Framebuffer main = batch.getRealMainFramebuffer();
        useLiveHudSource = hudBatchMode && batch.isCaptureActive()
                && main != null && main.getColorAttachmentView() != null && !main.getColorAttachmentView().isClosed()
                && main.textureWidth == targets.input.textureWidth && main.textureHeight == targets.input.textureHeight
                && client.getFramebuffer() == batch.getActiveCaptureFramebuffer()
                && main.getColorAttachment() != client.getFramebuffer().getColorAttachment()
                && RenderSystem.outputColorTextureOverride == client.getFramebuffer().getColorAttachmentView();
        if (!useLiveHudSource) captureFramebufferInput(client, targets.input);
        hudInputValid = true;
        hudInputRevision++;
        if (allowReuse && useLiveHudSource && isWorldOrChat(client.currentScreen) && client.world != null) {
            var camera = client.gameRenderer.getCamera();
            var pos = camera.getCameraPos();
            hudBlurCache.advance(hudInputRevision, blurCadence.begin(System.nanoTime(),
                    camera.getYaw(), camera.getPitch(), pos.x, pos.y, pos.z));
        } else {
            invalidateHudKawaseCache();
        }
    }

    private Framebuffer hudSource() {
        return useLiveHudSource ? BatchedHudBuffer.INSTANCE.getRealMainFramebuffer() : targets.input;
    }

    private void captureFramebufferInput(MinecraftClient client, Framebuffer target) {
        Framebuffer framebuffer = HudCapture.isActive()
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
        if (targets.hudHalfInput == null || targets.quarterA == null || targets.quarterB == null || region == null) {
            return null;
        }
        float radius = MathHelper.clamp(blurRadius, 0.0f, 24.0f);
        int ready = hudBlurCache.preparedSlot(2, radius, region, hudInputRevision);
        if (ready >= 0) return targets.acquireHudBlurSlot(ready);
        BlurRegion write = hudWriteRegion(region);
        int index = hudBlurCache.selectWrite(write, hudInputRevision);
        Framebuffer target = targets.acquireHudBlurSlot(index);
        if (hudBlurCache.discardOverlapping(index, write, 1)) GuiBatch.flush();
        hudPasses.run(hudSource(), target, radius, List.of(plannerRect(region)));
        hudBlurCache.remember(index, 2, radius, region, write);
        return target;
    }

    private void prepareHudBlurGroups() {
        if (hudGroupsPrepared) return;
        hudGroupsPrepared = true;
        for (HudBlurPlanner.Group group : hudBlurPlanner.groups()) {
            if (group.regions().size() <= 1 || hudBlurCache.retained(group.radius())) continue;
            HudGroupBounds bounds = groupBounds(group);
            int index = hudBlurCache.selectWrite(bounds.union, hudInputRevision);
            Framebuffer target = targets.acquireHudBlurSlot(index);
            if (hudBlurCache.discardOverlapping(index, bounds.union, bounds.regions.length)) GuiBatch.flush();
            hudPasses.run(hudSource(), target, group.radius(), group.regions());
            for (int i = 0; i < bounds.regions.length; i++) {
                hudBlurCache.remember(index, 2, group.radius(), bounds.regions[i], bounds.writes[i]);
            }
        }
    }

    private record HudGroupBounds(BlurRegion[] regions, BlurRegion[] writes, BlurRegion union) {}

    private HudGroupBounds groupBounds(HudBlurPlanner.Group group) {
        HudGroupBounds cached = groupGeometry.get(group);
        if (cached != null) return cached;
        BlurRegion[] regions = new BlurRegion[group.regions().size()];
        BlurRegion[] writes = new BlurRegion[regions.length];
        BlurRegion union = null;
        for (int i = 0; i < regions.length; i++) {
            regions[i] = blurRegion(group.regions().get(i));
            writes[i] = hudWriteRegion(regions[i]);
            union = union == null ? writes[i] : unionBlurRegions(union, writes[i]);
        }
        HudGroupBounds bounds = new HudGroupBounds(regions, writes, union);
        if (groupGeometry.size() >= HudBlurPlanner.MAX_REQUESTS) groupGeometry.clear();
        groupGeometry.put(group, bounds);
        return bounds;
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
        hudGroupsPrepared = false;
    }

    private void invalidateHudKawaseCache() {
        hudBlurCache.invalidate();
        blurCadence.reset();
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

            GpuTextureView previousView = blurMode == 5 ? hudSource().getColorAttachmentView()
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
        if (nametags.speedPrepared()) return nametags.speed();
        var pos = client.player.getEntityPos();
        return nametags.sample(pos.x, pos.y, pos.z, System.nanoTime());
    }

    private BlurRegion computeHudGaussianRegion(MinecraftClient client, ShapeProperties shape, float blurRadius) {
        if (client == null || client.getWindow() == null || shape == null || shape.getMatrix() == null) {
            return null;
        }

        float scale = (float) client.getWindow().getScaleFactor();
        var matrix = shape.getMatrix();
        float softness = Math.max(0.001F, shape.getSoftness());
        float cx = shape.getX() + shape.getWidth() * 0.5F;
        float cy = shape.getY() + shape.getHeight() * 0.5F;
        float x = (matrix.m00() * cx + matrix.m10() * cy + matrix.m20()) * scale;
        float y = (matrix.m01() * cx + matrix.m11() * cy + matrix.m21()) * scale;
        float w = (shape.getWidth() + softness) * scale * 0.5F;
        float h = (shape.getHeight() + softness) * scale * 0.5F;
        float extentX = Math.abs(matrix.m00()) * w + Math.abs(matrix.m10()) * h;
        float extentY = Math.abs(matrix.m01()) * w + Math.abs(matrix.m11()) * h;
        int margin = Math.max(2, MathHelper.ceil(blurRadius) + 2);

        int framebufferWidth = Math.max(1, client.getWindow().getFramebufferWidth());
        int framebufferHeight = Math.max(1, client.getWindow().getFramebufferHeight());
        int left = MathHelper.clamp(MathHelper.floor(x - extentX) - margin, 0, framebufferWidth);
        int top = MathHelper.clamp(MathHelper.floor(y - extentY) - margin, 0, framebufferHeight);
        int right = MathHelper.clamp(MathHelper.ceil(x + extentX) + margin, 0, framebufferWidth);
        int bottom = MathHelper.clamp(MathHelper.ceil(y + extentY) + margin, 0, framebufferHeight);

        if (right <= left || bottom <= top) {
            return null;
        }

        return new BlurRegion(left, framebufferHeight - bottom, right - left, bottom - top);
    }

    record BlurRegion(int x, int y, int width, int height) {
        boolean contains(BlurRegion other) {
            return other.x >= x && other.y >= y
                    && other.x + other.width <= x + width && other.y + other.height <= y + height;
        }
        boolean intersects(BlurRegion other) {
            return x < other.x + other.width && other.x < x + width
                    && y < other.y + other.height && other.y < y + height;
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
