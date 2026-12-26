package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.render.GuiMatrix;

import org.joml.Matrix3x2fStack;

import lombok.Getter;
import net.minecraft.client.gui.DrawContext;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.SettingComponentAdder;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.TextComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Getter
public class ModuleDetailComponent extends AbstractComponent {
    private static final float PANEL_PADDING = 12.0F;
    private static final float SETTINGS_TOP = 41.0F;
    private static final float SETTINGS_BOTTOM = 0.0F;
    private static final float COLUMN_GAP = 8.0F;
    private static final float ROW_GAP = 8.0F;
    private static final float BACK_BUTTON_SIZE = 13.0F;
    private static final float DESCRIPTION_TEXT_SIZE = 4.9F;
    private static final float DESCRIPTION_TOP_OFFSET = 11.2F;

    private final List<AbstractSettingComponent> settingComponents = new ArrayList<>();
    private final Animation openAnimation = new DecelerateAnimation().setMs(1).setValue(1);
    private final Animation backHoverAnimation = new DecelerateAnimation().setMs(180).setValue(1);

    private Module module;
    private double lastMeasuredHeight = 0.0;

    public void open(Module module) {
        if (module == null || module.isServerLocked()) {
            return;
        }

        if (this.module != module) {
            settingComponents.clear();
            new SettingComponentAdder().addSettingComponent(module.settings(), settingComponents);
        }

        this.module = module;
        clearTextFocus();
        this.scroll = 0.0;
        this.smoothedScroll = 0.0;
        this.lastMeasuredHeight = 0.0;
        openAnimation.setDirectionAndFinish(Direction.FORWARDS);
        backHoverAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        MenuScreen.INSTANCE.getModuleDescriptionComponent().hide();
    }

    public void closeDetail() {
        clearTextFocus();
        module = null;
        scroll = 0.0;
        smoothedScroll = 0.0;
    }

    public boolean isOpen() {
        if (module != null && module.isServerLocked()) {
            MenuScreen.INSTANCE.closeModuleDetail();
            return false;
        }
        return module != null;
    }

    private void clearTextFocus() {
        for (AbstractSettingComponent component : settingComponents) {
            if (component instanceof TextComponent text) text.clearFocus();
        }
    }

    public float contentX() {
        MenuScreen menuScreen = MenuScreen.INSTANCE;
        return menuScreen.x + 101.0F;
    }

    public float contentY() {
        MenuScreen menuScreen = MenuScreen.INSTANCE;
        return menuScreen.y + 25.5F;
    }

    public float contentWidth() {
        MenuScreen menuScreen = MenuScreen.INSTANCE;
        return menuScreen.width - 102.5F;
    }

    public float contentHeight() {
        MenuScreen menuScreen = MenuScreen.INSTANCE;
        return menuScreen.height - 27.0F;
    }

    private float backButtonX() {
        return contentX() + PANEL_PADDING;
    }

    private float backButtonY() {
        return contentY() + PANEL_PADDING;
    }

    private boolean hasBackButton() {
        return module != Theme.getInstance();
    }

    private float headerTextX() {
        return hasBackButton()
                ? backButtonX() + BACK_BUTTON_SIZE + 8.0F
                : contentX() + PANEL_PADDING;
    }

    private float settingsPanelX() {
        return contentX() + PANEL_PADDING;
    }

    private float settingsPanelY() {
        return contentY() + SETTINGS_TOP;
    }

    private float settingsPanelWidth() {
        return contentWidth() - PANEL_PADDING * 2.0F;
    }

    private float settingsPanelHeight() {
        return contentHeight() - SETTINGS_TOP - SETTINGS_BOTTOM;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (!isOpen()) {
            return;
        }

        float anim = openAnimation.getOutputFloat() * globalAlpha;
        renderHeader(context, mouseX, mouseY, anim);
        renderDescription(context, anim);
        renderSettingsPanel(context, mouseX, mouseY, delta, anim);
    }

