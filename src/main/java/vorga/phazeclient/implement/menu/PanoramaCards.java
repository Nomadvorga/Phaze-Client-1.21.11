package vorga.phazeclient.implement.menu;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.Window;
import net.minecraft.util.Identifier;
import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.batched.GuiClipState;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.api.system.shape.implement.Rectangle;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.render.Render2DUtil;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingLabel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static vorga.phazeclient.implement.menu.MainMenuPaint.*;
import static vorga.phazeclient.implement.menu.ThemeLayout.*;

/** The list, clipping and hit targets below belong to the same painted frame. */
final class PanoramaCards {
    private final Rectangle rectangle;
    private float themeUiSmoothing;
    private final Vector3f scissorMin = new Vector3f();
    private final Vector3f scissorMax = new Vector3f();
    private float themeSelectorCardScrollOffset = 0.0F;
    private float themeSelectorCardScrollTarget = 0.0F;
    private float themeSelectorCardMaxScroll = 0.0F;
    private static final class CardState {
        float hover, deleteHover, progress;
        final SettingLabel name;

        CardState(SettingLabel.Clip clip) {
            name = new SettingLabel().clip(clip);
        }
    }

    private final Map<String, CardState> states = new HashMap<>();
    private DrawContext themeCardClipContext;
    private final PanoramaGrid panoramaGrid = new PanoramaGrid();
    private List<MenuUiSettings.PanoramaDescriptor> shownPresets = List.of();
    private final SettingLabel.Clip themeCardNameClip = new SettingLabel.Clip() {
        @Override
        public void push(Matrix4f matrix, float x, float y, float width, float height) {
            if (themeCardClipContext == null) return;
            float left = Math.max(x, panoramaGrid.left());
            float top = Math.max(y, panoramaGrid.top());
            float right = Math.min(x + width, panoramaGrid.right());
            float bottom = Math.min(y + height, panoramaGrid.bottom());
            enableOverlayScissor(themeCardClipContext, left, top, Math.max(0.0F, right - left), Math.max(0.0F, bottom - top));
        }

        @Override
        public void pop() {
            if (themeCardClipContext == null) return;
            enableCardScissor(themeCardClipContext);
        }
    };

    PanoramaCards(Rectangle rectangle) {
        this.rectangle = rectangle;
    }

    void invalidate() {
        shownPresets = List.of();
    }

    void resetScroll() {
        themeSelectorCardScrollOffset = 0.0F;
        themeSelectorCardScrollTarget = 0.0F;
        themeSelectorCardMaxScroll = 0.0F;
        shownPresets = List.of();
    }

    void reset() {
        resetScroll();
        states.clear();
    }

    void imported() {
        invalidate();
        states.clear();
        themeSelectorCardScrollTarget = Float.MAX_VALUE;
    }

    void click(float mouseX, float mouseY) {
        int index = panoramaGrid.indexAt(mouseX, mouseY);
        if (index >= 0 && index < shownPresets.size()) {
            MenuUiSettings.PanoramaDescriptor preset = shownPresets.get(index);
            if (preset.isCustom() && panoramaGrid.onDelete(index, mouseX, mouseY)) {
                deleteThemeSelectorCustomPreset(preset);
                return;
            }
            if (preset.isRemote()) {
                MenuPanoramaRegistry.activateRemotePanorama(preset.getId());
                return;
            }
            MenuUiSettings.getInstance().setSelectedPanoramaPreset(preset);
        }
    }

    private void deleteThemeSelectorCustomPreset(MenuUiSettings.PanoramaDescriptor preset) {
        if (preset == null || !preset.isCustom()) {
            return;
        }
        boolean wasSelected = MenuUiSettings.getInstance().getSelectedPanoramaPresetId().equalsIgnoreCase(preset.getId());
        shownPresets = List.of();
        if (MenuPanoramaRegistry.deleteDisplayedPanorama(preset)) {
            states.remove(preset.getId());
            if (wasSelected) {
                MenuUiSettings.getInstance().setSelectedPanoramaPreset(MenuUiSettings.PanoramaPreset.VANILLA);
            }
            themeSelectorCardScrollTarget = Math.max(0.0F, Math.min(themeSelectorCardMaxScroll, themeSelectorCardScrollTarget));
        }
    }

