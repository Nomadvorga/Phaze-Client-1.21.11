package vorga.phazeclient.implement.menu;

import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.base.util.Lang;

import static vorga.phazeclient.implement.menu.MainMenuPaint.*;

/** Geometry shared by painting and input. Each open screen reuses its two layouts on the client thread. */
final class ThemeLayout {
    private ThemeLayout() {}

    static final float THEME_MODAL_GAP = 12.0F;
    static final float THEME_MODAL_BORDER = 1.0F;
    static final float THEME_TITLE_TEXT_SIZE = 14.0F;
    static final float THEME_SECTION_TEXT_SIZE = 9.4F;
    static final float THEME_HINT_TEXT_SIZE = 7.0F;
    static final float THEME_FOOTER_TEXT_SIZE = 13.8F / 1.2F;
    static final float THEME_RESET_ICON_SIZE = 11.0F * 1.6F;
    static final float THEME_RESET_ICON_GAP = 4.0F;
    static final float THEME_ACTION_SIZE = 18.0F;
    static final float THEME_ACTION_ICON_INK_SIZE = 11.0F;
    static final float THEME_CARD_NAME_OFFSET = 6.0F;
    static final float THEME_CARD_NAME_SIZE = 8.6F;
    static final float THEME_CARD_BADGE_SIZE = 11.0F;
    static final float THEME_SLIDER_TITLE_SIZE = 9.8F;
    static final float THEME_SLIDER_VALUE_SIZE = 9.2F;
    static final float THEME_SLIDER_SUBTITLE_SIZE = 7.9F;
    static final float THEME_SLIDER_TRACK_HEIGHT = 7.0F;
    static final float THEME_SLIDER_INNER_GAP = 8.0F;

    static float themeActionIconHeight(Identifier icon, float scale) {
        return THEME_ACTION_ICON_INK_SIZE * scale / Math.max(0.0001F, UiMsdfIconAtlas.ink(icon).height());
    }

    static void selector(ThemeSelectorLayout l, float scale, float overlayW, float overlayH, float modalProgress) {
        float panelW = Math.min(overlayW - 26.0F * scale, 418.0F * scale);
        float panelH = Math.min(overlayH - 28.0F * scale, 280.0F * scale);
        panelW = Math.max(320.0F * scale, panelW);
        panelH = Math.max(210.0F * scale, panelH);
        panelW = Math.min(panelW, overlayW - 12.0F * scale);
        panelH = Math.min(panelH, overlayH - 12.0F * scale);

        l.scale = scale;
        l.panelX = (overlayW - panelW) / 2.0F;
        l.panelY = (overlayH - panelH) / 2.0F + (1.0F - modalProgress) * 20.0F * scale;
        l.panelW = panelW;
        l.panelH = panelH;

        float gap = THEME_MODAL_GAP * scale;
        float inset = THEME_MODAL_BORDER + gap;
        l.gap = gap;
        l.contentX = l.panelX + inset;
        l.contentRight = l.panelX + panelW - inset;
        float contentW = l.contentRight - l.contentX;

        l.titleY = l.panelY + inset;
        float titleCapCenterY = l.titleY + capHeight(THEME_TITLE_TEXT_SIZE * scale) * 0.5F;
        l.actionCenterY = titleCapCenterY;
        l.actionSize = THEME_ACTION_SIZE * scale;
        float closeInkW = iconInkWidth(ICON_CROSS, themeActionIconHeight(ICON_CROSS, scale));
        float settingsInkW = iconInkWidth(ICON_SETTINGS, themeActionIconHeight(ICON_SETTINGS, scale));
        l.closeCenterX = l.contentRight - closeInkW * 0.5F;
        l.settingsCenterX = l.closeCenterX - closeInkW * 0.5F - gap - settingsInkW * 0.5F;
        l.closeX = l.closeCenterX - l.actionSize * 0.5F;
        l.closeY = titleCapCenterY - l.actionSize * 0.5F;
        l.closeSize = l.actionSize;
        l.settingsX = l.settingsCenterX - l.actionSize * 0.5F;
        l.settingsY = l.closeY;
        l.settingsSize = l.actionSize;

        l.searchX = l.contentX;
        l.searchY = l.titleY + capHeight(THEME_TITLE_TEXT_SIZE * scale) + gap;
        l.searchW = contentW;
        l.searchH = 22.0F * scale;
        l.sectionLabelY = l.searchY + l.searchH + gap;
        l.sectionBaselineY = l.sectionLabelY + capHeight(THEME_SECTION_TEXT_SIZE * scale);

        l.cardsGap = 9.0F * scale;
        l.cardsY = l.sectionBaselineY + gap;
        l.cardPreviewW = (contentW - l.cardsGap * (PanoramaGrid.COLUMNS - 1)) / PanoramaGrid.COLUMNS;
        l.cardPreviewH = l.cardPreviewW;
        l.cardTotalHeight = l.cardPreviewH + 18.0F * scale;
        float nameCap = capHeight(THEME_CARD_NAME_SIZE * scale);
        float badgeSize = THEME_CARD_BADGE_SIZE * scale;
        l.cardContentHeight = l.cardPreviewH + THEME_CARD_NAME_OFFSET * scale + Math.max(nameCap, (nameCap + badgeSize) * 0.5F);

        float footerTextSize = THEME_FOOTER_TEXT_SIZE * scale;
        l.footerY = l.panelY + panelH - inset - capHeight(footerTextSize);
        l.cardsViewportY = l.cardsY;
        l.cardsViewportH = Math.max(1.0F, l.footerY - gap - l.cardsY);

        String resetText = Lang.t("setting.reset_to_default");
        l.resetTextX = textXForInkRight(MsdfFonts.medium(), resetText, footerTextSize, l.contentRight);
        float resetIconSize = THEME_RESET_ICON_SIZE * scale;
        float resetInkW = iconInkWidth(ICON_RESET, resetIconSize);
        float resetIconInkRight = l.resetTextX + MsdfFonts.medium().getInkLeft(resetText, footerTextSize) - THEME_RESET_ICON_GAP * scale;
        l.resetIconCenterX = resetIconInkRight - resetInkW * 0.5F;
        l.resetIconCenterY = l.footerY + capHeight(footerTextSize) * 0.5F;
        l.resetX = resetIconInkRight - resetInkW;
        l.resetY = l.resetIconCenterY - resetIconSize * 0.5F;
        l.resetW = l.contentRight - l.resetX;
        l.resetH = resetIconSize;
    }

