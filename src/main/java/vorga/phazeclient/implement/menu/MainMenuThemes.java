package vorga.phazeclient.implement.menu;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.api.system.shape.implement.Rectangle;
import vorga.phazeclient.base.util.Lang;
import java.util.ArrayList;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static vorga.phazeclient.implement.menu.MainMenuPaint.*;
import static vorga.phazeclient.implement.menu.ThemeLayout.*;

/** Routes modal input only to controls from the last successfully painted frame. */
final class MainMenuThemes {
    private final Rectangle rectangle;
    private final PanoramaCards cards;
    private final ThemeSelectorLayout selector = new ThemeSelectorLayout();
    private final ThemeSettingsLayout settings = new ThemeSettingsLayout();
    private float themeUiSmoothing, themeModalSmoothing;
    private static final int THEME_MODAL_DIM_COLOR = 0x96000000;
    private boolean themeSelectorOpen = false;
    private boolean themeSelectorSettingsOpen = false;
    private String themeSelectorSearchQuery = "";
    private boolean themeSelectorSearchFocused = false;
    private float themeSelectorSettingsHoverAnim = 0.0F;
    private float themeSelectorCloseHoverAnim = 0.0F;
    private float themeSettingsCloseHoverAnim = 0.0F;
    private float themeSelectorResetHoverAnim = 0.0F;
    private float themeSelectorOpenAnim = 0.0F;
    private float themeSelectorSettingsOpenAnim = 0.0F;
    private float panoramaSliderVisualProgress;
    private float guiFpsSliderVisualProgress;
    private float guiScaleSliderVisualProgress;
    private ThemeSettingsSlider activeThemeSettingsSlider = ThemeSettingsSlider.NONE;
    private ThemeSelectorLayout selectorFrame;
    private ThemeSettingsLayout settingsFrame;

    MainMenuThemes(Rectangle rectangle) {
        this.rectangle = rectangle;
        this.cards = new PanoramaCards(rectangle);
    }

    boolean isOpen() { return themeSelectorOpen; }
    boolean isSearchFocused() { return themeSelectorSearchFocused; }

    void invalidate() {
        selectorFrame = null;
        settingsFrame = null;
        cards.invalidate();
        activeThemeSettingsSlider = ThemeSettingsSlider.NONE;
    }

    private void setThemeSearchQuery(String query) {
        if (themeSelectorSearchQuery.equals(query)) return;
        themeSelectorSearchQuery = query;
        cards.resetScroll();
    }

    void setOpen(boolean open) {
        if (this.themeSelectorOpen == open) {
            return;
        }
        this.themeSelectorOpen = open;
        invalidate();
        this.themeSelectorOpenAnim = 0.0F;
        this.themeSelectorSettingsOpenAnim = 0.0F;
        this.themeSelectorSettingsOpen = false;
        this.themeSelectorSearchFocused = open;
        this.themeSelectorSearchQuery = "";
        this.themeSelectorSettingsHoverAnim = 0.0F;
        this.themeSelectorCloseHoverAnim = 0.0F;
        this.themeSettingsCloseHoverAnim = 0.0F;
        this.themeSelectorResetHoverAnim = 0.0F;
        cards.reset();
    }

    private void setThemeSelectorSettingsOpen(boolean open) {
        if (this.themeSelectorSettingsOpen == open) {
            return;
        }
        this.themeSelectorSettingsOpen = open;
        this.themeSelectorSettingsOpenAnim = 0.0F;
        invalidate();
        this.themeSettingsCloseHoverAnim = 0.0F;
        this.themeSelectorSearchFocused = !open && this.themeSelectorOpen;
        if (open) {
            this.panoramaSliderVisualProgress = (float) (MenuUiSettings.getInstance().getPanoramaSpeed() / 100.0D);
            this.guiFpsSliderVisualProgress = (MenuUiSettings.getInstance().getGuiFpsLimit() - MenuUiSettings.MIN_GUI_FPS_LIMIT)
                    / (float) (MenuUiSettings.MAX_GUI_FPS_LIMIT - MenuUiSettings.MIN_GUI_FPS_LIMIT);
            this.guiScaleSliderVisualProgress = (MenuUiSettings.getInstance().getGuiScale() - MenuUiSettings.MIN_GUI_SCALE)
                    / (MenuUiSettings.MAX_GUI_SCALE - MenuUiSettings.MIN_GUI_SCALE);
        }
    }