    void scroll(ThemeSelectorLayout layout, float x, float y, double verticalAmount) {
        if (shownPresets.isEmpty() || !panoramaGrid.contains(x, y)) return;
        if (themeSelectorCardMaxScroll <= 0.0F || verticalAmount == 0.0D) {
            return;
        }
        float step = layout.cardTotalHeight * 0.70F;
        themeSelectorCardScrollTarget -= (float) verticalAmount * step;
        if (themeSelectorCardScrollTarget < 0.0F) {
            themeSelectorCardScrollTarget = 0.0F;
        }
        if (themeSelectorCardScrollTarget > themeSelectorCardMaxScroll) {
            themeSelectorCardScrollTarget = themeSelectorCardMaxScroll;
        }
    }

    private float animateThemeUiValue(float current, float target) {
        return animate(current, target, themeUiSmoothing);
    }

    private void enableCardScissor(DrawContext context) {
        enableOverlayScissor(context, panoramaGrid.left(), panoramaGrid.top(),
                panoramaGrid.right() - panoramaGrid.left(), panoramaGrid.bottom() - panoramaGrid.top());
    }

    void render(DrawContext context, ThemeSelectorLayout layout, List<MenuUiSettings.PanoramaDescriptor> presets, float mouseX, float mouseY, boolean interactive, float alpha, float smoothing) {
        themeUiSmoothing = smoothing;
        shownPresets = presets;
        if (presets.isEmpty()) {
            themeSelectorCardMaxScroll = 0.0F;
            themeSelectorCardScrollTarget = 0.0F;
            themeSelectorCardScrollOffset = 0.0F;
            float textSize = 9.2F * layout.scale;
            String text = Lang.translate("No panoramas found");
            MsdfRenderer.renderText(
                    MsdfFonts.medium(),
                    text,
                    textSize,
                    scaleColorAlpha(0xFF9099AD, alpha),
                    GuiMatrix.mat4(context.getMatrices()),
                    textXForInkCenter(MsdfFonts.medium(), text, textSize, layout.panelX + layout.panelW / 2.0F),
                    textYForCapCenter(textSize, layout.cardsViewportY + layout.cardsViewportH / 2.0F),
                    0.0F
            );
            return;
        }

        int rowCount = PanoramaGrid.rows(presets.size());
        float rowStep = layout.cardTotalHeight + layout.cardsGap;
        float contentHeight = (rowCount - 1) * rowStep + layout.cardContentHeight;
        themeSelectorCardMaxScroll = Math.max(0.0F, contentHeight - layout.cardsViewportH);
        themeSelectorCardScrollTarget = Math.max(0.0F, Math.min(themeSelectorCardMaxScroll, themeSelectorCardScrollTarget));
        themeSelectorCardScrollOffset = Math.min(themeSelectorCardMaxScroll,
                animateThemeUiValue(themeSelectorCardScrollOffset, themeSelectorCardScrollTarget));
        panoramaGrid.update(layout.panelX, layout.panelW, layout.cardsViewportY, layout.cardsViewportH, layout.scale,
                layout.cardPreviewW, layout.cardTotalHeight, layout.cardsGap, presets.size(), themeSelectorCardScrollOffset);
        interactive &= panoramaGrid.contains(mouseX, mouseY);
        int hoverIndex = interactive ? panoramaGrid.indexAt(mouseX, mouseY) : -1;
        if (hoverIndex >= 0) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        enableCardScissor(context);
        themeCardClipContext = context;
        try {
            for (int row = 0; row < rowCount; row++) {
                float rowY = panoramaGrid.rowY(row);
                if (rowY + layout.cardTotalHeight <= panoramaGrid.top()) continue;
                if (rowY >= panoramaGrid.bottom()) break;
                int start = row * PanoramaGrid.COLUMNS;
                int end = Math.min(start + PanoramaGrid.COLUMNS, presets.size());
                for (int index = start; index < end; index++) {
                    boolean hovered = index == hoverIndex;
                    renderThemePreviewCard(context, layout, presets.get(index), panoramaGrid.cardX(index), rowY,
                            interactive, hovered, hovered && panoramaGrid.onDelete(index, mouseX, mouseY), alpha);
                }
            }
        } finally {
            themeCardClipContext = null;
            disableOverlayScissor();
        }
        renderThemePreviewScrollbar(context, layout, contentHeight, alpha);
    }

