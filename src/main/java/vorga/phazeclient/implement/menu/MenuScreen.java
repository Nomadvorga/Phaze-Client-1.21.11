package vorga.phazeclient.implement.menu;

import lombok.Getter;
import lombok.Setter;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.Window;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.LinearAnimation;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.logging.FullLog;
import vorga.phazeclient.api.system.logging.FullLogGui;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.other.BackgroundComponent;
import vorga.phazeclient.implement.menu.components.implement.other.CategoryContainerComponent;
import vorga.phazeclient.implement.menu.components.implement.other.ConfigShareModalComponent;
import vorga.phazeclient.implement.menu.components.implement.other.ConfigsViewComponent;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticsViewComponent;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerViewComponent;
import vorga.phazeclient.implement.menu.components.implement.other.ModuleDescriptionComponent;
import vorga.phazeclient.implement.menu.components.implement.other.ModuleDetailComponent;
import vorga.phazeclient.implement.menu.components.implement.other.SearchComponent;
import vorga.phazeclient.implement.menu.components.implement.other.WaypointEditorModal;
import vorga.phazeclient.implement.menu.components.implement.settings.multiselect.MultiSelectComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.select.SelectComponent;
import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;
import vorga.phazeclient.implement.waypoints.Waypoint;

import java.util.List;
import java.util.function.BooleanSupplier;

import static vorga.phazeclient.api.system.animation.Direction.BACKWARDS;
import static vorga.phazeclient.api.system.animation.Direction.FORWARDS;

@Setter
@Getter
public class MenuScreen extends Screen implements QuickImports {
    private static final float CATEGORY_START_X = MenuLayout.SIDEBAR_WIDTH + MenuLayout.CONTENT_INSET;
    private static final float CONTENT_EDGE_GAP = MenuLayout.CONTENT_INSET - 1.0F;
    private static final float SEARCH_WIDTH = 82.0F;
    private static final float SEARCH_RIGHT_MARGIN = 1.0F + CONTENT_EDGE_GAP;
    private static final float CATEGORY_SEARCH_GAP = MenuLayout.PANEL_GAP + 4.0F;
    private static final float CATEGORY_ROW_Y = 35.0F + CONTENT_EDGE_GAP;

    public static MenuScreen INSTANCE = new MenuScreen();
    private final BackgroundComponent backgroundComponent = new BackgroundComponent();
    private final SearchComponent searchComponent = new SearchComponent();
    private final CategoryContainerComponent categoryContainerComponent = new CategoryContainerComponent();
    private final ModuleDescriptionComponent moduleDescriptionComponent = new ModuleDescriptionComponent();
    private final ModuleDetailComponent moduleDetailComponent = new ModuleDetailComponent();
    private final List<AbstractComponent> components = List.of(backgroundComponent, searchComponent,
            categoryContainerComponent, moduleDescriptionComponent, moduleDetailComponent);
    private final ConfigsViewComponent configsView = new ConfigsViewComponent();
    private final CosmeticsViewComponent cosmeticsView = new CosmeticsViewComponent();
    private final ConfigShareModalComponent configShareModal = new ConfigShareModalComponent();
    private final MessengerViewComponent messengerView = new MessengerViewComponent();
    private final WaypointEditorModal waypointEditor = new WaypointEditorModal();
    @Getter(lombok.AccessLevel.NONE)
    private final MenuFrameCache frameCache = new MenuFrameCache();
    public final Animation animation = new LinearAnimation().setMs(200).setValue(1);
    public ModuleCategory category = ModuleCategory.ALL;
    public int x, y, width, height;

    @Getter(lombok.AccessLevel.NONE)
    private final MenuNavigation navigation = new MenuNavigation(
            panel(configsView, this::isConfigsViewOpen, configsView::open, this::closeConfigsView),
            panel(cosmeticsView, this::isCosmeticsViewOpen, cosmeticsView::open, this::closeCosmeticsView),
            panel(messengerView, this::isMessengerViewOpen, messengerView::open, this::closeMessengerView),
            new MenuNavigation.Details(() -> moduleDetailComponent.getModule() == Theme.getInstance(),
                    moduleDetailComponent::isOpen, () -> openModuleDetail(Theme.getInstance()), this::closeModuleDetail),
            () -> setCategory(ModuleCategory.ALL));

