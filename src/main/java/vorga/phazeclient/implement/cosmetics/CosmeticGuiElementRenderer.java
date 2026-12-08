package vorga.phazeclient.implement.cosmetics;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gl.ScissorState;
import net.minecraft.client.gui.render.SpecialGuiElementRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.TexturedQuadGuiElementRenderState;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.ProjectionMatrix2;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import vorga.phazeclient.api.system.hud.HudPassState;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

public final class CosmeticGuiElementRenderer
        extends SpecialGuiElementRenderer<CosmeticGuiElementState> {
    private static final int EVICT_AFTER_FRAMES = 600;
    private static final int MAX_THUMBNAILS = 64;
    // Fabric pools one renderer per submitted special element and closes unused pool
    // entries on later GUI flushes. Thumbnail ownership must outlive those temporary entries.
    private static final Map<String, Thumbnail> thumbnails = new HashMap<>();
    private static int rendererCount;
    private static long frame;
    private static long submittedFrameId = Long.MIN_VALUE;
    private static long rasterFrame = Long.MIN_VALUE;
    private static long resourceRevision = Long.MIN_VALUE;
    private static long assetRevision = Long.MIN_VALUE;
    private final ProjectionMatrix2 projection =
            new ProjectionMatrix2("PIP - phaze cosmetic", -1000.0F, 1000.0F, true);
    private boolean closed;

    public CosmeticGuiElementRenderer(VertexConsumerProvider.Immediate vertexConsumers) {
        super(vertexConsumers);
        rendererCount++;
    }

    public static boolean hasCachedThumbnail(String selection) {
        if (rendererCount == 0 || selection == null) return false;
        if (resourceRevision != CosmeticPreviewResources.revision()
                || assetRevision != CosmeticsRenderer.previewAssetRevision()) return false;
        String prefix = selection.toLowerCase(Locale.ROOT) + "@";
        for (Map.Entry<String, Thumbnail> entry : thumbnails.entrySet()) {
            if (entry.getKey().startsWith(prefix) && entry.getValue().populated) return true;
        }
        return false;
    }

    @Override
    public Class<CosmeticGuiElementState> getElementClass() {
        return CosmeticGuiElementState.class;
    }

    @Override
    public void render(CosmeticGuiElementState state, GuiRenderState guiState, int guiScale) {
        int width = (state.x2() - state.x1()) * guiScale;
        int height = (state.y2() - state.y1()) * guiScale;

        if (width <= 0 || height <= 0 || state.alpha() <= 0.001F) return;

        invalidateChangedAssets();

        if (submittedFrameId != state.frameId()) {
            submittedFrameId = state.frameId();
            frame++;
            evictStale();
        }
        String key = state.selection().toLowerCase(Locale.ROOT) + "@" + width + "x" + height;
        Thumbnail thumbnail = thumbnails.get(key);
        if (thumbnail != null && !thumbnail.populated) {
            thumbnail.close();
            thumbnails.remove(key);
            thumbnail = null;
        }
        if (thumbnail == null) {

            if (rasterFrame == frame) return;
            if (CosmeticsRenderer.thumbnailModel(state.selection()) == null) return;
            rasterFrame = frame;
            evictOverflow();
            thumbnail = new Thumbnail(width, height);
            thumbnail.selection = state.selection();
            thumbnail.asset = CosmeticsRenderer.previewAssetKey(state.selection());
            thumbnails.put(key, thumbnail);
            try {
                rasterise(state, thumbnail, width, height);
            } catch (RuntimeException | Error error) {
                thumbnails.remove(key);
                thumbnail.close();
                throw error;
            }
        }
        thumbnail.lastUsedFrame = frame;
        if (!thumbnail.populated || state.alpha() <= 0.0F) return;

        guiState.addSimpleElementToCurrentLayer(new TexturedQuadGuiElementRenderState(
                RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
                TextureSetup.of(thumbnail.colorView,
                        RenderSystem.getSamplerCache().getRepeated(FilterMode.NEAREST)),
                state.pose(), state.x1(), state.y1(), state.x2(), state.y2(),
                0.0F, 1.0F, 1.0F, 0.0F,
                premultipliedWhite(state.alpha()), state.scissorArea()));
    }

    private void rasterise(CosmeticGuiElementState state, Thumbnail thumbnail,
                           int width, int height) {
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                thumbnail.color, 0, thumbnail.depth, 1.0D);
        try (HudPassState ignored = HudPassState.capture()) {
            RenderSystem.setProjectionMatrix(projection.set(width, height), ProjectionType.ORTHOGRAPHIC);
            RenderSystem.outputColorTextureOverride = thumbnail.colorView;
            RenderSystem.outputDepthTextureOverride = thumbnail.depthView;
            rasteriseUnclipped(() -> {
                MinecraftClient.getInstance().gameRenderer.getDiffuseLighting()
                        .setShaderLights(DiffuseLighting.Type.ENTITY_IN_UI);
                MatrixStack matrices = new MatrixStack();
                matrices.translate(width / 2.0F, height / 2.0F, 0.0F);
                if (!renderModel(state, matrices, width, height)) return;
                vertexConsumers.draw();
                thumbnail.populated = true;
            });
        }
    }

    static void rasteriseUnclipped(Runnable raster) {
        ScissorState clip = RenderSystem.getScissorStateForRenderTypeDraws();
        boolean enabled = clip.isEnabled();
        int x = clip.getX(), y = clip.getY(), width = clip.getWidth(), height = clip.getHeight();
        // GuiBatch may drain special elements while the catalog's screen scissor is active.
        // RenderLayer.draw applies that box verbatim even to our small, texture-local target.
        // Clip only the final GUI quad; otherwise an incomplete raster is cached as populated.
        RenderSystem.disableScissorForRenderTypeDraws();
        try {
            raster.run();
        } finally {
            if (enabled) RenderSystem.enableScissorForRenderTypeDraws(x, y, width, height);
            else RenderSystem.disableScissorForRenderTypeDraws();
        }
    }

    @Override
    protected void render(CosmeticGuiElementState state, MatrixStack matrices) {
        renderModel(state, matrices,
                state.x2() - state.x1(), state.y2() - state.y1());
    }

    private boolean renderModel(CosmeticGuiElementState state, MatrixStack matrices,
                             float width, float height) {
        BlockbenchWingModel model = CosmeticsRenderer.thumbnailModel(state.selection());
        if (model == null) return false;

        matrices.push();
        try {
            BlockbenchWingModel.Bounds bounds = model.bounds();
            boolean frontIsXAxis = bounds.frontIsXAxis();
            float projectedWidth = frontIsXAxis ? bounds.depth() : bounds.width();
            float fit = Math.min(width * 0.84F / projectedWidth,
                    height * 0.84F / bounds.height());

            matrices.scale(fit, -fit, fit);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(frontIsXAxis ? 90.0F : 180.0F));
            String lower = state.selection().toLowerCase(Locale.ROOT);
            if (lower.contains("ally") || lower.contains("birb")) {
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(45.0F));
            } else if (lower.contains("turtle")) {
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0F));
            }
            if (CosmeticsState.isWing(state.selection())
                    && !CosmeticsState.WIMGS.equalsIgnoreCase(state.selection())
                    && !CosmeticsState.FLUFFY_WINGS.equalsIgnoreCase(state.selection())) {
                matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(180.0F));
            }
            matrices.translate(-bounds.centerX(), -bounds.centerY(), -bounds.centerZ());
            model.renderCatalog(matrices, vertexConsumers,
                    LightmapTextureManager.MAX_LIGHT_COORDINATE, null);
            return true;
        } finally {
            matrices.pop();
        }
    }

    private static int premultipliedWhite(float alpha) {
        int channel = Math.round(Math.max(0.0F, Math.min(1.0F, alpha)) * 255.0F);
        return (channel << 24) | (channel << 16) | (channel << 8) | channel;
    }

    private void evictStale() {
        if ((frame & 63L) != 0L) return;
        Iterator<Map.Entry<String, Thumbnail>> iterator = thumbnails.entrySet().iterator();
        while (iterator.hasNext()) {
            Thumbnail thumbnail = iterator.next().getValue();
            if (frame - thumbnail.lastUsedFrame < EVICT_AFTER_FRAMES) continue;
            thumbnail.close();
            iterator.remove();
        }
    }

    private void invalidateChangedAssets() {
        long nextResources = CosmeticPreviewResources.revision();
        long nextAssets = CosmeticsRenderer.previewAssetRevision();
        if (resourceRevision == nextResources && assetRevision == nextAssets) return;
        Iterator<Thumbnail> iterator = thumbnails.values().iterator();
        while (iterator.hasNext()) {
            Thumbnail thumbnail = iterator.next();
            if (resourceRevision == nextResources
                    && thumbnail.asset == CosmeticsRenderer.previewAssetKey(thumbnail.selection)) continue;
            thumbnail.close();
            iterator.remove();
        }
        resourceRevision = nextResources;
        assetRevision = nextAssets;
    }

    private void evictOverflow() {
        if (thumbnails.size() < MAX_THUMBNAILS) return;
        String oldestKey = null;
        long oldestFrame = Long.MAX_VALUE;
        for (var entry : thumbnails.entrySet()) {
            if (entry.getValue().lastUsedFrame < oldestFrame) {
                oldestFrame = entry.getValue().lastUsedFrame;
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) thumbnails.remove(oldestKey).close();
    }

    @Override
    protected String getName() {
        return "phaze cosmetic";
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (--rendererCount == 0) {
            thumbnails.values().forEach(Thumbnail::close);
            thumbnails.clear();
            frame = 0;
            submittedFrameId = rasterFrame = resourceRevision = assetRevision = Long.MIN_VALUE;
        }
        projection.close();
        super.close();
    }

    private static final class Thumbnail {
        private final GpuTexture color;
        private final GpuTextureView colorView;
        private final GpuTexture depth;
        private final GpuTextureView depthView;
        private boolean populated;
        private long lastUsedFrame;
        private String selection;
        private Object asset;

        private Thumbnail(int width, int height) {
            GpuDevice device = RenderSystem.getDevice();
            color = device.createTexture(() -> "Phaze cosmetic thumbnail", 13,
                    TextureFormat.RGBA8, width, height, 1, 1);
            colorView = device.createTextureView(color);
            depth = device.createTexture(() -> "Phaze cosmetic thumbnail depth", 9,
                    TextureFormat.DEPTH32, width, height, 1, 1);
            depthView = device.createTextureView(depth);
        }

        private void close() {
            colorView.close();
            color.close();
            depthView.close();
            depth.close();
        }
    }
}