    static void settings(ThemeSettingsLayout l, ThemeSelectorLayout parentLayout, float overlayH, float modalProgress) {
        float scale = parentLayout.scale;
        float gap = THEME_MODAL_GAP * scale;
        float inset = THEME_MODAL_BORDER + gap;
        float innerGap = THEME_SLIDER_INNER_GAP * scale;
        float titleCap = capHeight(THEME_TITLE_TEXT_SIZE * scale);
        float labelCap = capHeight(THEME_SLIDER_TITLE_SIZE * scale);
        float trackHeight = THEME_SLIDER_TRACK_HEIGHT * scale;
        float sectionStep = labelCap + innerGap + trackHeight + innerGap + capHeight(THEME_SLIDER_SUBTITLE_SIZE * scale) + gap;
        float contentH = titleCap + gap + sectionStep * 3.0F - gap;

        l.scale = scale;
        l.panelW = Math.min(parentLayout.panelW - 28.0F * scale, 282.0F * scale);
        l.panelH = Math.min(parentLayout.panelH - 18.0F * scale, contentH + inset * 2.0F);
        l.panelX = parentLayout.panelX + (parentLayout.panelW - l.panelW) / 2.0F;
        l.panelY = (overlayH - l.panelH) / 2.0F + (1.0F - modalProgress) * 16.0F * scale;
        l.contentX = l.panelX + inset;
        l.contentRight = l.panelX + l.panelW - inset;
        l.trackWidth = l.contentRight - l.contentX;
        l.trackHeight = trackHeight;

        l.titleY = l.panelY + inset;
        l.closeSize = THEME_ACTION_SIZE * scale;
        float closeInkW = iconInkWidth(ICON_CROSS, themeActionIconHeight(ICON_CROSS, scale));
        l.closeCenterX = l.contentRight - closeInkW * 0.5F;
        l.closeCenterY = l.titleY + titleCap * 0.5F;
        l.closeX = l.closeCenterX - l.closeSize * 0.5F;
        l.closeY = l.closeCenterY - l.closeSize * 0.5F;

        l.panoramaLabelY = l.titleY + titleCap + gap;
        l.fpsLabelY = l.panoramaLabelY + sectionStep;
        l.scaleLabelY = l.fpsLabelY + sectionStep;
        float labelToTrack = labelCap + innerGap;
        l.panoramaTrackX = l.contentX;
        l.fpsTrackX = l.contentX;
        l.scaleTrackX = l.contentX;
        l.panoramaTrackY = l.panoramaLabelY + labelToTrack;
        l.fpsTrackY = l.fpsLabelY + labelToTrack;
        l.scaleTrackY = l.scaleLabelY + labelToTrack;
    }

    static boolean isPointInside(float mouseX, float mouseY, float x, float y, float width, float height) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }

    static final class ThemeSelectorLayout {
        float scale;
        float gap;
        float panelX;
        float panelY;
        float panelW;
        float panelH;
        float contentX;
        float contentRight;
        float titleY;
        float actionSize;
        float actionCenterY;
        float settingsCenterX;
        float closeCenterX;
        float settingsX;
        float settingsY;
        float settingsSize;
        float closeX;
        float closeY;
        float closeSize;
        float searchX;
        float searchY;
        float searchW;
        float searchH;
        float sectionLabelY;
        float sectionBaselineY;
        float cardsY;
        float cardsGap;
        float cardPreviewW;
        float cardPreviewH;
        float cardTotalHeight;
        float cardContentHeight;
        float cardsViewportY;
        float cardsViewportH;
        float footerY;
        float resetTextX;
        float resetIconCenterX;
        float resetIconCenterY;
        float resetX;
        float resetY;
        float resetW;
        float resetH;
    }

    static final class ThemeSettingsLayout {
        float scale;
        float panelX;
        float panelY;
        float panelW;
        float panelH;
        float titleY;
        float closeCenterX;
        float closeCenterY;
        float closeX;
        float closeY;
        float closeSize;
        float contentX;
        float contentRight;
        float trackWidth;
        float trackHeight;
        float panoramaLabelY;
        float panoramaTrackX;
        float panoramaTrackY;
        float fpsLabelY;
        float fpsTrackX;
        float fpsTrackY;
        float scaleLabelY;
        float scaleTrackX;
        float scaleTrackY;

        boolean overTrack(float x, float y, float trackY) {
            return isPointInside(x, y, contentX, trackY - 4.0F * scale, trackWidth, trackHeight + 8.0F * scale);
        }
    }
}