    @Getter(lombok.AccessLevel.NONE)
    private final MenuFocus focus = new MenuFocus(this, navigation);
    @Getter(lombok.AccessLevel.NONE)
    private final MenuInputRouter router = new MenuInputRouter(this, focus);
    private boolean menuDragging = false;
    @Getter(lombok.AccessLevel.NONE)
    private final MenuDrag drag = new MenuDrag();
    private int customX = -1;
    private int customY = -1;
    private double overlayScaleFactor = MenuViewport.PREFERRED_OVERLAY_SCALE;
    private float overlayRenderScale = 1.0F;
    private int overlayViewportWidth = -1;
    private int overlayViewportHeight = -1;
    @Getter
    private boolean startupWarmup;

    public MenuScreen() {
        super(Text.of("MenuScreen"));
        initialize();
    }

    public static void preload() {
        INSTANCE.updateOverlayMetrics();
        INSTANCE.categoryContainerComponent.ensureCategoryComponentsInitialized();
        UiMsdfIconAtlas.prewarmMenu();
    }

    public void prewarmCategory(DrawContext context, ModuleCategory warmCategory) {
        ModuleCategory previousCategory = category;
        startupWarmup = true;
        category = warmCategory;
        animation.setDirectionAndFinish(FORWARDS);
        try {
            GuiBatch.flush();
            BatchedRectangle.flushIfBatching();
            render(context, -10000, -10000, 0.0F);
            GuiBatch.flush();
            BatchedRectangle.flushIfBatching();
        } finally {
            category = previousCategory;
            startupWarmup = false;
        }
    }

    public void initialize() {
        animation.setDirection(FORWARDS);
        drag.resetGuides();
        categoryContainerComponent.ensureCategoryComponentsInitialized();
    }

    @Override
    public void tick() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (menuDragging && (client == null || !client.isWindowFocused() || client.getWindow() == null
                || GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS)) {
            menuDragging = false;
        }
        close();
        components.forEach(AbstractComponent::tick);
        super.tick();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        updateOverlayMetrics();
        Theme.getInstance().applyMenuTheme();
        super.render(context, mouseX, mouseY, delta);
        int overlayMouseX = (int) Math.round(toMenuCoordinateX(mouseX));
        int overlayMouseY = (int) Math.round(toMenuCoordinateY(mouseY));
        backgroundComponent.position(x, y).size(width, height);

        float categoryX = x + CATEGORY_START_X;
        float searchX = Math.max(
                x + width - SEARCH_WIDTH - SEARCH_RIGHT_MARGIN,
                categoryX + categoryContainerComponent.getTotalWidth() + CATEGORY_SEARCH_GAP
        );
        categoryContainerComponent.position(categoryX, y + CATEGORY_ROW_Y);
        searchComponent.position(searchX, y + CATEGORY_ROW_Y);

