package vorga.phazeclient.implement.menu.components.implement.category;

import vorga.phazeclient.base.util.render.GuiMatrix;

import lombok.Getter;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix3x2fc;
import org.joml.Matrix4f;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuLayout;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.module.ModuleComponent;
import vorga.phazeclient.implement.menu.components.implement.other.ModuleDescriptionComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;

import java.util.*;

public class CategoryComponent extends AbstractComponent {
    private static final float CHIP_TEXT_SIZE = 6.25F;
    private static final int COLUMN_COUNT = 3;
    private static final int COLUMN_GAP = (int) MenuLayout.GRID_COLUMN_GAP;
    private static final int ROW_GAP = (int) MenuLayout.GRID_ROW_GAP;

    private final List<ModuleComponent> moduleComponents = new ArrayList<>();

    @Getter
    private final ModuleCategory category;

    private final Animation hoverAnimation = new DecelerateAnimation().setMs(180).setValue(1);
    private final Animation selectionAnimation = new DecelerateAnimation().setMs(220).setValue(1);

    private final Map<ModuleComponent, Integer> assignedColumns = new HashMap<>();
    private final List<ModuleComponent> visibleComponents = new ArrayList<>();

    private final int[] cachedColumnHeights = new int[COLUMN_COUNT];
    private int cachedMaxColumnHeight = 0;
    private ModuleCategory lastCategory = null;
    private String lastSearchText = "";
    private boolean visibleCacheDirty = true;
    private boolean isInitialized = false;
    private static final long VISIBLE_REFRESH_INTERVAL_NS = 200_000_000L;
    private long lastVisibleRefreshNs;
    private String lastLanguage = "";
    private final List<ModuleComponent> scratchVisible = new ArrayList<>();
    private final int[] renderOffsets = new int[COLUMN_COUNT];

    private int mouseX = 0;
    private int mouseY = 0;

    public CategoryComponent(ModuleCategory category) {
        this.category = category;
        initialize();
    }

    public String getTabLabel() {
        return category.getReadableName();
    }

    public boolean isTabHover(double mouseX, double mouseY) {
        return MathUtil.isHovered(mouseX, mouseY, x, y, width, height);
    }

