package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.render.GuiMatrix;

import org.joml.Matrix3x2fStack;
import org.joml.Matrix3x2fc;

import lombok.Setter;
import lombok.experimental.Accessors;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuScreen.TopTab;
import vorga.phazeclient.implement.menu.MenuLayout;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingLabel;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.core.Main;

import java.util.HashMap;
import java.util.Map;

import static vorga.phazeclient.implement.menu.MenuLayout.HEADER_HEIGHT;
import static vorga.phazeclient.implement.menu.components.implement.other.ConfigSidebarLayout.BUTTON_HEIGHT;
import static vorga.phazeclient.implement.menu.components.implement.other.ConfigSidebarLayout.ROW_HEIGHT;

@Setter
@Accessors(chain = true)
public class BackgroundComponent extends AbstractComponent {
    private static final Identifier CONFIG_CROSS_ICON = Identifier.ofVanilla("textures/cross.png");
    private static final float TAB_TEXT_SIZE = 6.9F;
    private static final float FOOTER_TEXT_SIZE = 5.5F;
    private static final float CONFIG_TEXT_SIZE = 6.0F;
    private static final TopTab[] TABS = TopTab.values();
    private final float[] tabWidths = new float[TABS.length];
    private static final float TOP_TAB_HEIGHT = 17.0F;
    private static final float TOP_TAB_GAP = 8.0F;
    private static final float TOP_TAB_HORIZONTAL_PADDING = 19.0F;
    private static final float SIDEBAR_WIDTH = MenuLayout.SIDEBAR_WIDTH;
    private static final float CONFIG_TEXT_PADDING = 6.0F;
    private static final float CONFIG_SCROLL_STEP = 22.0F;

    private final ConfigManager configManager = Main.getInstance().getConfigManager();
    private final Animation saveConfigHoverAnimation = new DecelerateAnimation().setMs(180).setValue(1);
    private final Animation editHudHoverAnimation = new DecelerateAnimation().setMs(180).setValue(1);
    private final Map<String, Animation> configHoverAnimations = new HashMap<>();
    private final Map<String, Animation> configDeleteHoverAnimations = new HashMap<>();
    private final Map<String, SettingLabel> configLabels = new HashMap<>();
    private final Map<String, Animation> topTabHoverAnimations = new HashMap<>();

    private String editingConfigName = null;
    private String editingText = "";
    private long lastClickTime = 0;
    private String lastClickedConfig = null;
    private double configScroll;
    private double smoothedConfigScroll;

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {

        Theme.getInstance().syncLanguage();
        Matrix3x2fStack matrix = context.getMatrices();

        boolean fullWidth = isFullWidthPage();

        rectangle.render(ShapeProperties.create(matrix, x, y, width, height)
                .round(8).softness(1).thickness(2)
                .outlineColor(applyGlobalAlpha(MenuStyle.BORDER_LIGHT))
                .color(applyGlobalAlpha(MenuStyle.PANEL_BG))
                .build());

        rectangle.render(ShapeProperties.create(matrix, x + 1.0F, y + 1.0F, width - 2.0F, height - 2.0F)
                .round(7).color(applyGlobalAlpha(MenuStyle.PANEL_BG_SOFT)).build());

        rectangle.render(ShapeProperties.create(matrix, x + 1.0F, y + 1.0F, width - 2.0F, HEADER_HEIGHT)
                .round(7, 0, 7, 0).color(applyGlobalAlpha(MenuStyle.PANEL_HEADER)).build());

        if (!fullWidth) {
            rectangle.render(ShapeProperties.create(matrix, x + 1.0F, y + HEADER_HEIGHT + 1.0F, SIDEBAR_WIDTH - 1.0F, height - HEADER_HEIGHT - 2.0F)
                    .round(0, 0, 0, 7).color(applyGlobalAlpha(MenuStyle.PANEL_SIDEBAR)).build());

            rectangle.render(ShapeProperties.create(matrix, x + SIDEBAR_WIDTH, y + HEADER_HEIGHT + 1.0F, width - SIDEBAR_WIDTH - 1.0F, height - HEADER_HEIGHT - 2.0F)
                    .round(0, 7, 0, 0).color(applyGlobalAlpha(MenuStyle.PANEL_CONTENT)).build());

            rectangle.render(ShapeProperties.create(matrix, x + SIDEBAR_WIDTH, y + HEADER_HEIGHT + 1.0F, 1.0F, height - HEADER_HEIGHT - 2.0F)
                    .color(applyGlobalAlpha(MenuStyle.BORDER)).build());
        } else {

            rectangle.render(ShapeProperties.create(matrix, x + 1.0F, y + HEADER_HEIGHT + 1.0F, width - 2.0F, height - HEADER_HEIGHT - 2.0F)
                    .round(0, 7, 0, 7).color(applyGlobalAlpha(MenuStyle.PANEL_CONTENT)).build());
        }
        rectangle.render(ShapeProperties.create(matrix, x + 1.0F, y + HEADER_HEIGHT, width - 2.0F, 1.0F)
                .color(applyGlobalAlpha(MenuStyle.BORDER)).build());

        renderHeader(context, mouseX, mouseY);
        if (!fullWidth) {
            renderConfigs(context, mouseX, mouseY);
            renderSidebarFooter(context, mouseX, mouseY);
        }
    }