    private void updateThemeSettingsSlider(ThemeSettingsSlider slider, ThemeSettingsLayout layout, float mouseX) {
        float progress = (mouseX - layout.contentX) / layout.trackWidth;
        progress = Math.max(0.0F, Math.min(1.0F, progress));

        if (slider == ThemeSettingsSlider.PANORAMA_SPEED) {
            MenuUiSettings.getInstance().setPanoramaSpeed(progress * 100.0D);
            return;
        }

        if (slider == ThemeSettingsSlider.GUI_FPS_LIMIT) {
            int fpsRange = MenuUiSettings.MAX_GUI_FPS_LIMIT - MenuUiSettings.MIN_GUI_FPS_LIMIT;
            int fps = MenuUiSettings.MIN_GUI_FPS_LIMIT + Math.round(progress * fpsRange);
            MenuUiSettings.getInstance().setGuiFpsLimit(fps);
            return;
        }

        if (slider == ThemeSettingsSlider.GUI_SCALE) {
            MenuUiSettings.getInstance().setGuiScale(MenuUiSettings.MIN_GUI_SCALE
                    + progress * (MenuUiSettings.MAX_GUI_SCALE - MenuUiSettings.MIN_GUI_SCALE));
        }
    }

    void click(float overlayMouseX, float overlayMouseY, int button) {
        ThemeSelectorLayout layout = selectorFrame;
        if (layout == null || button != 0) return;
        if (themeSelectorSettingsOpen) {
            ThemeSettingsLayout settingsLayout = settingsFrame;
            if (settingsLayout == null) return;
            if (isPointInside(overlayMouseX, overlayMouseY, settingsLayout.closeX, settingsLayout.closeY, settingsLayout.closeSize, settingsLayout.closeSize)
                    || !isPointInside(overlayMouseX, overlayMouseY, settingsLayout.panelX, settingsLayout.panelY, settingsLayout.panelW, settingsLayout.panelH)) {
                setThemeSelectorSettingsOpen(false);
                return;
            }

            if (settingsLayout.overTrack(overlayMouseX, overlayMouseY, settingsLayout.panoramaTrackY)) {
                activeThemeSettingsSlider = ThemeSettingsSlider.PANORAMA_SPEED;
                updateThemeSettingsSlider(activeThemeSettingsSlider, settingsLayout, overlayMouseX);
                return;
            }

            if (settingsLayout.overTrack(overlayMouseX, overlayMouseY, settingsLayout.fpsTrackY)) {
                activeThemeSettingsSlider = ThemeSettingsSlider.GUI_FPS_LIMIT;
                updateThemeSettingsSlider(activeThemeSettingsSlider, settingsLayout, overlayMouseX);
                return;
            }

            if (settingsLayout.overTrack(overlayMouseX, overlayMouseY, settingsLayout.scaleTrackY)) {
                activeThemeSettingsSlider = ThemeSettingsSlider.GUI_SCALE;
                updateThemeSettingsSlider(activeThemeSettingsSlider, settingsLayout, overlayMouseX);
                return;
            }

            return;
        }

        if (isPointInside(overlayMouseX, overlayMouseY, layout.settingsX, layout.settingsY, layout.settingsSize, layout.settingsSize)) {
            setThemeSelectorSettingsOpen(true);
            return;
        }

        themeSelectorSearchFocused = isPointInside(overlayMouseX, overlayMouseY, layout.searchX, layout.searchY, layout.searchW, layout.searchH);
        if (themeSelectorSearchFocused) {
            return;
        }

        if (isPointInside(overlayMouseX, overlayMouseY, layout.closeX, layout.closeY, layout.closeSize, layout.closeSize)
                || !isPointInside(overlayMouseX, overlayMouseY, layout.panelX, layout.panelY, layout.panelW, layout.panelH)) {
            setOpen(false);
            return;
        }

        if (isPointInside(overlayMouseX, overlayMouseY, layout.resetX, layout.resetY, layout.resetW, layout.resetH)) {
            MenuUiSettings.getInstance().setSelectedPanoramaPreset(MenuUiSettings.PanoramaPreset.VANILLA);
            return;
        }

        cards.click(overlayMouseX, overlayMouseY);
    }