    private void renderHeader(DrawContext context, int mouseX, int mouseY, float anim) {
        Matrix3x2fStack matrices = context.getMatrices();

        if (hasBackButton()) {
            boolean backHovered = MathUtil.isHovered(mouseX, mouseY, backButtonX(), backButtonY(), BACK_BUTTON_SIZE, BACK_BUTTON_SIZE);
            backHoverAnimation.setDirection(backHovered ? Direction.FORWARDS : Direction.BACKWARDS);
            float backHover = backHoverAnimation.getOutputFloat();
            int backBg = backHovered ? MenuStyle.mix(MenuStyle.PANEL_CHIP, MenuStyle.CARD_OPTIONS, 0.45F) : MenuStyle.PANEL_CHIP;
            int backBorder = backHovered ? MenuStyle.BORDER_LIGHT : MenuStyle.BORDER;

            rectangle.render(ShapeProperties.create(matrices, backButtonX(), backButtonY(), BACK_BUTTON_SIZE, BACK_BUTTON_SIZE)
                    .round(3)
                    .thickness(1.2F)
                    .outlineColor(MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.PANEL_BG, backBorder, anim), 0.96F * anim))
                    .color(MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.PANEL_BG, backBg, anim), 0.92F * anim))
                    .build());
            float backIconSize = 7.5F;
            float backIconX = backButtonX() + (BACK_BUTTON_SIZE - backIconSize) / 2.0F;
            float backIconY = backButtonY() + (BACK_BUTTON_SIZE - backIconSize) / 2.0F;
            int backColor = MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.TEXT_PRIMARY, 0xFFFFFFFF, backHover * 0.18F), anim);
            if (!UiMsdfIconAtlas.renderBackArrow(context, backButtonX() + BACK_BUTTON_SIZE / 2.0F,
                    backButtonY() + BACK_BUTTON_SIZE / 2.0F, backIconSize, backColor)) {
                image.setTexture("textures/back_arrow.png")
                        .render(ShapeProperties.create(matrices, backIconX, backIconY, backIconSize, backIconSize)
                                .color(backColor).build());
            }
        } else {
            backHoverAnimation.setDirection(Direction.BACKWARDS);
        }

        String title = module.getLocalizedName().toUpperCase(Locale.ROOT);
        float titleX = headerTextX();
        float titleY;
        titleY = MenuStyle.centerMsdfTextY(8.2F, backButtonY(), BACK_BUTTON_SIZE);
        MsdfRenderer.renderText(MsdfFonts.bold(), title, 8.2F, MenuStyle.withAlpha(MenuStyle.TEXT_PRIMARY, anim), GuiMatrix.mat4(matrices), titleX, titleY, 0.0F);
    }

    private void renderDescription(DrawContext context, float anim) {
        Matrix3x2fStack matrices = context.getMatrices();
        String description = module.getDisplayDescription();
        if (description == null || description.isEmpty()) {
            description = "Custom themes for GUI";
        }

        description = Lang.translate(description);

        float descX = headerTextX();
        float descY = backButtonY() + DESCRIPTION_TOP_OFFSET;
        float lineHeight = DESCRIPTION_TEXT_SIZE + 1.6F;
        MsdfFont descFont = MsdfFonts.medium();

        float descriptionWidth = contentWidth() - PANEL_PADDING * 2.0F
                - (hasBackButton() ? 32.0F : 0.0F);
        for (String line : wrap(description, descFont, DESCRIPTION_TEXT_SIZE, descriptionWidth)) {
            MsdfRenderer.renderText(
                    descFont,
                    line,
                    DESCRIPTION_TEXT_SIZE,
                    MenuStyle.withAlpha(MenuStyle.TEXT_MUTED, anim),
                    GuiMatrix.mat4(matrices),
                    descX,
                    descY,
                    0.0F
            );
            descY += lineHeight;
        }
    }

    private void renderSettingsPanel(DrawContext context, int mouseX, int mouseY, float delta, float anim) {
        Matrix3x2fStack matrices = context.getMatrices();
        float panelX = settingsPanelX();
        float panelY = settingsPanelY();
        float panelWidth = settingsPanelWidth();
        float panelHeight = settingsPanelHeight();

        float fadeProgress = 1.0F;
        float panelAlpha = Math.max(0.0F, Math.min(1.0F, fadeProgress * anim));

        float innerX = panelX + 2.0F;
        float innerY = panelY + 2.0F;
        float innerWidth = panelWidth - 4.0F;
        float innerHeight = panelHeight - 4.0F;

        boolean pairedHud = module.getCategory() == ModuleCategory.HUD || module instanceof RectHudModule
                    || module instanceof vorga.phazeclient.implement.features.modules.other.ChatHelper
                    || module instanceof vorga.phazeclient.implement.features.modules.other.BetterF3
                    || module instanceof vorga.phazeclient.implement.features.modules.other.ShulkerPreview;
        boolean singleColumnLayout = !pairedHud && settingComponents.size() <= 2;
        float columnWidth = singleColumnLayout ? innerWidth : (innerWidth - COLUMN_GAP) / 2.0F;
        float scissorTopLift = 6.0F;
        float scissorX = innerX;
        float scissorY = innerY - scissorTopLift;
        float scissorWidth = innerWidth;
        float scissorHeight = innerHeight + scissorTopLift;

        Matrix4f positionMatrix = GuiMatrix.mat4(matrices);
        ScissorManager scissorManager = Main.getInstance().getScissorManager();
        scissorManager.push(positionMatrix, scissorX, scissorY, scissorWidth, scissorHeight);

        context.enableScissor(
                (int) Math.floor(scissorX),
                (int) Math.floor(scissorY),
                (int) Math.ceil(scissorX + scissorWidth),
                (int) Math.ceil(scissorY + scissorHeight)
        );

        float[] columnOffsets = new float[]{0.0F, 0.0F};

        float visibleTop = scissorY;
        float visibleBottom = scissorY + scissorHeight;
        for (int index = 0; index < settingComponents.size(); index++) {
            AbstractSettingComponent component = settingComponents.get(index);
            if (!shouldRenderSetting(component.getSetting())
                    || (component.getSetting() instanceof SectionSetting && !hasVisibleRows(settingComponents, index))) {
                continue;
            }

            if (pairedHud) {
                int partnerIndex = hudRowPartner(settingComponents, index);
                float componentY = (float) (innerY + columnOffsets[0] - smoothedScroll);
                component.setHudRowWidth(partnerIndex < 0 ? innerWidth : columnWidth, partnerIndex >= 0);
                float rowHeight = renderHudControl(component, context, mouseX, mouseY, delta, panelAlpha,
                        innerX, componentY, visibleTop, visibleBottom);
                if (partnerIndex >= 0) {
                    index = partnerIndex;
                    AbstractSettingComponent partner = settingComponents.get(index);
                    partner.setHudRowWidth(columnWidth, true);
                    rowHeight = Math.max(rowHeight, renderHudControl(partner, context, mouseX, mouseY,
                            delta, panelAlpha, innerX + columnWidth + COLUMN_GAP, componentY, visibleTop, visibleBottom));
                }
                columnOffsets[0] += rowHeight + ROW_GAP;
                continue;
            }
            boolean fullWidthSetting = singleColumnLayout || component.getSetting().isFullWidth();
            if (fullWidthSetting) {
                float rowOffset = Math.max(columnOffsets[0], columnOffsets[1]);
                float componentY = (float) (innerY + rowOffset - smoothedScroll);
                float rowHeight = component.getExpandedHeight();

                component.x = innerX;
                component.y = componentY;
                component.width = innerWidth;
                if (componentY + rowHeight >= visibleTop && componentY <= visibleBottom) {
                    component.setExternalAlpha(panelAlpha);
                    component.render(context, mouseX, mouseY, delta);
                    component.setExternalAlpha(1.0F);
                }

                float nextOffset = rowOffset + rowHeight + ROW_GAP;
                columnOffsets[0] = nextOffset;
                columnOffsets[1] = nextOffset;
            } else {
                int column = columnOffsets[0] <= columnOffsets[1] ? 0 : 1;
                float componentX = innerX + column * (columnWidth + COLUMN_GAP);
                float componentY = (float) (innerY + columnOffsets[column] - smoothedScroll);
                float rowHeight = component.getExpandedHeight();

                component.x = componentX;
                component.y = componentY;
                component.width = columnWidth;
                if (componentY + rowHeight >= visibleTop && componentY <= visibleBottom) {
                    component.setExternalAlpha(panelAlpha);
                    component.render(context, mouseX, mouseY, delta);
                    component.setExternalAlpha(1.0F);
                }

                columnOffsets[column] += rowHeight + ROW_GAP;
            }
        }

        context.disableScissor();
        scissorManager.pop();

        lastMeasuredHeight = Math.max(columnOffsets[0], columnOffsets[1]);
        double maxScroll = Math.max(0.0, lastMeasuredHeight - innerHeight);
        scroll = Math.max(0.0, Math.min(scroll, maxScroll));
        smoothedScroll = MathUtil.interpolateSmooth(2, smoothedScroll, scroll);
    }

    static int hudRowPartner(List<AbstractSettingComponent> settingComponents, int index) {
        Setting left = settingComponents.get(index).getSetting();
        if (left instanceof SectionSetting) return -1;
        for (int i = index + 1; i < settingComponents.size(); i++) {
            Setting next = settingComponents.get(i).getSetting();
            if (next instanceof SectionSetting) break;
            if (shouldRenderSetting(next)) return left.sharesHudRowWith(next) ? i : -1;
        }
        return -1;
    }

    private float renderHudControl(AbstractSettingComponent component, DrawContext context, int mouseX, int mouseY,
                                   float delta, float alpha, float x, float y, float top, float bottom) {
        component.x = x;
        component.y = y;
        if (y + component.getExpandedHeight() >= top && y <= bottom) {
            component.setExternalAlpha(alpha);
            component.render(context, mouseX, mouseY, delta);
            component.setExternalAlpha(1.0F);
        }
        return component.getExpandedHeight();
    }

    static boolean hasVisibleRows(List<AbstractSettingComponent> settingComponents, int headerIndex) {
        for (int i = headerIndex + 1; i < settingComponents.size(); i++) {
            Setting row = settingComponents.get(i).getSetting();
            if (row instanceof SectionSetting) break;
            if (shouldRenderSetting(row)) return true;
        }
        return false;
    }

    private static boolean shouldRenderSetting(Setting setting) {
        return setting != null && setting.isVisible();
    }

    private boolean isComponentVisible(AbstractSettingComponent component, double x, double y) {
        return x >= settingsPanelX() + 2 && x < settingsPanelX() + settingsPanelWidth() - 2
                && y >= settingsPanelY() - 4 && y < settingsPanelY() + settingsPanelHeight() - 2
                && isComponentVisible(component);
    }

    private boolean isComponentVisible(AbstractSettingComponent component) {
        float visibleTop = settingsPanelY() - 4.0F;
        float visibleBottom = visibleTop + settingsPanelHeight() + 4.0F;
        float rowTop = component.y;
        float rowBottom = component.y + component.getExpandedHeight();
        return rowBottom >= visibleTop && rowTop <= visibleBottom;
    }

    private List<String> wrap(String text, MsdfFont font, float size, float maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }

        StringBuilder currentLine = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = currentLine.isEmpty() ? word : currentLine + " " + word;
            if (font.getWidth(candidate, size) <= maxWidth) {
                currentLine = new StringBuilder(candidate);
            } else {
                if (!currentLine.isEmpty()) {
                    lines.add(currentLine.toString());
                }
                currentLine = new StringBuilder(word);
            }
        }

        if (!currentLine.isEmpty()) {
            lines.add(currentLine.toString());
        }

        return lines;
    }

    public boolean blocksInteraction(double mouseX, double mouseY) {
        return isOpen() && MathUtil.isHovered(mouseX, mouseY, contentX(), contentY(), contentWidth(), contentHeight());
    }

    public boolean isInteractiveHover(double mouseX, double mouseY) {
        if (!isOpen()) {
            return false;
        }

        if (hasBackButton() && MathUtil.isHovered(mouseX, mouseY, backButtonX(), backButtonY(), BACK_BUTTON_SIZE, BACK_BUTTON_SIZE)) {
            return true;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && isComponentVisible(component, mouseX, mouseY) && component.isHover(mouseX, mouseY)) {
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!isOpen()) {
            return false;
        }

        if (button == 0 && hasBackButton()
                && MathUtil.isHovered(mouseX, mouseY, backButtonX(), backButtonY(), BACK_BUTTON_SIZE, BACK_BUTTON_SIZE)) {
            playButtonClickSound();
            closeDetail();
            return true;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (component instanceof TextComponent text) text.clearFocusIfOutside(mouseX, mouseY);
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && isComponentVisible(component, mouseX, mouseY) && component.isHover(mouseX, mouseY) && component.mouseClicked(mouseX, mouseY, button)) {
                return true;
            }
        }

        return blocksInteraction(mouseX, mouseY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (!isOpen()) {
            return false;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && isComponentVisible(component)) {
                component.mouseReleased(mouseX, mouseY, button);
            }
        }
        return blocksInteraction(mouseX, mouseY);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (!isOpen()) {
            return false;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && isComponentVisible(component)) {
                component.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
            }
        }
        return blocksInteraction(mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (!isOpen()) {
            return false;
        }

        if (MathUtil.isHovered(mouseX, mouseY, settingsPanelX(), settingsPanelY(), settingsPanelWidth(), settingsPanelHeight())) {
            scroll += amount * -20.0;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && isComponentVisible(component, mouseX, mouseY) && component.isHover(mouseX, mouseY)) {
                component.mouseScrolled(mouseX, mouseY, amount);
            }
        }

        return blocksInteraction(mouseX, mouseY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!isOpen()) {
            return false;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            for (AbstractSettingComponent component : settingComponents) {
                if (component instanceof TextComponent && shouldRenderSetting(component.getSetting())
                        && component.keyPressed(keyCode, scanCode, modifiers)) return true;
            }
            return false;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && component.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
        }

        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (!isOpen()) {
            return false;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting())) {
                component.keyReleased(keyCode, scanCode, modifiers);
            }
        }
        return true;
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (!isOpen()) {
            return false;
        }

        for (AbstractSettingComponent component : settingComponents) {
            if (shouldRenderSetting(component.getSetting()) && component.charTyped(chr, modifiers)) {
                return true;
            }
        }
        return true;
    }
}