    private void renderHeader(DrawContext context, int mouseX, int mouseY) {
        TopTab active = MenuScreen.INSTANCE.activeTopTab();
        float left = measureHeader(active);
        for (TopTab tab : TABS) {
            float tabWidth = tabWidths[tab.ordinal()];
            drawTopTab(context, mouseX, mouseY, left, tabWidth, tab.name(), tab == active);
            left += tabWidth + TOP_TAB_GAP;
        }
        if (active == TopTab.CONFIGS) drawImportPlus(context, mouseX, mouseY, left);
    }

    // Remeasure after resource reloads without keeping stale glyph metrics between frames.
    private float measureHeader(TopTab active) {
        float total = (TABS.length - 1) * TOP_TAB_GAP;
        var font = MsdfFonts.bold();
        for (TopTab tab : TABS) {
            float tabWidth = font.getWidth(tab.name(), TAB_TEXT_SIZE) + TOP_TAB_HORIZONTAL_PADDING;
            tabWidths[tab.ordinal()] = tabWidth;
            total += tabWidth;
        }
        if (active == TopTab.CONFIGS) total += TOP_TAB_GAP + TOP_TAB_HEIGHT;
        return x + (width - total) / 2.0F;
    }

    private float tabY() {
        return y + (HEADER_HEIGHT - TOP_TAB_HEIGHT) / 2.0F;
    }

    private void drawTopTab(DrawContext context, int mouseX, int mouseY, float tabX, float tabWidth, String label, boolean active) {
        Matrix3x2fStack matrix = context.getMatrices();
        float tabY = tabY();
        boolean hovered = MathUtil.isHovered(mouseX, mouseY, tabX, tabY, tabWidth, TOP_TAB_HEIGHT);
        if (hovered) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        Animation hoverAnimation = topTabHoverAnimations.computeIfAbsent(label, ignored -> new DecelerateAnimation().setMs(180).setValue(1));
        hoverAnimation.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);

        float hoverProgress = hoverAnimation.getOutputFloat();
        float activeProgress = active ? 1.0F : 0.0F;

        int baseTabColor = MenuStyle.PANEL_CHIP;
        int hoverTabColor = MenuStyle.mix(baseTabColor, 0xFFFFFFFF, 0.08F);
        int activeTabColor = MenuStyle.mix(baseTabColor, 0xFFFFFFFF, 0.16F);
        int tabColor = MenuStyle.mix(MenuStyle.mix(baseTabColor, hoverTabColor, hoverProgress), activeTabColor, activeProgress);

        int baseBorderColor = MenuStyle.BORDER;
        int hoverBorderColor = MenuStyle.mix(MenuStyle.BORDER, MenuStyle.BORDER_LIGHT, 0.26F);
        int activeBorderColor = MenuStyle.mix(MenuStyle.BORDER, MenuStyle.BORDER_LIGHT, 0.38F);
        int borderColor = MenuStyle.mix(MenuStyle.mix(baseBorderColor, hoverBorderColor, hoverProgress), activeBorderColor, activeProgress);