    private void renderThemePreviewCard(DrawContext context, ThemeSelectorLayout layout, MenuUiSettings.PanoramaDescriptor preset,
                                        float cardX, float cardY, boolean interactive, boolean hovered, boolean deleteHovered, float alpha) {
        float cardW = layout.cardPreviewW;
        float previewX = cardX;
        float previewY = cardY;
        float previewW = cardW;
        float previewH = layout.cardPreviewH;

        boolean selected = MenuUiSettings.getInstance().getSelectedPanoramaPresetId().equalsIgnoreCase(preset.getId());
        CardState state = states.get(preset.getId());
        if (state == null) {
            state = new CardState(themeCardNameClip);
            states.put(preset.getId(), state);
        }
        float hoverAnim = interactive
                ? animateThemeUiValue(state.hover, hovered ? 1.0F : 0.0F)
                : 0.0F;
        state.hover = hoverAnim;

        int previewOutline = selected
                ? lerpArgb(0xFF165A41, 0xFF2DB37F, hoverAnim)
                : lerpArgb(0xFF242A37, 0xFF5C6A85, hoverAnim);
        renderPanoramaPresetPreview(context, preset, previewX, previewY, previewW, previewOutline, alpha);

        if (preset.isRemote()) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), previewX, previewY, previewW, previewH)
                    .round(menuRadius(7.0F))
                    .softness(1.0F)
                    .color(scaleColorAlpha(preset.isDownloading() ? 0x3A000000 : 0x64000000, alpha))
                    .build());

            float progress = animateThemeUiValue(
                    state.progress,
                    preset.isDownloading() ? preset.downloadProgress() : 0.0F
            );
            state.progress = progress;
            if (preset.isDownloading()) {
                float inset = 8.0F * layout.scale;
                float barH = 3.0F * layout.scale;
                float barX = previewX + inset;
                float barY = previewY + previewH - inset - barH;
                float barW = previewW - inset * 2.0F;
                rectangle.render(ShapeProperties.create(context.getMatrices(), barX, barY, barW, barH)
                        .round(barH / 2.0F)
                        .softness(1.0F)
                        .color(scaleColorAlpha(0x7A071017, alpha))
                        .build());
                rectangle.render(ShapeProperties.create(context.getMatrices(), barX, barY, Math.max(1.0F, barW * progress), barH)
                        .round(barH / 2.0F)
                        .softness(1.0F)
                        .color(scaleColorAlpha(0xFF28D778, alpha))
                        .build());
                String percent = Math.round(progress * 100.0F) + "%";
                float textSize = 7.0F * layout.scale;
                MsdfRenderer.renderText(MsdfFonts.bold(), percent, textSize, scaleColorAlpha(0xFFFFFFFF, alpha),
                        GuiMatrix.mat4(context.getMatrices()),
                        textXForInkRight(MsdfFonts.bold(), percent, textSize, previewX + previewW - inset),
                        previewY + inset, 0.0F);
            } else {
                float iconSize = Math.min(previewW, previewH) * 0.42F;
                renderIconInkCentered(context, ICON_DOWNLOAD, previewX + previewW / 2.0F, previewY + previewH / 2.0F,
                        iconSize, scaleColorAlpha(0xFFF2FAF5, alpha));
            }
        }

        int previewHoverAlpha = Math.round(hoverAnim * 28.0F * alpha);
        if (previewHoverAlpha > 0) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), previewX, previewY, previewW, previewH)
                    .round(menuRadius(7.0F))
                    .softness(1.0F)
                    .color((previewHoverAlpha << 24) | 0xFFFFFF)
                    .build());
        }
        rectangle.render(ShapeProperties.create(context.getMatrices(), previewX, previewY, previewW, previewH)
                .round(menuRadius(7.0F))
                .softness(1.0F)
                .thickness(1.3F)
                .outlineColor(scaleColorAlpha(previewOutline, alpha))
                .color(0x00000000)
                .build());

        if (preset.isCustom()) {
            ThemeCardDeleteBadgeLayout customBadgeLayout = getThemeCardDeleteBadgeLayout(layout, previewX, previewY);
            float deleteHoverAnim = interactive
                    ? animateThemeUiValue(state.deleteHover, deleteHovered ? 1.0F : 0.0F)
                    : 0.0F;
            state.deleteHover = deleteHoverAnim;
            rectangle.render(ShapeProperties.create(context.getMatrices(), customBadgeLayout.badgeX, customBadgeLayout.badgeY, customBadgeLayout.badgeW, customBadgeLayout.badgeH)
                    .round(customBadgeLayout.cornerRound)
                    .softness(1.0F)
                    .thickness(1.0F)
                    .outlineColor(scaleColorAlpha(lerpArgb(0xFF2D5A49, 0xFF4B8D72, hoverAnim), alpha))
                    .color(scaleColorAlpha(lerpArgb(0xB9132B22, 0xD61B3A2D, hoverAnim), alpha))
                    .build());
            MsdfRenderer.renderText(
                    MsdfFonts.bold(),
                    "ZIP",
                    customBadgeLayout.badgeTextSize,
                    scaleColorAlpha(0xFFF2FAF5, alpha),
                    GuiMatrix.mat4(context.getMatrices()),
                    textXForInkCenter(MsdfFonts.bold(), "ZIP", customBadgeLayout.badgeTextSize,
                            customBadgeLayout.badgeX + customBadgeLayout.badgeW / 2.0F),
                    textYForCapCenter(customBadgeLayout.badgeTextSize, customBadgeLayout.badgeY + customBadgeLayout.badgeH / 2.0F),
                    0.0F
            );

            rectangle.render(ShapeProperties.create(context.getMatrices(), customBadgeLayout.deleteX, customBadgeLayout.deleteY, customBadgeLayout.deleteSize, customBadgeLayout.deleteSize)
                    .round(customBadgeLayout.cornerRound)
                    .softness(1.0F)
                    .thickness(1.0F)
                    .outlineColor(scaleColorAlpha(lerpArgb(0xFF6C242B, 0xFFB1404D, deleteHoverAnim), alpha))
                    .color(scaleColorAlpha(lerpArgb(0xB92A0D14, 0xE5411C28, deleteHoverAnim), alpha))
                    .build());
            float deleteIconSize = 7.4F * layout.scale;
            renderIconInkCentered(
                    context,
                    ICON_CROSS,
                    customBadgeLayout.deleteX + customBadgeLayout.deleteSize / 2.0F,
                    customBadgeLayout.deleteY + customBadgeLayout.deleteSize / 2.0F,
                    deleteIconSize,
                    scaleColorAlpha(lerpArgb(0xFFE8A9B0, 0xFFFFD6D9, deleteHoverAnim), alpha),
                    0.16F,
                    0.38F
            );
        }

        float nameTextSize = THEME_CARD_NAME_SIZE * layout.scale;
        float nameY = previewY + previewH + THEME_CARD_NAME_OFFSET * layout.scale;
        String name = preset.displayName();
        float badgeOuterSize = THEME_CARD_BADGE_SIZE * layout.scale;
        float badgeInnerSize = 7.0F * layout.scale;
        float badgeX = previewX + previewW - badgeOuterSize;
        float badgeY = nameY + (capHeight(nameTextSize) - badgeOuterSize) / 2.0F;

        SettingLabel nameLabel = state.name;
        nameLabel.updateHover(hovered);
        nameLabel.renderMsdf(
                context.getMatrices(),
                name,
                nameTextSize,
                textXForInkLeft(MsdfFonts.bold(), name, nameTextSize, previewX),
                nameY,
                badgeX - 3.0F * layout.scale,
                nameY - nameTextSize * 0.3F,
                nameTextSize * 1.4F,
                scaleColorAlpha(0xFFF5F7FD, alpha)
        );

        rectangle.render(ShapeProperties.create(context.getMatrices(), badgeX, badgeY, badgeOuterSize, badgeOuterSize)
                .round(badgeOuterSize / 2.0F)
                .softness(1.0F)
                .color(scaleColorAlpha(selected ? 0xFF133926 : 0xFF2A3140, alpha))
                .build());
        float badgeInnerOffset = (badgeOuterSize - badgeInnerSize) / 2.0F;
        rectangle.render(ShapeProperties.create(context.getMatrices(), badgeX + badgeInnerOffset, badgeY + badgeInnerOffset, badgeInnerSize, badgeInnerSize)
                .round(badgeInnerSize / 2.0F)
                .softness(1.0F)
                .color(scaleColorAlpha(selected ? 0xFF25E163 : 0xFF7F8798, alpha))
                .build());
    }

    private ThemeCardDeleteBadgeLayout getThemeCardDeleteBadgeLayout(ThemeSelectorLayout layout, float previewX, float previewY) {
        float badgeTextSize = 6.5F * layout.scale;
        float badgePaddingX = 5.0F * layout.scale;
        float badgeW = MsdfFonts.bold().getWidth("ZIP", badgeTextSize) + badgePaddingX * 2.0F;
        float deleteSize = panoramaGrid.deleteSize();
        float badgeH = deleteSize;
        float gap = 3.0F * layout.scale;
        float cornerRound = 3.3F * layout.scale;
        float badgeY = panoramaGrid.deleteY(previewY);
        float deleteX = panoramaGrid.deleteX(previewX);
        float badgeX = deleteX - gap - badgeW;
        return new ThemeCardDeleteBadgeLayout(badgeTextSize, badgeW, badgeH, badgeX, badgeY, deleteSize, deleteX, badgeY, cornerRound);
    }

    private void renderPanoramaPresetPreview(DrawContext context, MenuUiSettings.PanoramaDescriptor preset, float x, float y, float size, int rimColor, float alpha) {
        Identifier preview = preset.previewTexture();
        if (!preset.hasPreviewTexture()) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), x, y, Math.max(1.0F, size), Math.max(1.0F, size))
                    .round(menuRadius(7.0F))
                    .softness(1.0F)
                    .color(scaleColorAlpha(0xFF18202B, alpha))
                    .build());
            return;
        }
        int textureSize = preset.previewTextureSize();
        int cropInset = preset.previewCropInset();
        int cropSize = preset.previewCropSize();
        Render2DUtil.drawTexture(
                context,
                preview,
                x,
                y,
                Math.max(1.0F, size),
                menuRadius(7.0F),
                cropInset,
                cropSize,
                textureSize,
                scaleColorAlpha(rimColor, alpha),
                scaleColorAlpha(0xFFFFFFFF, alpha)
        );
    }

    private void renderThemePreviewScrollbar(DrawContext context, ThemeSelectorLayout layout, float contentHeight, float alpha) {
        if (themeSelectorCardMaxScroll <= 0.0F || contentHeight <= 0.0F) {
            return;
        }

        float trackW = 3.0F * layout.scale;
        float trackX = layout.contentRight + (layout.gap - trackW) / 2.0F;
        float trackY = layout.cardsViewportY;
        float trackH = layout.cardsViewportH;
        float thumbH = Math.max(18.0F * layout.scale, trackH * (trackH / contentHeight));
        float thumbTravel = Math.max(0.0F, trackH - thumbH);
        float thumbY = trackY + thumbTravel * (themeSelectorCardMaxScroll <= 0.0F ? 0.0F : (themeSelectorCardScrollOffset / themeSelectorCardMaxScroll));

        rectangle.render(ShapeProperties.create(context.getMatrices(), trackX, trackY, trackW, trackH)
                .round(trackW / 2.0F)
                .softness(1.0F)
                .color(scaleColorAlpha(0x1FFFFFFF, alpha))
                .build());
        rectangle.render(ShapeProperties.create(context.getMatrices(), trackX, thumbY, trackW, thumbH)
                .round(trackW / 2.0F)
                .softness(1.0F)
                .color(scaleColorAlpha(0x66C8D3E8, alpha))
                .build());
    }

    private void enableOverlayScissor(DrawContext context, float x, float y, float width, float height) {
        GuiBatch.flush();
        BatchedRectangle.flushIfBatching();
        Matrix4f matrix = GuiMatrix.mat4(context.getMatrices());
        matrix.transformPosition(x, y, 0.0F, scissorMin);
        matrix.transformPosition(x + width, y + height, 0.0F, scissorMax);
        Window window = MinecraftClient.getInstance().getWindow();
        double scaleFactor = window.getScaleFactor();
        int left = (int) Math.round(Math.min(scissorMin.x, scissorMax.x) * scaleFactor);
        int right = (int) Math.round(Math.max(scissorMin.x, scissorMax.x) * scaleFactor);
        int top = (int) Math.round(Math.min(scissorMin.y, scissorMax.y) * scaleFactor);
        int bottom = (int) Math.round(Math.max(scissorMin.y, scissorMax.y) * scaleFactor);
        int scissorX = left;
        int scissorY = window.getFramebufferHeight() - bottom;
        int scissorW = Math.max(0, right - left);
        int scissorH = Math.max(0, bottom - top);
        GuiClipState.onBox(scissorX, scissorY, scissorW, scissorH);
        RenderSystem.enableScissorForRenderTypeDraws(scissorX, scissorY, scissorW, scissorH);
    }

    private static void disableOverlayScissor() {
        GuiBatch.flush();
        BatchedRectangle.flushIfBatching();
        GuiClipState.onDisable();
        RenderSystem.disableScissorForRenderTypeDraws();
    }

    private static class ThemeCardDeleteBadgeLayout {
        private final float badgeTextSize;
        private final float badgeW;
        private final float badgeH;
        private final float badgeX;
        private final float badgeY;
        private final float deleteSize;
        private final float deleteX;
        private final float deleteY;
        private final float cornerRound;

        private ThemeCardDeleteBadgeLayout(
                float badgeTextSize,
                float badgeW,
                float badgeH,
                float badgeX,
                float badgeY,
                float deleteSize,
                float deleteX,
                float deleteY,
                float cornerRound
        ) {
            this.badgeTextSize = badgeTextSize;
            this.badgeW = badgeW;
            this.badgeH = badgeH;
            this.badgeX = badgeX;
            this.badgeY = badgeY;
            this.deleteSize = deleteSize;
            this.deleteX = deleteX;
            this.deleteY = deleteY;
            this.cornerRound = cornerRound;
        }
    }
}