    void release() {
        activeThemeSettingsSlider = ThemeSettingsSlider.NONE;
    }

    void drag(float x, int button) {
        if (settingsFrame != null && button == 0 && activeThemeSettingsSlider != ThemeSettingsSlider.NONE) {
            updateThemeSettingsSlider(activeThemeSettingsSlider, settingsFrame, x);
        }
    }

    void scroll(float x, float y, double verticalAmount) {
        if (!themeSelectorSettingsOpen && selectorFrame != null) cards.scroll(selectorFrame, x, y, verticalAmount);
    }

    boolean drop(List<Path> paths) {
        if (!isOpen() || themeSelectorSettingsOpen) return false;
        MenuUiSettings settings = MenuUiSettings.getInstance();
        long request = settings.beginPanoramaSelection();
        MenuPanoramaRegistry.importArchives(paths).thenAccept(imported -> {
            if (imported.isEmpty()) return;
            settings.completePanoramaSelection(request, imported.getLast()).thenAccept(selected -> {
                if (selected && isOpen()) {
                    setThemeSearchQuery("");
                    cards.imported();
                }
            });
        });
        return true;
    }

    void keyPressed(KeyInput input, MinecraftClient client) {
        int keyCode = input.key();
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (themeSelectorSettingsOpen) {
                setThemeSelectorSettingsOpen(false);
                return;
            }
            setOpen(false);
            return;
        }