    private void initialize() {
        List<Module> modules = vorga.phazeclient.api.system.cache.ModuleOrderCache.sorted(
                Main.getInstance().getModuleProvider().getModules());

        for (Module module : modules) {
            moduleComponents.add(new ModuleComponent(module));
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        MenuScreen menuScreen = MenuScreen.INSTANCE;

        this.mouseX = mouseX;
        this.mouseY = mouseY;

        drawCategoryTab(context, context.getMatrices(), mouseX, mouseY);

        ModuleCategory currentCategory = menuScreen.getCategory();
        if (!shouldRenderContentForCurrentCategory(currentCategory)) {
            return;
        }

        String currentSearchText = menuScreen.getSearchComponent().getText().toLowerCase(Locale.ROOT);
        String language = vorga.phazeclient.base.util.Lang.getActive();
        long now = System.nanoTime();
        if (!isInitialized || currentCategory != lastCategory || !currentSearchText.equals(lastSearchText)
                || !Objects.equals(language, lastLanguage) || now - lastVisibleRefreshNs >= VISIBLE_REFRESH_INTERVAL_NS) {
            refreshVisibleCache(currentCategory, currentSearchText);
            lastVisibleRefreshNs = now;
            lastLanguage = language;
        }

        if (!isInitialized) {
            isInitialized = true;
            lastCategory = currentCategory;
            lastSearchText = currentSearchText;
            assignColumns();
        } else if (!currentCategory.equals(lastCategory) || !currentSearchText.equals(lastSearchText) || visibleCacheDirty) {
            lastCategory = currentCategory;
            lastSearchText = currentSearchText;
            assignColumns();
        }
        visibleCacheDirty = false;

        float gridX = MenuLayout.moduleGridX(menuScreen.x);
        float gridY = MenuLayout.moduleGridY(menuScreen.y);
        float gridWidth = MenuLayout.moduleGridWidth(menuScreen.width);
        float gridHeight = MenuLayout.moduleGridHeight(menuScreen.height);
        float columnWidth = (gridWidth - COLUMN_GAP * (COLUMN_COUNT - 1)) / COLUMN_COUNT;

        Matrix4f positionMatrix = GuiMatrix.mat4(context.getMatrices());
        ScissorManager scissorManager = Main.getInstance().getScissorManager();
        scissorManager.push(positionMatrix, gridX, gridY, gridWidth, gridHeight);
        boolean overGrid = inViewport(mouseX, mouseY, gridX, gridY, gridWidth, gridHeight);
        int cardMouseX = overGrid ? mouseX : INACTIVE_MOUSE;
        int cardMouseY = overGrid ? mouseY : INACTIVE_MOUSE;

        int[] offsets = renderOffsets;
        System.arraycopy(cachedColumnHeights, 0, offsets, 0, COLUMN_COUNT);
        float gridBottom = gridY + gridHeight;
        for (int i = visibleComponents.size() - 1; i >= 0; i--) {
            ModuleComponent component = visibleComponents.get(i);
            int componentHeight = component.getComponentHeight() + ROW_GAP;
            int column = assignedColumns.getOrDefault(component, 0);

            component.x = gridX + (column * (columnWidth + COLUMN_GAP));
            component.y = (float) (gridY + ROW_GAP + offsets[column] - componentHeight + smoothedScroll);
            component.width = columnWidth;

            component.height = component.getComponentHeight();

            float cardTop = component.y;
            float cardBottom = cardTop + component.height;
            boolean offscreen = cardBottom < gridY || cardTop > gridBottom;
            if (!offscreen || menuScreen.isStartupWarmup()) {
                component.globalAlpha = globalAlpha;
                component.render(context, cardMouseX, cardMouseY, delta);
            }
            offsets[column] -= componentHeight;
        }

        scissorManager.pop();
        renderTooltips(context);

        int maxScrollHeight = calculateMaxScrollHeight();
        scroll = MathHelper.clamp(scroll, -maxScrollHeight, 0);
        smoothedScroll = MathUtil.interpolateSmooth(2, smoothedScroll, scroll);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MenuScreen menuScreen = MenuScreen.INSTANCE;

        if (button == 0 && isTabHover(mouseX, mouseY)) {
            playButtonClickSound();
            menuScreen.closeModuleDetail();
            MenuScreen.INSTANCE.setCategory(category);
            return true;
        }

        ModuleCategory currentCategory = menuScreen.getCategory();
        if (!shouldRenderContentForCurrentCategory(currentCategory)) {
            return false;
        }

        if (MenuLayout.containsModuleGridPoint(menuScreen.x, menuScreen.y, menuScreen.width, menuScreen.height,
                mouseX, mouseY)) {

            boolean anyHovered = false;
            for (ModuleComponent moduleComponent : visibleComponents) {
                if (moduleComponent.isHover(mouseX, mouseY)) {
                    anyHovered = true;
                    if (moduleComponent.mouseClicked(mouseX, mouseY, button)) {
                        return true;
                    }
                }
            }
            if (anyHovered) {
                return super.mouseClicked(mouseX, mouseY, button);
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean isHover(double mouseX, double mouseY) {

        for (ModuleComponent moduleComponent : visibleComponents) {
            if (moduleComponent.isHover(mouseX, mouseY)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        visibleComponents.forEach(moduleComponent -> moduleComponent.mouseReleased(mouseX, mouseY, button));
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        MenuScreen menuScreen = MenuScreen.INSTANCE;

        if (MenuLayout.containsModuleGridPoint(menuScreen.x, menuScreen.y, menuScreen.width, menuScreen.height,
                mouseX, mouseY)) {
            scroll += amount * 20;
        }

        visibleComponents.forEach(moduleComponent -> moduleComponent.mouseScrolled(mouseX, mouseY, amount));
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        for (ModuleComponent card : visibleComponents) {
            if (card.isBinding() && card.keyPressed(keyCode, scanCode, modifiers)) return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        visibleComponents.forEach(moduleComponent -> moduleComponent.charTyped(chr, modifiers));
        return super.charTyped(chr, modifiers);
    }

    public Module hoveredModule() {
        for (ModuleComponent card : visibleComponents) {
            if (card.isHover(mouseX, mouseY) && card.getModule().isVisible()) return card.getModule();
        }
        return null;
    }

    public Module moduleById(String id) {
        Module module = Main.getInstance().getModuleProvider().get(id);
        if (module == null) return null;
        MenuScreen menu = MenuScreen.INSTANCE;
        return matchesFilter(module, menu.getCategory(), menu.getSearchComponent().getText().toLowerCase(Locale.ROOT))
                ? module : null;
    }

    private void drawCategoryTab(DrawContext context, Matrix3x2fc matrix, int mouseX, int mouseY) {
        boolean isSelected = MenuScreen.INSTANCE.getCategory() == category;
        selectionAnimation.setDirection(isSelected ? Direction.FORWARDS : Direction.BACKWARDS);

        boolean isHovered = isTabHover(mouseX, mouseY);
        hoverAnimation.setDirection(isHovered ? Direction.FORWARDS : Direction.BACKWARDS);

        if (isHovered) {
            vorga.phazeclient.api.system.cursor.CursorManager.requestHand();
        }

        float hoverProgress = hoverAnimation.getOutputFloat();
        float selectionProgress = selectionAnimation.getOutputFloat();

        String label = getTabLabel();
        int accentColor = label.equals("NEW") ? MenuStyle.CHIP_NEW : MenuStyle.CHIP_ACTIVE;
        int baseChipColor = MenuStyle.mix(MenuStyle.PANEL_CHIP, accentColor, 0.24F);
        int hoverChipColor = MenuStyle.mix(baseChipColor, accentColor, 0.20F);
        int selectedChipColor = MenuStyle.mix(baseChipColor, accentColor, 0.44F);
        int chipColor = MenuStyle.mix(MenuStyle.mix(baseChipColor, hoverChipColor, hoverProgress), selectedChipColor, selectionProgress);

        float textEmphasis = Math.min(1.0F, 0.16F + hoverProgress * 0.18F + selectionProgress * 0.76F);
        int textColor = MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, textEmphasis);

        rectangle.render(ShapeProperties.create(matrix, x, y, width, height)
                .round(2).thickness(1.2F).outlineColor(applyGlobalAlpha(MenuStyle.BORDER)).color(applyGlobalAlpha(chipColor))
                .build());

        MsdfRenderer.renderText(
                MsdfFonts.bold(),
                label,
                CHIP_TEXT_SIZE,
                applyGlobalAlpha(textColor),
                GuiMatrix.mat4(matrix),
                MenuStyle.centerMsdfTextX(MsdfFonts.bold(), label, CHIP_TEXT_SIZE, x, width),
                MenuStyle.centerMsdfTextY(CHIP_TEXT_SIZE, y, height),
                0.0F
        );
    }

    public boolean shouldRenderContentForCurrentCategory(ModuleCategory currentCategory) {
        if (currentCategory == ModuleCategory.SEARCH) {

            return category == ModuleCategory.ALL;
        }
        return category == currentCategory;
    }

    private void assignColumns() {
        assignedColumns.clear();
        int[] heights = new int[COLUMN_COUNT];

        for (int i = visibleComponents.size() - 1; i >= 0; i--) {
            ModuleComponent component = visibleComponents.get(i);
            int shortestColumn = findShortestColumn(heights);
            assignedColumns.put(component, shortestColumn);
            heights[shortestColumn] += component.getComponentHeight() + ROW_GAP;
        }

        System.arraycopy(heights, 0, cachedColumnHeights, 0, COLUMN_COUNT);
        int max = 0;
        for (int h : heights) {
            if (h > max) max = h;
        }
        cachedMaxColumnHeight = max;
    }

    private int findShortestColumn(int[] heights) {
        int shortest = 0;
        for (int i = 1; i < heights.length; i++) {
            if (heights[i] < heights[shortest]) {
                shortest = i;
            }
        }
        return shortest;
    }

    private int calculateMaxScrollHeight() {
        MenuScreen menuScreen = MenuScreen.INSTANCE;
        int visibleHeight = Math.round(MenuLayout.moduleGridHeight(menuScreen.height));
        int maxScroll = cachedMaxColumnHeight - visibleHeight;
        return Math.max(0, maxScroll);
    }

    private boolean matchesFilter(Module module, ModuleCategory currentCategory, String searchText) {
        ModuleCategory moduleCategory = module.getCategory();
        ModuleCategory secondaryCategory = module.getSecondaryCategory();

        if (!module.isVisible()) {
            return false;
        }

        if (currentCategory == ModuleCategory.SEARCH) {
            if (searchText.equalsIgnoreCase("")) {
                return false;
            }

            String moduleName = module.getLocalizedName().toLowerCase(Locale.ROOT);
            if (moduleName.contains(searchText)) {
                return true;
            }

            return module.settings().stream().anyMatch(setting ->
                    searchInSetting(setting, searchText)
            );
        }

        if (currentCategory == ModuleCategory.ALL) {
            return true;
        }

        return moduleCategory.equals(currentCategory) ||
                (secondaryCategory != null && secondaryCategory.equals(currentCategory));
    }

    private void refreshVisibleCache(ModuleCategory currentCategory, String currentSearchText) {
        List<ModuleComponent> nextVisible = scratchVisible;
        nextVisible.clear();
        for (ModuleComponent moduleComponent : moduleComponents) {
            if (matchesFilter(moduleComponent.getModule(), currentCategory, currentSearchText)) {
                nextVisible.add(moduleComponent);
            }
        }

        if (Objects.equals(nextVisible, visibleComponents)) {
            visibleCacheDirty = false;
            return;
        }

        visibleComponents.clear();
        visibleComponents.addAll(nextVisible);
        visibleCacheDirty = true;
    }

    private boolean searchInSetting(Setting setting, String searchText) {
        if (setting.getLocalizedName().toLowerCase(Locale.ROOT).contains(searchText)) {
            return true;
        }

        if (setting.getLocalizedDescription() != null && setting.getLocalizedDescription().toLowerCase(Locale.ROOT).contains(searchText)) {
            return true;
        }

        List<String> options = switch (setting) {
            case SelectSetting select -> select.getList();
            case MultiSelectSetting multi -> multi.getList();
            default -> null;
        };
        if (options != null) {
            for (String option : options) {
                if (option.toLowerCase(Locale.ROOT).contains(searchText)
                        || setting.getOptionLabel(option).toLowerCase(Locale.ROOT).contains(searchText)) return true;
            }
        }

        if (setting instanceof GroupSetting groupSetting) {
            return groupSetting.getSubSettings().stream().anyMatch(subSetting ->
                    searchInSetting(subSetting, searchText)
            );
        }

        return false;
    }

    private void renderTooltips(DrawContext context) {
        ModuleDescriptionComponent descriptionComponent = MenuScreen.INSTANCE.getModuleDescriptionComponent();
        if (descriptionComponent != null) {
            descriptionComponent.hide();
        }
    }

    private int countSettingsInGroup(GroupSetting group) {
        int count = 0;
        for (Setting setting : group.getSubSettings()) {
            count++;

            if (setting instanceof GroupSetting nestedGroup) {
                count += countSettingsInGroup(nestedGroup);
            }
        }
        return count;
    }
}