        context.getMatrices().pushMatrix();
        try {
            float guiScale = MenuUiSettings.getInstance().getGuiScale();
            float menuCenterX = x + width / 2.0F;
            float menuCenterY = y + height / 2.0F;
            applyMenuTransform(context.getMatrices(), overlayRenderScale, guiScale, menuCenterX, menuCenterY);
            float scaleAnimation = getScaleAnimation();
            float alphaAnimation = getAlphaAnimation();
            BatchedRectangle.beginScope();
            try {
                MathUtil.scale(context.getMatrices(), menuCenterX, menuCenterY, scaleAnimation, () -> renderGuiRegionBlur(context));
                long frameKey = frameCacheKey(overlayMouseX, overlayMouseY, guiScale, scaleAnimation, alphaAnimation);
                frameCache.render(context, frameKey, isFrameCacheable(), () ->
                        MathUtil.scale(context.getMatrices(), menuCenterX, menuCenterY, scaleAnimation,
                                () -> renderLayers(context, overlayMouseX, overlayMouseY, delta, alphaAnimation)));
            } finally {
                BatchedRectangle.endScope();
            }
        } finally {
            context.getMatrices().popMatrix();
        }
        drag.renderGuides(context, menuDragging, x, y, width, height, getOverlayViewportWidth(), getOverlayViewportHeight());
    }

    AbstractComponent activePage() {
        if (configsView.isActive()) return configsView;
        if (cosmeticsView.isOpen()) return cosmeticsView;
        if (messengerView.isOpen()) return messengerView;
        return null;
    }

    AbstractComponent fit(AbstractComponent view) {
        view.position(x, y).size(width, height);
        return view;
    }

    private void renderLayers(DrawContext context, int mouseX, int mouseY, float delta, float alpha) {
        var pointer = MenuLayers.read(this).pointer();
        boolean grid = activePage() == null && !moduleDetailComponent.isOpen();
        int mx = pointer == MenuLayers.Target.CONTENT ? mouseX : AbstractComponent.INACTIVE_MOUSE;
        int my = pointer == MenuLayers.Target.CONTENT ? mouseY : AbstractComponent.INACTIVE_MOUSE;
        for (var component : components) {
            if (!grid && component != backgroundComponent && component != moduleDetailComponent) continue;
            component.globalAlpha = alpha;
            component.render(context, mx, my, delta);
        }
        if (configsView.shouldRender()) renderPage(configsView, context, mx, my, delta, alpha);
        if (cosmeticsView.shouldRender()) renderPage(cosmeticsView, context, mx, my, delta, alpha);
        if (messengerView.shouldRender()) renderPage(messengerView, context, mx, my, delta, alpha);
        renderPage(waypointEditor, context, pointer == MenuLayers.Target.WAYPOINT ? mouseX : AbstractComponent.INACTIVE_MOUSE,
                pointer == MenuLayers.Target.WAYPOINT ? mouseY : AbstractComponent.INACTIVE_MOUSE, delta, alpha);
        WindowManager.INSTANCE.render(context, pointer == MenuLayers.Target.WINDOW ? mouseX : AbstractComponent.INACTIVE_MOUSE,
                pointer == MenuLayers.Target.WINDOW ? mouseY : AbstractComponent.INACTIVE_MOUSE, delta);
        renderPage(configShareModal, context, mouseX, mouseY, delta, alpha);
    }

    private void renderPage(AbstractComponent page, DrawContext context, int mx, int my, float delta, float alpha) {
        page.globalAlpha = alpha;
        fit(page).render(context, mx, my, delta);
    }

    private long frameCacheKey(int mouseX, int mouseY, float guiScale, float scaleAnimation, float alphaAnimation) {
        Window window = MinecraftClient.getInstance().getWindow();
        long h = 17L;
        h = h * 31L + x;
        h = h * 31L + y;
        h = h * 31L + width;
        h = h * 31L + height;
        h = h * 31L + mouseX;
        h = h * 31L + mouseY;
        h = h * 31L + Float.floatToIntBits(overlayRenderScale);
        h = h * 31L + Float.floatToIntBits(guiScale);
        h = h * 31L + Float.floatToIntBits(scaleAnimation);
        h = h * 31L + Float.floatToIntBits(alphaAnimation);
        h = h * 31L + (window != null ? window.getFramebufferWidth() : 0);
        h = h * 31L + (window != null ? window.getFramebufferHeight() : 0);
        h = h * 31L + activeTopTab().ordinal();
        h = h * 31L + category.ordinal();
        h = h * 31L + System.identityHashCode(moduleDetailComponent.isOpen() ? moduleDetailComponent.getModule() : null);
        h = h * 31L + (configsView.isActive() ? 1 : 0) + (cosmeticsView.isOpen() ? 2 : 0)
                + (messengerView.isOpen() ? 4 : 0) + (messengerView.shouldRender() ? 8 : 0);
        h = h * 31L + cosmeticsView.catalogAnimationFrame();
        var messenger = MessengerService.getInstance();
        h = h * 31L + messenger.messagesVersion();
        h = h * 31L + messenger.getStatusChangedAt();
        h = h * 31L + System.identityHashCode(messenger.getConversations());
        h = h * 31L + System.identityHashCode(messenger.getGroups());
        h = h * 31L + System.identityHashCode(messenger.getRequests());
        h = h * 31L + System.identityHashCode(messenger.getOutgoingRequests());
        h = h * 31L + System.identityHashCode(messenger.getGroupInvites());
        return h;
    }

    private boolean isFrameCacheable() {
        return !startupWarmup && !WindowManager.INSTANCE.hasVisibleWindows() && !configShareModal.shouldRender()
                && !waypointEditor.shouldRender() && !menuDragging;
    }

    private void invalidateFrame() { frameCache.invalidate(); }

    static void applyMenuTransform(org.joml.Matrix3x2fStack matrices, float overlayScale, float guiScale,
                                   float centerX, float centerY) {
        matrices.scale(overlayScale, overlayScale);
        matrices.translate(centerX, centerY);
        matrices.scale(guiScale, guiScale);
        matrices.translate(-centerX, -centerY);
    }

    private void renderGuiRegionBlur(DrawContext context) {
        float blurRadius = Theme.getInstance().getMenuBlurRadius() * getScaleAnimation();
        if (blurRadius <= 0.0F) {
            return;
        }

        Blur.INSTANCE.renderGaussian(ShapeProperties.create(context.getMatrices(), x, y, width, height)
                .round(8.0F)
                .softness(1.2F)
                .quality(blurRadius * 2.0F)
                .color(0xFFFFFFFF)
                .build());
    }

    protected void renderDarkening(DrawContext context) {
    }

    protected void renderDarkening(DrawContext context, int x, int y, int width, int height) {
    }

    @Override
    protected void applyBlur(DrawContext context) {
    }

    public void openGui() {
        invalidateFrame();
        updateOverlayMetrics();
        animation.setDirection(Direction.FORWARDS);
        categoryContainerComponent.ensureCategoryComponentsInitialized();
        UiMsdfIconAtlas.prewarmMenu();
        closeModuleDetail();

        closeConfigsView();
        closeCosmeticsView();
        closeMessengerView();
        waypointEditor.close();
        searchComponent.setText("");
        category = ModuleCategory.ALL;
        Theme.getInstance().applyMenuTheme();

        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.setScreen(this);
            if ("1".equals(System.getenv("PHAZE_GUI_AUTOTEST_COSMETICS"))) {
                openCosmeticsView();
            }
        }
        animation.reset();
    }

    public void openModuleDetail(Module module) {
        if (module == null || module.isServerLocked()) {
            return;
        }
        focus.releaseTextFocus();
        closeCosmeticsView();
        closeConfigsView();
        closeMessengerView();
        closePopups();
        moduleDescriptionComponent.hide();
        moduleDetailComponent.open(module);
    }

    public void closeModuleDetail() {
        WindowManager.INSTANCE.closeAll();
        moduleDetailComponent.closeDetail();
    }

    public void openConfigShareModal() {
        openConfigShareModal(null);
    }

    public void openConfigShareModal(String configName) {
        prepareModal(configShareModal);
        configShareModal.openShare(configName);
    }

    public void openConfigRenameModal(String configName, Runnable onRenamed) {
        prepareModal(configShareModal);
        configShareModal.openRename(configName, onRenamed);
    }

    public void openConfigImportModal() {
        openConfigImportModal("");
    }

    public void openConfigImportModal(String code) {
        prepareModal(configShareModal);
        configShareModal.openImport(configsView::refreshAfterImport, code);
    }

    public boolean isConfigShareModalOpen() {
        return configShareModal.isOpen();
    }

    public void openWaypointEditor(String worldKey, Waypoint waypoint, boolean existing,
                                   String serverLabel) {
        prepareModal(waypointEditor);
        waypointEditor.open(worldKey, waypoint, existing, serverLabel);
    }

    public void openWaypointSender(Waypoint draft,
                                   WaypointEditorModal.CardSubmit onSend) {
        prepareModal(waypointEditor);
        waypointEditor.openForSend(draft, onSend);
    }

    public void openWaypointCardEditor(String serverKey, String realm, Waypoint card,
                                       String serverLabel,
                                       WaypointEditorModal.CardSubmit onSave,
                                       Runnable onDelete) {
        prepareModal(waypointEditor);
        waypointEditor.openForCardEdit(serverKey, realm, card, serverLabel, onSave, onDelete);
    }

    private static void closePopups() {
        WindowManager.INSTANCE.closeAll();
        SelectComponent.closeAllDropdowns();
        MultiSelectComponent.closeAllDropdowns();
    }

    private void prepareModal(AbstractComponent modal) {
        focus.releaseTextFocus();
        closePopups();
        fit(modal);
    }

    public boolean isWaypointEditorOpen() {
        return waypointEditor.isOpen();
    }

    public boolean isCategoryTabAt(double mouseX, double mouseY) {
        return categoryContainerComponent.isCategoryTabHover(mouseX, mouseY);
    }

    private MenuNavigation.Panel panel(AbstractComponent view, BooleanSupplier active, Runnable open, Runnable close) {
        return new MenuNavigation.Panel(active, () -> {
            focus.releaseTextFocus();
            fit(view);
            open.run();
        }, close);
    }

    public void openConfigsView() {
        navigation.open(TopTab.CONFIGS);
    }

    public void closeConfigsView() {
        configsView.close();
    }

    public boolean isConfigsViewOpen() {
        return configsView.isActive();
    }

    public void openCosmeticsView() {
        navigation.open(TopTab.COSMETICS);
    }

    public void closeCosmeticsView() {
        cosmeticsView.close();
    }

    public boolean isCosmeticsViewOpen() {
        return cosmeticsView.isOpen();
    }

    public void openMessengerView() {
        navigation.open(TopTab.CHAT);
    }

    public void closeMessengerView() {
        messengerView.close();
    }

    public boolean isMessengerViewOpen() {
        return messengerView.isOpen();
    }

    public TopTab activeTopTab() {
        return navigation.active();
    }

    public void requestTopTab(TopTab tab) {
        navigation.request(tab);
    }

    public enum TopTab { MODS, SETTINGS, COSMETICS, CONFIGS, CHAT }

    public float getScaleAnimation() {
        return animation.getOutputFloat();
    }

    public float getAlphaAnimation() {
        float progress = animation.getOutputFloat();
        return progress * progress;
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        invalidateFrame();
        double mouseX = click.x();
        double mouseY = click.y();
        int button = click.button();
        if (FullLog.isEnabled()) {
            FullLogGui.input(this, "SCREEN_CLICK", mouseX, mouseY, "button=" + button);
        }
        updateOverlayMetrics();
        double overlayMouseX = toMenuCoordinateX(mouseX);
        double overlayMouseY = toMenuCoordinateY(mouseY);
        return router.mouseClicked(click, overlayMouseX, overlayMouseY) || super.mouseClicked(click, doubled);
    }

    void beginDrag(Click click) {
        drag.begin(x, y, click.x(), click.y(), overlayRenderScale);
        menuDragging = true;
    }

    void moveDrag(Click click) {
        float zoom = MenuUiSettings.getInstance().getGuiScale();
        x = customX = drag.x(click.x(), overlayRenderScale, width, getOverlayViewportWidth(), zoom);
        y = customY = drag.y(click.y(), overlayRenderScale, height, getOverlayViewportHeight(), zoom);
    }

    @Override
    public boolean mouseReleased(Click click) {
        invalidateFrame();
        double mouseX = click.x();
        double mouseY = click.y();
        int button = click.button();
        if (FullLog.isEnabled()) {
            FullLogGui.input(this, "SCREEN_RELEASE", mouseX, mouseY, "button=" + button);
        }
        if (button == 0) {
            CursorManager.endDrag();
            if (menuDragging) {
                menuDragging = false;
                return true;
            }
        }
        updateOverlayMetrics();
        double overlayMouseX = toMenuCoordinateX(mouseX);
        double overlayMouseY = toMenuCoordinateY(mouseY);
        return router.mouseReleased(overlayMouseX, overlayMouseY, button) || super.mouseReleased(click);
    }

    @Override
    public boolean mouseDragged(Click click, double deltaX, double deltaY) {
        invalidateFrame();
        double mouseX = click.x();
        double mouseY = click.y();
        int button = click.button();
        if (FullLog.isEnabled()) {
            FullLogGui.input(this, "SCREEN_DRAG", mouseX, mouseY,
                    "button=" + button + " dx=" + deltaX + " dy=" + deltaY);
        }
        updateOverlayMetrics();
        double overlayMouseX = toMenuCoordinateX(mouseX);
        double overlayMouseY = toMenuCoordinateY(mouseY);
        double guiScale = MenuUiSettings.getInstance().getGuiScale();
        double overlayDeltaX = toOverlayCoordinate(deltaX) / guiScale;
        double overlayDeltaY = toOverlayCoordinate(deltaY) / guiScale;
        return router.mouseDragged(click, overlayMouseX, overlayMouseY, overlayDeltaX, overlayDeltaY)
                || super.mouseDragged(click, deltaX, deltaY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        invalidateFrame();
        if (FullLog.isEnabled()) {
            FullLogGui.input(this, "SCREEN_SCROLL", mouseX, mouseY,
                    "horizontal=" + horizontal + " vertical=" + vertical);
        }

        CursorManager.notifyScroll(horizontal, vertical);

        updateOverlayMetrics();
        double overlayMouseX = toMenuCoordinateX(mouseX);
        double overlayMouseY = toMenuCoordinateY(mouseY);
        return router.mouseScrolled(overlayMouseX, overlayMouseY, vertical)
                || super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        invalidateFrame();
        return focus.keyPressed(input) || super.keyPressed(input);
    }

    void routeClipboard(KeyInput input, ModuleClipboard clipboard) {
        focus.handleKey(input, clipboard);
    }

    boolean beginClose() {
        if (!shouldCloseOnEsc()) return false;
        if (animation.isDirection(FORWARDS)) {
            WindowManager.INSTANCE.closeAll();
            animation.setDirection(BACKWARDS);
        }
        return true;
    }

    @Override
    public boolean keyReleased(KeyInput input) {
        invalidateFrame();
        return focus.keyReleased(input) || super.keyReleased(input);
    }

    @Override
    public boolean charTyped(CharInput input) {
        invalidateFrame();
        return TextInput.printable(input.codepoint())
                && (focus.charTyped(input.codepoint(), input.modifiers()) || super.charTyped(input));
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        if (configShareModal.isOpen()) configShareModal.close();
        waypointEditor.close();
        if (isMessengerViewOpen()) closeMessengerView();
        focus.releaseTextFocus();
        menuDragging = false;
        drag.resetGuides();
        closeCosmeticsView();
        frameCache.release();
        super.removed();
    }

    @Override
    public void close() {
        if (animation.isFinished(BACKWARDS)) {
            SelectComponent.closeAllDropdowns();
            MultiSelectComponent.closeAllDropdowns();

            searchComponent.setText("");
            focus.releaseTextFocus();
            WindowManager.INSTANCE.clear();
            super.close();
        }
    }

    private void updateOverlayMetrics() {
        Window currentWindow = MinecraftClient.getInstance().getWindow();
        if (currentWindow == null) {
            overlayScaleFactor = MenuViewport.PREFERRED_OVERLAY_SCALE;
            overlayRenderScale = 1.0F;
            overlayViewportWidth = MenuViewport.DEFAULT_WIDTH;
            overlayViewportHeight = MenuViewport.DEFAULT_HEIGHT;
            return;
        }

        float zoom = MenuUiSettings.getInstance().getGuiScale();
        MenuViewport viewport = MenuViewport.measure(currentWindow.getFramebufferWidth(),
                currentWindow.getFramebufferHeight(), currentWindow.getScaleFactor(), zoom);
        width = viewport.width();
        height = viewport.height();
        overlayScaleFactor = viewport.scaleFactor();
        overlayRenderScale = viewport.renderScale();
        overlayViewportWidth = viewport.viewportWidth();
        overlayViewportHeight = viewport.viewportHeight();
        if (customX != -1 && customY != -1) {
            x = customX = MenuDrag.fit(customX, width, overlayViewportWidth, zoom);
            y = customY = MenuDrag.fit(customY, height, overlayViewportHeight, zoom);
        } else {
            x = (overlayViewportWidth - width) / 2;
            y = (overlayViewportHeight - height) / 2;
        }
        WindowManager.INSTANCE.getWindows().forEach(window -> window.fitToViewport());
    }

    public int getOverlayViewportWidth() {
        Window currentWindow = MinecraftClient.getInstance().getWindow();
        return overlayViewportWidth > 0 ? overlayViewportWidth : currentWindow != null ? currentWindow.getScaledWidth() : MenuViewport.DEFAULT_WIDTH;
    }

    public int getOverlayViewportHeight() {
        Window currentWindow = MinecraftClient.getInstance().getWindow();
        return overlayViewportHeight > 0 ? overlayViewportHeight : currentWindow != null ? currentWindow.getScaledHeight() : MenuViewport.DEFAULT_HEIGHT;
    }

    public int clampOverlayX(double value, float elementWidth) {
        return MenuViewport.fitPopup(value, elementWidth, x + width / 2.0, getOverlayViewportWidth(),
                MenuUiSettings.getInstance().getGuiScale());
    }

    public int clampOverlayY(double value, float elementHeight) {
        return MenuViewport.fitPopup(value, elementHeight, y + height / 2.0, getOverlayViewportHeight(),
                MenuUiSettings.getInstance().getGuiScale());
    }

    public float toOverlayCoordinate(double value) {
        return (float) MenuDrag.overlay(value, overlayRenderScale);
    }

    private double toMenuCoordinateX(double value) {
        return MenuViewport.menuCoordinate(toOverlayCoordinate(value), x + width / 2.0F, MenuUiSettings.getInstance().getGuiScale());
    }

    private double toMenuCoordinateY(double value) {
        return MenuViewport.menuCoordinate(toOverlayCoordinate(value), y + height / 2.0F, MenuUiSettings.getInstance().getGuiScale());
    }
}
