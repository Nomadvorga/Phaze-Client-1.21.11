package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.special.EntityGuiElementRenderState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import vorga.phazeclient.api.system.animation.FrameRepaint;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.cosmetics.CosmeticPlayerPreviewInputs;
import vorga.phazeclient.implement.cosmetics.CosmeticPlayerPreviewRenderer;
import vorga.phazeclient.implement.cosmetics.CosmeticPreviewFrame;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.cosmetics.PreviewMarker;
import vorga.phazeclient.implement.menu.MenuFrameCache;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;
import vorga.phazeclient.mixins.DrawContextStateAccessor;

import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.GAP;

/** Retains the native entity state and preview frame only for the current open page. */
final class CosmeticPlayerPreview {
    private record PreviewKey(CosmeticPlayerPreviewInputs.Content player, float pitch, boolean hidden, ItemStack heldItem) {}
    private final CosmeticPlayerPreviewInputs previewInputs = new CosmeticPlayerPreviewInputs();
    private CosmeticPreviewFrame previewFrame;
    private PlayerEntityRenderState cachedPreviewRenderState;

    void releasePlayerPreview() {
        previewInputs.clear();
        var frame = previewFrame;
        previewFrame = null;
        cachedPreviewRenderState = null;
        if (frame != null) {
            try {
                CosmeticPlayerPreviewRenderer.release(frame);
            } finally {
                frame.close();
            }
        }
    }

    void renderPreview(DrawContext context, Layout layout, CosmeticViewState ui, float alpha) {
        MenuFrameCache.island(context, live -> {
            if (!ui.open) return;
            if (CosmeticsRenderer.uploadPrewarmed(2) > 0) FrameRepaint.now();
            renderPlayerPreview(live, layout, ui, alpha);
        });
    }

    private void renderPlayerPreview(DrawContext context, Layout layout, CosmeticViewState ui, float alpha) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        Rect viewport = layout.playerViewport();
        if (player == null || (!CosmeticsState.NONE.equals(ui.previewSelection)
                && !CosmeticsState.getInstance().isAvailable(ui.previewSelection))) {
            String unavailable = CosmeticPainter.fitText(MsdfFonts.medium(), Lang.t(player == null
                    ? "cosmetics.enter_world" : "cosmetics.model_missing"), 4.8F, viewport.width() - GAP * 2.0F);
            MsdfRenderer.renderText(
                    MsdfFonts.medium(), unavailable, 4.8F, MenuStyle.withAlpha(MenuStyle.TEXT_MUTED, alpha),
                    GuiMatrix.mat4(context.getMatrices()),
                    MenuStyle.centerMsdfTextX(MsdfFonts.medium(), unavailable, 4.8F,
                            viewport.x(), viewport.width()),
                    MenuStyle.centerMsdfTextY(4.8F, viewport.y(), viewport.height()), 0.0F
            );
            return;
        }

        BatchedRectangle.flushIfBatching();
        Main.getInstance().getScissorManager().push(
                GuiMatrix.mat4(context.getMatrices()),
                viewport.x(), viewport.y(), viewport.width(), viewport.height()
        );
        try {
            renderPlayerPreviewEntity(context, player, viewport, viewport.centerX(), layout.previewBottom(),
                    layout.previewScale(), ui, alpha);
        } finally {
            BatchedRectangle.flushIfBatching();
            Main.getInstance().getScissorManager().pop();
        }
    }

    private void renderPlayerPreviewEntity(
            DrawContext context,
            ClientPlayerEntity player,
            Rect viewport,
            float centerX,
            float bottomY,
            float previewScale,
            CosmeticViewState ui,
            float alpha
    ) {
        if (previewFrame == null) previewFrame = new CosmeticPreviewFrame();
        long now = System.nanoTime();
        var playerKey = previewInputs.content(player, ui.previewSelection, ui.previewYaw, ui.hideEquippedCosmetics);
        var key = new PreviewKey(playerKey, ui.previewPitch, ui.hideEquippedCosmetics, ui.selectedPreviewItem);
        long phase = (long) (CosmeticsRenderer.previewAnimationSeconds() * 60.0);
        if (previewFrame.needsCapture(key, phase, now)) {
            cachedPreviewRenderState = captureEntityRenderState(player, cachedPreviewRenderState);
            CosmeticsRenderer.renderPreview(ui.previewSelection, alpha, ui.previewYaw, ui.hideEquippedCosmetics, false,
                    ui.selectedPreviewItem, () -> CosmeticsRenderer.applyPreviewRenderState(player, cachedPreviewRenderState));
            previewFrame.captured(key, phase, now);
        }
        var state = cachedPreviewRenderState;
        PreviewMarker marker = (PreviewMarker) (Object) state;
        marker.phaze$previewFrame(previewFrame);
        marker.phaze$previewSelection(ui.previewSelection);
        marker.phaze$hideEquipped(ui.hideEquippedCosmetics);
        marker.phaze$previewYaw(ui.previewYaw);
        marker.phaze$previewAlpha(alpha);
        var rotation = new Quaternionf().rotateZ((float) Math.PI)
                .rotateX((float) Math.toRadians(ui.previewPitch)).rotateY((float) Math.toRadians(ui.previewYaw));
        var preview = playerPreviewState(context.getMatrices(), context.scissorStack.peekLast(), state, rotation,
                viewport.x(), viewport.y(), viewport.width(), viewport.height(), centerX, bottomY, previewScale);
        if (preview != null && !CosmeticPlayerPreviewRenderer.replay(preview, MinecraftClient.getInstance().getWindow().getScaleFactor())) {
            ((DrawContextStateAccessor) (Object) context).phaze$getGuiRenderState().addSpecialElement(preview);
        }
    }

    static EntityGuiElementRenderState playerPreviewState(org.joml.Matrix3x2fc matrix, ScreenRect parent,
            EntityRenderState state, Quaternionf rotation, float x, float y, float width, float height,
            float centerX, float bottomY, float previewScale) {
        var area = new ScreenRect(Math.round(x), Math.round(y), Math.round(width), Math.round(height)).transform(matrix);
        float scale = previewScale * (float) Math.hypot(matrix.m10(), matrix.m11());
        if (scale <= 0 || area.width() <= 0 || area.height() <= 0) return null;
        var clip = parent == null ? area : parent.intersection(area);
        if (clip == null) return null;
        var bottom = matrix.transformPosition(centerX, bottomY, new org.joml.Vector2f());
        var translation = new Vector3f((bottom.x() - area.getLeft() - area.width() * .5f) / scale,
                (bottom.y() - area.getTop() - area.height() * .5f) / scale, 0);
        return new EntityGuiElementRenderState(state, translation, rotation, new Quaternionf(),
                area.getLeft(), area.getTop(), area.getRight(), area.getBottom(), scale, clip);
    }

    private static PlayerEntityRenderState captureEntityRenderState(ClientPlayerEntity player, PlayerEntityRenderState state) {
        EntityRenderManager dispatcher = MinecraftClient.getInstance().getEntityRenderDispatcher();
        // The dispatcher erases the state type, but this path only renders the client player.
        @SuppressWarnings("unchecked")
        var renderer = (EntityRenderer<? super ClientPlayerEntity, PlayerEntityRenderState>) dispatcher.getRenderer(player);
        if (state == null) state = renderer.createRenderState();
        renderer.updateRenderState(player, state, 1.0F);

        state.light = LightmapTextureManager.MAX_LIGHT_COORDINATE;
        state.shadowPieces.clear();
        state.outlineColor = EntityRenderState.NO_OUTLINE;
        return state;
    }
}