        if (!themeSelectorSettingsOpen && themeSelectorSearchFocused) {
            if (input.hasCtrlOrCmd() && keyCode == GLFW.GLFW_KEY_A) {
                setThemeSearchQuery("");
                return;
            }
            if (input.hasCtrlOrCmd() && keyCode == GLFW.GLFW_KEY_V) {
                String clipboard = client != null ? client.keyboard.getClipboard() : "";
                if (clipboard != null && !clipboard.isEmpty()) {
                    setThemeSearchQuery(sanitizeThemeSelectorSearch(themeSelectorSearchQuery + clipboard));
                }
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !themeSelectorSearchQuery.isEmpty()) {
                setThemeSearchQuery(themeSelectorSearchQuery.substring(0, themeSelectorSearchQuery.offsetByCodePoints(themeSelectorSearchQuery.length(), -1)));
                return;
            }
            if (keyCode == GLFW.GLFW_KEY_DELETE && !themeSelectorSearchQuery.isEmpty()) {
                setThemeSearchQuery("");
                return;
            }
        }
    }

    void charTyped(CharInput input) {
        if (!themeSelectorSettingsOpen && themeSelectorSearchFocused && input.isValidChar()) {
            setThemeSearchQuery(sanitizeThemeSelectorSearch(themeSelectorSearchQuery + input.asString()));
        }
    }

    private List<MenuUiSettings.PanoramaDescriptor> getVisibleThemeSelectorPresets() {
        String query = themeSelectorSearchQuery.trim().toLowerCase(Locale.ROOT);
        List<MenuUiSettings.PanoramaDescriptor> all = MenuPanoramaRegistry.getAllPresets();
        if (query.isEmpty()) return all;
        List<MenuUiSettings.PanoramaDescriptor> presets = new ArrayList<>();
        for (MenuUiSettings.PanoramaDescriptor preset : all) {
            if (preset.displayName().toLowerCase(Locale.ROOT).contains(query)) {
                presets.add(preset);
            }
        }
        return presets;
    }

    private String sanitizeThemeSelectorSearch(String text) {
        return TextInput.filter(text, 28);
    }

    private static float easeOutThemeModal(float progress) {
        float clamped = Math.max(0.0F, Math.min(1.0F, progress));
        float inverted = 1.0F - clamped;
        return 1.0F - inverted * inverted * inverted;
    }

    private float animateThemeUiValue(float current, float target) {
        return animate(current, target, themeUiSmoothing);
    }

    private float animateThemeModalValue(float current, float target) {
        return animate(current, target, themeModalSmoothing);
    }

    void render(DrawContext context, float mouseX, float mouseY, float overlayW, float overlayH,
                float scale, float uiSmoothing, float modalSmoothing) {
        themeUiSmoothing = uiSmoothing;
        themeModalSmoothing = modalSmoothing;
        selectorFrame = null;
        settingsFrame = null;
        themeSelectorOpenAnim = animateThemeModalValue(themeSelectorOpenAnim, 1.0F);
        float selectorModalProgress = easeOutThemeModal(themeSelectorOpenAnim);
        renderThemeSelectorBackdrop(context, overlayW, overlayH, selectorModalProgress);
        ThemeLayout.selector(selector, scale, overlayW, overlayH, selectorModalProgress);
        renderThemeSelectorModal(context, selector, mouseX, mouseY, selectorModalProgress, overlayW, overlayH);
        selectorFrame = selector;
        if (themeSelectorSettingsOpen) settingsFrame = settings;
    }

    private void renderThemeSelectorBackdrop(DrawContext context, float overlayW, float overlayH, float alpha) {
        rectangle.render(ShapeProperties.create(context.getMatrices(), 0.0F, 0.0F, overlayW, overlayH)
                .softness(1.0F)
                .color(scaleColorAlpha(THEME_MODAL_DIM_COLOR, alpha))
                .build());
    }

    private void renderThemeSelectorModal(DrawContext context, ThemeSelectorLayout layout, float mouseX, float mouseY,
                                          float modalProgress, float overlayW, float overlayH) {
        List<MenuUiSettings.PanoramaDescriptor> visiblePresets = getVisibleThemeSelectorPresets();
        boolean themeSelectorInteractive = !themeSelectorSettingsOpen;
        float modalAlpha = modalProgress;
        if (themeSelectorSettingsOpen) {
            themeSelectorSettingsOpenAnim = animateThemeModalValue(themeSelectorSettingsOpenAnim, 1.0F);
        } else {
            themeSelectorSettingsOpenAnim = 0.0F;
        }
        float settingsModalProgress = easeOutThemeModal(themeSelectorSettingsOpenAnim);
        if (!themeSelectorInteractive) {
            themeSelectorSettingsHoverAnim = 0.0F;
            themeSelectorCloseHoverAnim = 0.0F;
            themeSelectorResetHoverAnim = 0.0F;
        }
        renderThemeModalPanel(context, layout.panelX, layout.panelY, layout.panelW, layout.panelH, menuRadius(10.0F), 0xFF11161F, 0xFF212838, modalAlpha);

        float titleTextSize = THEME_TITLE_TEXT_SIZE * layout.scale;
        String title = Lang.translate("Select Theme");
        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                title,
                titleTextSize,
                scaleColorAlpha(0xFFF6F8FE, modalAlpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkLeft(MsdfFonts.bold(), title, titleTextSize, layout.contentX),
                layout.titleY,
                0.0F
        );

        boolean settingsHovered = themeSelectorInteractive && isPointInside(mouseX, mouseY, layout.settingsX, layout.settingsY, layout.settingsSize, layout.settingsSize);
        boolean closeHovered = themeSelectorInteractive && isPointInside(mouseX, mouseY, layout.closeX, layout.closeY, layout.closeSize, layout.closeSize);
        themeSelectorSettingsHoverAnim = animateThemeUiValue(themeSelectorSettingsHoverAnim, settingsHovered ? 1.0F : 0.0F);
        themeSelectorCloseHoverAnim = animateThemeUiValue(themeSelectorCloseHoverAnim, closeHovered ? 1.0F : 0.0F);
        renderIconInkCentered(context, ICON_SETTINGS, layout.settingsCenterX, layout.actionCenterY, themeActionIconHeight(ICON_SETTINGS, layout.scale),
                scaleColorAlpha(lerpArgb(ICON_TINT_COLOR, 0xFFFFFFFF, themeSelectorSettingsHoverAnim), modalAlpha));
        renderThemeCloseIcon(context, layout.closeCenterX, layout.actionCenterY, layout.scale, themeSelectorCloseHoverAnim, modalAlpha);

        if (settingsHovered || closeHovered) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        boolean searchHovered = themeSelectorInteractive && isPointInside(mouseX, mouseY, layout.searchX, layout.searchY, layout.searchW, layout.searchH);
        if (searchHovered) vorga.phazeclient.api.system.cursor.CursorManager.requestBeam();
        rectangle.render(ShapeProperties.create(context.getMatrices(), layout.searchX, layout.searchY, layout.searchW, layout.searchH)
                .round(menuRadius(6.0F))
                .softness(1.0F)
                .thickness(1.0F)
                .outlineColor(scaleColorAlpha(themeSelectorSearchFocused ? 0xFF4D617F : (searchHovered ? 0xFF364256 : 0xFF2B3343), modalAlpha))
                .color(scaleColorAlpha(0xFF232734, modalAlpha))
                .build());

        renderThemeSelectorSearchText(context, layout, modalAlpha);

        float sectionTextSize = THEME_SECTION_TEXT_SIZE * layout.scale;
        String sectionLabel = Lang.translate("Themes") + " (" + visiblePresets.size() + ")";
        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                sectionLabel,
                sectionTextSize,
                scaleColorAlpha(0xFFE5EAF7, modalAlpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkLeft(MsdfFonts.bold(), sectionLabel, sectionTextSize, layout.contentX),
                layout.sectionLabelY,
                0.0F
        );
        float importHintSize = THEME_HINT_TEXT_SIZE * layout.scale;
        String importHint = Lang.translate("Drop .zip or use Phaze/Panoramas");
        MsdfRenderer.renderText(
                MsdfFonts.medium(),
                importHint,
                importHintSize,
                scaleColorAlpha(0xFF7E8799, modalAlpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkRight(MsdfFonts.medium(), importHint, importHintSize, layout.contentRight),
                layout.sectionBaselineY - capHeight(importHintSize),
                0.0F
        );

        cards.render(context, layout, visiblePresets, mouseX, mouseY, themeSelectorInteractive, modalAlpha, themeUiSmoothing);

        boolean resetHovered = themeSelectorInteractive && isPointInside(mouseX, mouseY, layout.resetX, layout.resetY, layout.resetW, layout.resetH);
        if (resetHovered) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        themeSelectorResetHoverAnim = animateThemeUiValue(themeSelectorResetHoverAnim, resetHovered ? 1.0F : 0.0F);
        float footerTextSize = THEME_FOOTER_TEXT_SIZE * layout.scale;
        String activeText = Lang.translate("Active") + ": " + MenuUiSettings.getInstance().getSelectedPanoramaPreset().displayName();
        MsdfRenderer.renderText(
                MsdfFonts.medium(),
                activeText,
                footerTextSize,
                scaleColorAlpha(0xFFE5EAF7, modalAlpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkLeft(MsdfFonts.medium(), activeText, footerTextSize, layout.contentX),
                layout.footerY,
                0.0F
        );

        renderIconInkCentered(
                context,
                ICON_RESET,
                layout.resetIconCenterX,
                layout.resetIconCenterY,
                THEME_RESET_ICON_SIZE * layout.scale,
                scaleColorAlpha(lerpArgb(ICON_TINT_COLOR, 0xFFFFFFFF, themeSelectorResetHoverAnim), modalAlpha),
                0.06F,
                0.38F
        );
        MsdfRenderer.renderText(
                MsdfFonts.medium(),
                Lang.translate("Reset to default"),
                footerTextSize,
                scaleColorAlpha(lerpArgb(0xFFCBD4E6, 0xFFFFFFFF, themeSelectorResetHoverAnim), modalAlpha),
                GuiMatrix.mat4(context.getMatrices()),
                layout.resetTextX,
                layout.footerY,
                0.0F
        );

        if (themeSelectorSettingsOpen) {
            renderThemeSelectorBackdrop(context, overlayW, overlayH, settingsModalProgress);
            ThemeLayout.settings(settings, layout, overlayH, settingsModalProgress);
            renderThemeSettingsModal(context, settings, mouseX, mouseY, settingsModalProgress);
        }
    }

    private static void renderThemeCloseIcon(DrawContext context, float centerX, float centerY, float scale, float hoverAnim, float alpha) {
        renderIconInkCentered(
                context,
                ICON_CROSS,
                centerX,
                centerY,
                themeActionIconHeight(ICON_CROSS, scale),
                scaleColorAlpha(lerpArgb(ICON_TINT_COLOR, 0xFFFFFFFF, hoverAnim), alpha),
                0.04F,
                0.38F
        );
    }

    private void renderThemeSettingsModal(DrawContext context, ThemeSettingsLayout layout, float mouseX, float mouseY, float modalProgress) {
        float modalAlpha = modalProgress;
        renderThemeModalPanel(context, layout.panelX, layout.panelY, layout.panelW, layout.panelH, menuRadius(10.0F), 0xFF121720, 0xFF222A39, modalAlpha);

        float titleSize = THEME_TITLE_TEXT_SIZE * layout.scale;
        String title = Lang.translate("Settings");
        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                title,
                titleSize,
                scaleColorAlpha(0xFFF6F8FE, modalAlpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkLeft(MsdfFonts.bold(), title, titleSize, layout.contentX),
                layout.titleY,
                0.0F
        );

        boolean closeHovered = isPointInside(mouseX, mouseY, layout.closeX, layout.closeY, layout.closeSize, layout.closeSize);
        if (closeHovered) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        themeSettingsCloseHoverAnim = animateThemeUiValue(themeSettingsCloseHoverAnim, closeHovered ? 1.0F : 0.0F);
        renderThemeCloseIcon(context, layout.closeCenterX, layout.closeCenterY, layout.scale, themeSettingsCloseHoverAnim, modalAlpha);

        panoramaSliderVisualProgress = animateThemeUiValue(
                panoramaSliderVisualProgress,
                (float) (MenuUiSettings.getInstance().getPanoramaSpeed() / 100.0D)
        );
        guiFpsSliderVisualProgress = animateThemeUiValue(
                guiFpsSliderVisualProgress,
                (MenuUiSettings.getInstance().getGuiFpsLimit() - MenuUiSettings.MIN_GUI_FPS_LIMIT)
                        / (float) (MenuUiSettings.MAX_GUI_FPS_LIMIT - MenuUiSettings.MIN_GUI_FPS_LIMIT)
        );
        guiScaleSliderVisualProgress = animateThemeUiValue(guiScaleSliderVisualProgress,
                (MenuUiSettings.getInstance().getGuiScale() - MenuUiSettings.MIN_GUI_SCALE)
                        / (MenuUiSettings.MAX_GUI_SCALE - MenuUiSettings.MIN_GUI_SCALE));

        renderThemeSettingsSlider(
                context,
                layout,
                Lang.translate("Rotating Panorama Speed"),
                Lang.translate("Default") + ": 10%",
                Math.round(MenuUiSettings.getInstance().getPanoramaSpeed()) + "%",
                layout.panoramaTrackX,
                layout.panoramaTrackY,
                layout.trackWidth,
                layout.trackHeight,
                panoramaSliderVisualProgress,
                mouseX,
                mouseY,
                activeThemeSettingsSlider == ThemeSettingsSlider.PANORAMA_SPEED,
                layout.panoramaLabelY,
                modalAlpha
        );

        renderThemeSettingsSlider(context, layout, Lang.translate("GUI Scale"),
                Lang.translate("Scales the entire Phaze GUI"),
                String.format(java.util.Locale.ROOT, "%.1fx", MenuUiSettings.getInstance().getGuiScale()),
                layout.scaleTrackX, layout.scaleTrackY, layout.trackWidth, layout.trackHeight,
                guiScaleSliderVisualProgress, mouseX, mouseY,
                activeThemeSettingsSlider == ThemeSettingsSlider.GUI_SCALE,
                layout.scaleLabelY, modalAlpha);

        renderThemeSettingsSlider(
                context,
                layout,
                Lang.translate("Menu FPS Limit"),
                Lang.translate("Applies to Main Menu, Mod Menu, Sodium and other screens"),
                MenuUiSettings.getInstance().getGuiFpsLimit() + " FPS",
                layout.fpsTrackX,
                layout.fpsTrackY,
                layout.trackWidth,
                layout.trackHeight,
                guiFpsSliderVisualProgress,
                mouseX,
                mouseY,
                activeThemeSettingsSlider == ThemeSettingsSlider.GUI_FPS_LIMIT,
                layout.fpsLabelY,
                modalAlpha
        );
    }

    private void renderThemeModalPanel(DrawContext context, float x, float y, float width, float height, float round, int fillColor, int outlineColor, float alpha) {
        rectangle.render(ShapeProperties.create(context.getMatrices(), x, y, width, height)
                .round(round)
                .softness(1.0F)
                .color(scaleColorAlpha(outlineColor, alpha))
                .build());

        float inset = 1.0F;
        rectangle.render(ShapeProperties.create(
                        context.getMatrices(),
                        x + inset,
                        y + inset,
                        Math.max(1.0F, width - inset * 2.0F),
                        Math.max(1.0F, height - inset * 2.0F)
                )
                .round(Math.max(0.0F, round - 1.0F))
                .softness(1.0F)
                .color(scaleColorAlpha(fillColor, alpha))
                .build());
    }

    private void renderThemeSettingsSlider(
            DrawContext context,
            ThemeSettingsLayout layout,
            String title,
            String subtitle,
            String valueLabel,
            float trackX,
            float trackY,
            float trackWidth,
            float trackHeight,
            float progress,
            float mouseX,
            float mouseY,
            boolean dragging,
            float labelY,
            float alpha
    ) {
        float clampedProgress = Math.max(0.0F, Math.min(1.0F, progress));
        float titleSize = THEME_SLIDER_TITLE_SIZE * layout.scale;
        float valueSize = THEME_SLIDER_VALUE_SIZE * layout.scale;
        float subtitleSize = THEME_SLIDER_SUBTITLE_SIZE * layout.scale;

        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                title,
                titleSize,
                scaleColorAlpha(0xFFF0F4FE, alpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkLeft(MsdfFonts.bold(), title, titleSize, layout.contentX),
                labelY,
                0.0F
        );

        MsdfRenderer.renderText(
                MsdfFonts.medium(),
                valueLabel,
                valueSize,
                scaleColorAlpha(0xFFCAD5EC, alpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkRight(MsdfFonts.medium(), valueLabel, valueSize, layout.contentRight),
                labelY + capHeight(titleSize) - capHeight(valueSize),
                0.0F
        );

        boolean hovered = layout.overTrack(mouseX, mouseY, trackY);
        if (dragging) vorga.phazeclient.api.system.cursor.CursorManager.requestHorizontalResize();
        else if (hovered) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        rectangle.render(ShapeProperties.create(context.getMatrices(), trackX, trackY, trackWidth, trackHeight)
                .round(trackHeight / 2.0F)
                .softness(1.0F)
                .thickness(1.0F)
                .outlineColor(scaleColorAlpha(hovered || dragging ? 0xFF32435E : 0xFF263142, alpha))
                .color(scaleColorAlpha(0xFF1A212D, alpha))
                .build());

        float knobSize = trackHeight + 5.0F * layout.scale;
        float fillWidth = trackWidth * clampedProgress;
        if (fillWidth > knobSize / 2.0F) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), trackX, trackY, fillWidth, trackHeight)
                    .round(Math.min(trackHeight, fillWidth) / 2.0F)
                    .softness(1.0F)
                    .color(scaleColorAlpha(0xFF4F9CFF, alpha))
                    .build());
        }

        float knobX = trackX + trackWidth * clampedProgress - knobSize / 2.0F;
        float knobY = trackY - (knobSize - trackHeight) / 2.0F;
        rectangle.render(ShapeProperties.create(context.getMatrices(), knobX, knobY, knobSize, knobSize)
                .round(knobSize / 2.0F)
                .softness(1.0F)
                .thickness(1.0F)
                .outlineColor(scaleColorAlpha(0xFF1F2A38, alpha))
                .color(scaleColorAlpha(dragging ? 0xFFFFFFFF : 0xFFF3F7FF, alpha))
                .build());

        MsdfRenderer.renderText(
                MsdfFonts.medium(),
                subtitle,
                subtitleSize,
                scaleColorAlpha(0xFF8E99AF, alpha),
                GuiMatrix.mat4(context.getMatrices()),
                textXForInkLeft(MsdfFonts.medium(), subtitle, subtitleSize, layout.contentX),
                trackY + trackHeight + THEME_SLIDER_INNER_GAP * layout.scale,
                0.0F
        );
    }

    private void renderThemeSelectorSearchText(DrawContext context, ThemeSelectorLayout layout, float alpha) {
        String displayText = themeSelectorSearchQuery.isEmpty() && !themeSelectorSearchFocused ? Lang.translate("Search...") : themeSelectorSearchQuery;
        float textSize = 8.7F * layout.scale;
        int textColor = scaleColorAlpha(themeSelectorSearchQuery.isEmpty() && !themeSelectorSearchFocused ? 0xFF9099AD : 0xFFE6ECFA, alpha);
        float pad = (layout.searchH - capHeight(textSize)) / 2.0F;
        float textX = textXForInkLeft(MsdfFonts.medium(), displayText, textSize, layout.searchX + pad);
        float textY = layout.searchY + pad;

        MsdfRenderer.renderText(
                MsdfFonts.medium(),
                displayText,
                textSize,
                textColor,
                GuiMatrix.mat4(context.getMatrices()),
                textX,
                textY,
                0.0F
        );

        if (themeSelectorSearchFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) {
            float caretX = themeSelectorSearchQuery.isEmpty()
                    ? layout.searchX + pad
                    : textX + MsdfFonts.medium().getInkRight(themeSelectorSearchQuery, textSize) + 1.5F * layout.scale;
            float caretY = layout.searchY + 6.0F * layout.scale;
            float caretH = layout.searchH - 12.0F * layout.scale;
            rectangle.render(ShapeProperties.create(context.getMatrices(), caretX, caretY, Math.max(1.0F, 1.1F * layout.scale), Math.max(5.0F, caretH))
                    .round(menuRadius(1.0F))
                    .softness(1.0F)
                    .color(scaleColorAlpha(0xFFD8E2F8, alpha))
                    .build());
        }
    }

    private enum ThemeSettingsSlider {
        NONE,
        PANORAMA_SPEED,
        GUI_FPS_LIMIT,
        GUI_SCALE
    }
}