        int baseTextColor = MenuStyle.TEXT_MUTED;
        int hoverTextColor = MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, 0.45F);
        int activeTextColor = MenuStyle.TEXT_PRIMARY;
        int tabText = MenuStyle.mix(MenuStyle.mix(baseTextColor, hoverTextColor, hoverProgress), activeTextColor, activeProgress);

        rectangle.render(ShapeProperties.create(matrix, tabX, tabY, tabWidth, TOP_TAB_HEIGHT)
                .round(2).thickness(3.0F).outlineColor(applyGlobalAlpha(borderColor)).color(MenuStyle.withAlpha(tabColor, 0)).build());
        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                label,
                TAB_TEXT_SIZE,
                applyGlobalAlpha(tabText),
                GuiMatrix.mat4(matrix),
                tabX + TOP_TAB_HORIZONTAL_PADDING / 2.0F,
                MenuStyle.centerMsdfTextY(TAB_TEXT_SIZE, tabY, TOP_TAB_HEIGHT),
                0.0F
        );
    }

    private void renderConfigs(DrawContext context, int mouseX, int mouseY) {
        Matrix3x2fStack matrix = context.getMatrices();
        var configs = configManager.catalog().names();
        var layout = sidebar();
        float rowX = layout.rowX();
        float rowWidth = layout.width();
        float viewportY = layout.viewportY();
        float viewportHeight = layout.viewportHeight();
        double maxScroll = Math.max(0.0F, ConfigSidebarLayout.contentHeight(configs.size()) - viewportHeight);
        configScroll = Math.max(-maxScroll, Math.min(0.0D, configScroll));
        if (maxScroll <= 0.01D) {
            configScroll = 0.0D;
            smoothedConfigScroll = 0.0D;
        } else {
            smoothedConfigScroll = MathUtil.interpolateSmooth(3.5D, smoothedConfigScroll, configScroll);
            smoothedConfigScroll = Math.max(-maxScroll, Math.min(0.0D, smoothedConfigScroll));
            if (Math.abs(smoothedConfigScroll - configScroll) < 0.01D) smoothedConfigScroll = configScroll;
        }

        int hoveredRow = layout.rowAt(mouseX, mouseY, smoothedConfigScroll, configs.size());
        String currentConfig = configManager.getCurrentConfigName();
        var scissor = Main.getInstance().getScissorManager();
        scissor.push(GuiMatrix.mat4(matrix), rowX, viewportY, rowWidth, viewportHeight);
        try {
            for (int i = 0; i < configs.size(); i++) {
                String config = configs.get(i);
                float rowY = layout.rowY(i, smoothedConfigScroll);
                if (rowY + ROW_HEIGHT < viewportY - 1.0F || rowY > viewportY + viewportHeight + 1.0F) {
                    continue;
                }

                boolean rowHovered = i == hoveredRow;
                boolean deleteHovered = rowHovered && layout.deleteHovered(mouseX, mouseY, rowY);
                if (rowHovered) vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
                boolean active = config.equalsIgnoreCase(currentConfig);
                Animation rowHoverAnimation = configHoverAnimation(config);
                Animation deleteHoverAnimation = configDeleteHoverAnimation(config);

                rowHoverAnimation.setDirection(rowHovered ? Direction.FORWARDS : Direction.BACKWARDS);
                deleteHoverAnimation.setDirection(deleteHovered ? Direction.FORWARDS : Direction.BACKWARDS);

                float rowHoverProgress = rowHoverAnimation.getOutputFloat();
                float deleteHoverProgress = deleteHoverAnimation.getOutputFloat();

                int baseRowColor = active ? MenuStyle.PANEL_ROW_ACTIVE : MenuStyle.PANEL_ROW;
                int rowColor = MenuStyle.mix(baseRowColor, MenuStyle.TEXT_PRIMARY, 0.07F * rowHoverProgress);
                int outlineColor = active
                        ? MenuStyle.mix(MenuStyle.BORDER_LIGHT, MenuStyle.CHIP_ACTIVE, 0.35F + rowHoverProgress * 0.08F)
                        : MenuStyle.mix(MenuStyle.BORDER, MenuStyle.BORDER_LIGHT, rowHoverProgress);

                rectangle.render(ShapeProperties.create(matrix, rowX, rowY, rowWidth, ROW_HEIGHT)
                        .round(1.5F).thickness(2.0F).outlineColor(applyGlobalAlpha(outlineColor)).color(applyGlobalAlpha(rowColor)).build());

                float labelRight = layout.deleteX() - 3.0F;
                SettingLabel configLabel = configLabels.computeIfAbsent(config, ignored -> new SettingLabel());
                configLabel.updateHover(rowHovered);
                configLabel.renderMsdf(matrix, config, CONFIG_TEXT_SIZE, rowX + CONFIG_TEXT_PADDING,
                        MenuStyle.centerMsdfTextY(CONFIG_TEXT_SIZE, rowY, ROW_HEIGHT),
                        labelRight, rowY, ROW_HEIGHT, applyGlobalAlpha(MenuStyle.TEXT_PRIMARY));

                int deleteColor = MenuStyle.mix(MenuStyle.TEXT_MUTED, 0xFFFFFFFF, deleteHoverProgress);
                renderConfigCross(matrix, layout.deleteX(), layout.deleteY(rowY), ConfigSidebarLayout.DELETE_SIZE,
                        applyGlobalAlpha(deleteColor));

                if (editingConfigName != null && editingConfigName.equals(config)) {
                    float textWidth = MsdfFonts.bold().getWidth(editingText + "_", CONFIG_TEXT_SIZE);
                    rectangle.render(ShapeProperties.create(matrix, rowX, rowY, Math.max(rowWidth, textWidth + CONFIG_TEXT_PADDING * 2), ROW_HEIGHT)
                            .round(1.5F).thickness(2.0F).outlineColor(applyGlobalAlpha(MenuStyle.CHIP_ACTIVE)).color(applyGlobalAlpha(MenuStyle.PANEL_BG)).build());
                    MsdfRenderer.renderText(
                            MsdfFonts.bold(),
                            editingText + "_",
                            CONFIG_TEXT_SIZE,
                            applyGlobalAlpha(MenuStyle.TEXT_PRIMARY),
                            GuiMatrix.mat4(context.getMatrices()),
                            rowX + CONFIG_TEXT_PADDING,
                            MenuStyle.centerMsdfTextY(CONFIG_TEXT_SIZE, rowY, ROW_HEIGHT),
                            0.0F
                    );
                }
            }
        } finally {
            scissor.pop();
        }
    }

    private void renderSidebarFooter(DrawContext context, int mouseX, int mouseY) {
        Matrix3x2fStack matrix = context.getMatrices();
        var layout = sidebar();
        float footerX = layout.footerX();
        float footerWidth = layout.width();
        float newConfigY = layout.newConfigY();
        boolean newConfigHovered = layout.buttonHovered(mouseX, mouseY, newConfigY);
        saveConfigHoverAnimation.setDirection(newConfigHovered ? Direction.FORWARDS : Direction.BACKWARDS);
        float newConfigHoverProgress = saveConfigHoverAnimation.getOutputFloat();

        rectangle.render(ShapeProperties.create(matrix, footerX, newConfigY, footerWidth, BUTTON_HEIGHT)
                .round(2).thickness(2.0F)
                .outlineColor(applyGlobalAlpha(MenuStyle.BORDER))
                .color(applyGlobalAlpha(MenuStyle.mix(MenuStyle.PANEL_CHIP, MenuStyle.TEXT_PRIMARY, 0.06F * newConfigHoverProgress))).build());
        String newConfigLabel = Lang.t("sidebar.new_config");
        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                newConfigLabel,
                FOOTER_TEXT_SIZE,
                applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, 0.55F + newConfigHoverProgress * 0.45F)),
                GuiMatrix.mat4(matrix),
                MenuStyle.centerMsdfTextX(MsdfFonts.bold(), newConfigLabel, FOOTER_TEXT_SIZE, footerX, footerWidth),
                MenuStyle.centerMsdfTextY(FOOTER_TEXT_SIZE, newConfigY, BUTTON_HEIGHT),
                0.0F
        );

        float editHudY = layout.editHudY();
        boolean editHovered = layout.buttonHovered(mouseX, mouseY, editHudY);
        editHudHoverAnimation.setDirection(editHovered ? Direction.FORWARDS : Direction.BACKWARDS);
        float editHoverProgress = editHudHoverAnimation.getOutputFloat();

        rectangle.render(ShapeProperties.create(matrix, footerX, editHudY, footerWidth, BUTTON_HEIGHT)
                .round(2).thickness(2.0F)
                .outlineColor(applyGlobalAlpha(MenuStyle.BORDER))
                .color(applyGlobalAlpha(MenuStyle.mix(MenuStyle.CHIP_ACTIVE, MenuStyle.TEXT_PRIMARY, 0.08F * editHoverProgress))).build());
        String editLabel = Lang.t("sidebar.edit_hud");
        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                editLabel,
                FOOTER_TEXT_SIZE,
                applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_PRIMARY, MenuStyle.withAlpha(MenuStyle.TEXT_PRIMARY, 1.0F), editHoverProgress)),
                GuiMatrix.mat4(matrix),
                MenuStyle.centerMsdfTextX(MsdfFonts.bold(), editLabel, FOOTER_TEXT_SIZE, footerX, footerWidth),
                MenuStyle.centerMsdfTextY(FOOTER_TEXT_SIZE, editHudY, BUTTON_HEIGHT),
                0.0F
        );
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        if (hitHeader(mouseX, mouseY, true)) return true;
        if (isFullWidthPage()) return false;

        var layout = sidebar();
        var configs = configManager.catalog().names();
        int row = layout.rowAt(mouseX, mouseY, smoothedConfigScroll, configs.size());
        if (row >= 0) {
            if (configManager.isProfileBusy()) return true;
            String config = configs.get(row);
            if (layout.deleteHovered(mouseX, mouseY, layout.rowY(row, smoothedConfigScroll))) {
                playButtonClickSound();
                configManager.deleteConfigAsync(config);
            } else {
                selectConfig(config);
            }
            return true;
        }

        cancelRename();
        if (layout.buttonHovered(mouseX, mouseY, layout.newConfigY())) {
            playButtonClickSound();
            configManager.createNewConfigAsync();
            return true;
        }
        if (layout.buttonHovered(mouseX, mouseY, layout.editHudY())) {
            playButtonClickSound();
            MinecraftClient client = MinecraftClient.getInstance();
            if (client != null && client.player != null && client.world != null) client.setScreen(new ChatScreen("", false));
            return true;
        }
        return false;
    }

    private void selectConfig(String config) {
        long now = System.currentTimeMillis();
        if (config.equals(lastClickedConfig) && now - lastClickTime < 500) {
            if (!config.equalsIgnoreCase("default")) {
                editingConfigName = editingText = config;
                lastClickedConfig = null;
                lastClickTime = 0;
            }
            return;
        }
        String oldName = editingConfigName;
        String newName = editingText;
        cancelRename();
        playButtonClickSound();
        if (oldName != null && !newName.isEmpty() && !newName.equals(oldName)) {
            configManager.renameConfigAsync(oldName, newName).thenAccept(renamed -> {
                if (renamed) configManager.loadConfigAsync(config.equals(oldName) ? newName : config);
            });
        } else {
            configManager.loadConfigAsync(config);
        }
        lastClickedConfig = config;
        lastClickTime = now;
    }

    private static boolean isFullWidthPage() {
        var menu = MenuScreen.INSTANCE;
        return menu.isConfigsViewOpen() || menu.isCosmeticsViewOpen() || menu.isMessengerViewOpen();
    }

    public void cancelRename() {
        editingConfigName = null;
        editingText = "";
    }

    public boolean isEditingConfigName() {
        return editingConfigName != null;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (editingConfigName != null) {
            if (keyCode == GLFW.GLFW_KEY_ENTER) {

                if (!editingText.isEmpty() && !editingText.equals(editingConfigName)) {
                    configManager.renameConfigAsync(editingConfigName, editingText);
                }
                cancelRename();
                return true;
            } else if (keyCode == GLFW.GLFW_KEY_ESCAPE) {

                cancelRename();
                return true;
            } else if (keyCode == GLFW.GLFW_KEY_BACKSPACE) {

                if (!editingText.isEmpty()) {
                    editingText = editingText.substring(0, editingText.offsetByCodePoints(editingText.length(), -1));
                }
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        if (editingConfigName != null) {

            if (Character.isLetterOrDigit(chr) || chr == '_' || chr == '-') {
                editingText += Character.toString(chr);
            }
            return true;
        }
        return super.charTyped(chr, modifiers);
    }

    public boolean isInteractiveHover(double mouseX, double mouseY) {
        if (hitHeader(mouseX, mouseY, false)) return true;
        if (isFullWidthPage()) return false;
        var layout = sidebar();
        return layout.buttonHovered(mouseX, mouseY, layout.newConfigY())
                || layout.buttonHovered(mouseX, mouseY, layout.editHudY())
                || layout.rowAt(mouseX, mouseY, smoothedConfigScroll, configManager.catalog().names().size()) >= 0;
    }

    private ConfigSidebarLayout sidebar() {
        return new ConfigSidebarLayout(x, y, height);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (isFullWidthPage()) return false;
        var layout = sidebar();
        if (!inViewport(mouseX, mouseY, x, layout.viewportY(), SIDEBAR_WIDTH, layout.viewportHeight())) return false;
        double maxScroll = ConfigSidebarLayout.contentHeight(configManager.catalog().names().size()) - layout.viewportHeight();
        if (maxScroll <= 0.01D) return false;
        configScroll = Math.max(-maxScroll, Math.min(0.0D, configScroll + amount * CONFIG_SCROLL_STEP));
        return true;
    }

    private Animation configHoverAnimation(String configName) {
        return configHoverAnimations.computeIfAbsent(configName, ignored -> new DecelerateAnimation().setMs(180).setValue(1));
    }

    private Animation configDeleteHoverAnimation(String configName) {
        return configDeleteHoverAnimations.computeIfAbsent(configName, ignored -> new DecelerateAnimation().setMs(160).setValue(1));
    }

    private boolean hitHeader(double mouseX, double mouseY, boolean click) {
        float top = tabY();
        if (mouseY < top || mouseY > top + TOP_TAB_HEIGHT) return false;
        TopTab active = MenuScreen.INSTANCE.activeTopTab();
        float left = measureHeader(active);
        for (TopTab tab : TABS) {
            float tabWidth = tabWidths[tab.ordinal()];
            if (MathUtil.isHovered(mouseX, mouseY, left, top, tabWidth, TOP_TAB_HEIGHT)) {
                if (click) {
                    playButtonClickSound();
                    MenuScreen.INSTANCE.requestTopTab(tab);
                }
                return true;
            }
            left += tabWidth + TOP_TAB_GAP;
        }
        if (active != TopTab.CONFIGS || !MathUtil.isHovered(mouseX, mouseY, left, top, TOP_TAB_HEIGHT, TOP_TAB_HEIGHT)) return false;
        if (click) {
            playButtonClickSound();
            MenuScreen.INSTANCE.openConfigImportModal();
        }
        return true;
    }

    private void drawImportPlus(DrawContext context, int mouseX, int mouseY, float tabX) {
        Matrix3x2fStack matrix = context.getMatrices();
        float tabY = tabY();
        boolean hovered = MathUtil.isHovered(mouseX, mouseY, tabX, tabY, TOP_TAB_HEIGHT, TOP_TAB_HEIGHT);
        Animation hoverAnimation = topTabHoverAnimations.computeIfAbsent("__plus__",
                ignored -> new DecelerateAnimation().setMs(180).setValue(1));
        hoverAnimation.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
        float hoverProgress = hoverAnimation.getOutputFloat();

        int baseTabColor = MenuStyle.PANEL_CHIP;
        int hoverTabColor = MenuStyle.mix(baseTabColor, 0xFFFFFFFF, 0.08F);
        int tabColor = MenuStyle.mix(baseTabColor, hoverTabColor, hoverProgress);

        int baseBorderColor = MenuStyle.BORDER;
        int hoverBorderColor = MenuStyle.mix(MenuStyle.BORDER, MenuStyle.BORDER_LIGHT, 0.45F);
        int borderColor = MenuStyle.mix(baseBorderColor, hoverBorderColor, hoverProgress);

        int baseIconColor = MenuStyle.TEXT_MUTED;
        int hoverIconColor = MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, 0.55F);
        int iconColor = MenuStyle.mix(baseIconColor, hoverIconColor, hoverProgress);

        rectangle.render(ShapeProperties.create(matrix, tabX, tabY, TOP_TAB_HEIGHT, TOP_TAB_HEIGHT)
                .round(2).thickness(3.0F)
                .outlineColor(applyGlobalAlpha(borderColor))
                .color(MenuStyle.withAlpha(tabColor, 0))
                .build());

        float iconSize = TOP_TAB_HEIGHT * 0.36F;
        float chipCx = tabX + TOP_TAB_HEIGHT * 0.5F;
        float chipCy = tabY + TOP_TAB_HEIGHT * 0.5F;
        UiMsdfIconAtlas.renderPlus(context, chipCx, chipCy, iconSize, applyGlobalAlpha(iconColor));
    }

    private void renderConfigCross(Matrix3x2fc matrix, float x, float y, float size, int color) {
        UiMsdfIconAtlas.renderIcon(GuiMatrix.mat4(matrix), CONFIG_CROSS_ICON, x, y, size, size, color, true);
    }
}
