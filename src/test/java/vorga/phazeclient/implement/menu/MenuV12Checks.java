package vorga.phazeclient.implement.menu;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.BraceCompletion;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.implement.menu.components.implement.settings.TextComponent;
import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;
import vorga.phazeclient.implement.menu.components.implement.window.implement.settings.group.GroupWindow;
import vorga.phazeclient.implement.menu.MenuScreen.TopTab;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MenuV12Checks {
    private static final String MENU = "vorga/phazeclient/implement/menu/";
    private static final String COMPONENTS = MENU + "components/implement/";
    private static final String SETTINGS = COMPONENTS + "settings/";
    private static final String WINDOWS = COMPONENTS + "window/";
    private static int checks;

    public static void main(String[] args) throws Exception {
        nativeInputContracts();
        modalAndSelectContracts();
        startupAndSettingsContracts();
        moduleViewportBounds();
        menuViewport();
        menuNavigation();
        menuInputLifecycle();
        searchCategoryLifecycle();
        panoramaGridBounds();
        accountSwitcherLifecycle();
        visibleWindowOrder();
        nestedGroups();
        textFocusAndCompletion();
        clipboardContracts();
        System.out.println("Menu v1.2 checks passed: " + checks);
    }

    private static void menuViewport() {
        MenuViewport desktop = MenuViewport.measure(1920, 1080, 4, 1F);
        check(desktop.equals(new MenuViewport(462, 300, 2, .5F, 960, 540)),
                "window UI scale affects only the conversion from overlay units");
        for (float zoom : new float[]{.9F, 1F, 1.5F}) {
            for (int[] size : new int[][]{{0, 0}, {640, 360}, {811, 543}, {1920, 1080}}) {
                MenuViewport view = MenuViewport.measure(size[0], size[1], 2, zoom);
                check(view.scaleFactor() > 0 && view.scaleFactor() <= 2
                                && view.viewportWidth() >= view.width() * zoom
                                && view.viewportHeight() >= view.height() * zoom,
                        "scaled menu fits both axes even when the window is minimized");
                float pivot = 123.5F;
                float pointer = pivot + (51 - pivot) * zoom;
                check(Math.abs(MenuViewport.menuCoordinate(pointer, pivot, zoom) - 51) < .001F,
                        "input inverts zoom around the displaced menu center");
            }
        }
        check(MenuViewport.fitPopup(-100, 30, 100, 400, 1.5) == 34
                        && MenuViewport.fitPopup(500, 30, 100, 400, 1.5) == 270,
                "popup edges round inward around an off-center pivot");
    }

    private static void menuNavigation() throws Exception {
        ClassNode screen = readClass(MENU + "MenuScreen");
        check(callIndex(method(screen, "activeTopTab"), MENU + "MenuNavigation", "active") >= 0
                        && callIndex(method(screen, "requestTopTab"), MENU + "MenuNavigation", "request") >= 0,
                "the screen delegates both tab selection and requests to the same navigation policy");
        check(callIndex(method(screen, "isConfigsViewOpen"), COMPONENTS + "other/ConfigsViewComponent", "isActive") >= 0,
                "a fading config view no longer owns the selected tab");

        Map<TopTab, List<String>> expected = Map.of(
                TopTab.CONFIGS, List.of("-detail", "-COSMETICS", "-CHAT", "+CONFIGS"),
                TopTab.COSMETICS, List.of("-detail", "-CONFIGS", "-CHAT", "+COSMETICS"),
                TopTab.CHAT, List.of("-detail", "-CONFIGS", "-COSMETICS", "+CHAT"),
                TopTab.SETTINGS, List.of("-CONFIGS", "-COSMETICS", "-CHAT", "+SETTINGS"),
                TopTab.MODS, List.of("-detail", "-CONFIGS", "-COSMETICS", "-CHAT", "all"));
        for (TopTab from : TopTab.values()) {
            for (TopTab to : TopTab.values()) {
                TabViews views = new TabViews();
                if (from != TopTab.MODS) views.visible.add(from);
                views.navigation.request(to);
                check(views.events.equals(from == to ? List.of() : expected.get(to))
                                && views.navigation.active() == to,
                        "ordered tab transition with no work on reselection: " + from + " -> " + to);
                check(views.detailChecks == (from == TopTab.MODS && to == TopTab.MODS ? 1 : 0),
                        "only Mods reselection may trigger a locked-detail check: " + from + " -> " + to);
                check(views.navigation.moduleGridActive() == (to == TopTab.MODS),
                        "search is available only on the visible grid: " + from + " -> " + to);
            }
        }

        TabViews views = new TabViews();
        views.moduleOpen = true;
        check(!views.navigation.moduleGridActive(), "a module detail hides search despite the selected Mods tab");
        views.navigation.request(TopTab.MODS);
        check(!views.moduleOpen && views.navigation.moduleGridActive() && views.events.equals(expected.get(TopTab.MODS)),
                "clicking Mods inside a regular module returns to all modules");
        views.visible.addAll(List.of(TopTab.SETTINGS, TopTab.CHAT, TopTab.COSMETICS, TopTab.CONFIGS));
        for (TopTab top : List.of(TopTab.CONFIGS, TopTab.COSMETICS, TopTab.CHAT, TopTab.SETTINGS)) {
            check(views.navigation.active() == top, "external view changes respect tab priority: " + top);
            views.visible.remove(top);
        }
        check(views.navigation.active() == TopTab.MODS, "closing settings outside the tab bar restores Mods");
        for (TopTab panel : List.of(TopTab.CONFIGS, TopTab.COSMETICS, TopTab.CHAT)) {
            views.navigation.request(panel);
            views.events.clear();
            views.navigation.open(panel);
            check(views.events.equals(expected.get(panel)), "direct open refreshes the existing view: " + panel);
        }
    }

    private static void menuInputLifecycle() throws Exception {
        ClassNode menu = readClass(MENU + "MenuScreen");
        MethodNode removed = method(menu, "removed");
        check(callIndex(removed, menu.name, "closeMessengerView") >= 0
                        && callIndex(removed, COMPONENTS + "other/WaypointEditorModal", "close") >= 0,
                "screen replacement detaches the selected conversation and waypoint callbacks");
        check(callIndex(removed, MENU + "MenuFocus", "releaseTextFocus") >= 0
                        && callIndex(method(menu, "openModuleDetail"), MENU + "MenuFocus", "releaseTextFocus") >= 0
                        && menu.methods.stream().anyMatch(m -> m.name.startsWith("lambda$panel$")
                        && callIndex(m, MENU + "MenuFocus", "releaseTextFocus") >= 0),
                "hidden search and inline rename lose focus on removal, detail and panel navigation");
        check(callIndex(method(readClass(MENU + "MenuFocus"), "handleKey"), MENU + "MenuNavigation", "moduleGridActive") >= 0,
                "Ctrl+F cannot focus the hidden module search");
        check(callIndex(method(menu, "tick"), "net/minecraft/client/MinecraftClient", "isWindowFocused") >= 0,
                "losing window focus stops menu dragging even before a mouse release");
        check(callIndex(method(readClass(MENU + "MenuInputRouter"), "mouseScrolled"), menu.name, "activePage") >= 0
                        && callIndex(method(menu, "activePage"), COMPONENTS + "other/ConfigsViewComponent", "isActive") >= 0,
                "outgoing config animation cannot swallow scrolls on the newly selected tab");
    }

    private static void searchCategoryLifecycle() throws Exception {
        OfflineClasses loader = new OfflineClasses();
        ClassNode menu = readClass(MENU + "MenuScreen");
        ClassNode search = readClass(COMPONENTS + "other/SearchComponent");
        MethodNode keyboard = method(readClass(MENU + "MenuFocus"), "handleKey");
        // Keep the real screen category and search handlers without constructing the Minecraft UI.
        menu.superName = "java/lang/Object";
        menu.interfaces.clear();
        menu.fields.removeIf(f -> !Set.of("INSTANCE", "category").contains(f.name));
        menu.methods.removeIf(m -> !Set.of("getCategory", "setCategory").contains(m.name));
        menu.methods.add(constructor());
        Class<?> screen = loader.define(menu);
        Object instance = screen.getConstructor().newInstance();
        set(screen, null, "INSTANCE", instance);
        Field category = screen.getField("category");

        String parent = search.superName;
        search.superName = InputBase.class.getName().replace('.', '/');
        search.interfaces.clear();
        Set<String> retained = Set.of("mouseClicked", "keyPressed", "handleTextModification", "beginSearch",
                "clearFocus", "restoreCategoryIfEmpty", "setText", "getText", "clearSelection", "hasSelection",
                "selStart", "selEnd", "deleteSelectedText", "getPreviousCategory", "setPreviousCategory");
        search.methods.removeIf(m -> !retained.contains(m.name));
        for (MethodNode method : search.methods) {
            for (MethodInsnNode call : calls(method)) {
                if (call.owner.equals(parent)) call.owner = search.superName;
                if (call.owner.equals(search.name) && call.name.equals("copySelection")) {
                    method.instructions.set(call, new InsnNode(Opcodes.POP));
                }
            }
        }
        search.methods.add(constructor(search.superName));
        Class<?> type = loader.define(search);
        Object field = type.getConstructor().newInstance();
        Method key = type.getMethod("keyPressed", int.class, int.class, int.class);
        Method text = type.getMethod("setText", String.class);
        type.getMethod("setPreviousCategory", ModuleCategory.class).invoke(field, ModuleCategory.UTILITIES);
        for (String action : List.of("click", "Ctrl+F", "Ctrl+X", "Backspace")) {
            category.set(instance, ModuleCategory.SEARCH);
            text.invoke(field, "abc");
            set(type, null, "typing", true);
            if (action.equals("click") || action.equals("Ctrl+F")) {
                key.invoke(field, 257, 0, 0);
                check(category.get(instance) == ModuleCategory.SEARCH && !(boolean) type.getField("typing").get(null),
                        "Enter keeps nonempty search results after focus leaves");
                if (action.equals("click")) {
                    type.getMethod("mouseClicked", double.class, double.class, int.class).invoke(field, 5, 5, 0);
                } else {
                    check(callIndex(keyboard, search.name, "beginSearch") >= 0, "Ctrl+F starts a fresh search");
                    type.getMethod("beginSearch").invoke(field);
                }
            } else {
                key.invoke(field, 65, 0, 10);
                if (action.equals("Ctrl+X")) key.invoke(field, 88, 0, 10);
                else key.invoke(field, 259, 0, 0);
            }
            check(type.getMethod("getText").invoke(field).equals("") && (boolean) type.getField("typing").get(null)
                            && category.get(instance) == ModuleCategory.UTILITIES
                            && type.getMethod("getPreviousCategory").invoke(field) == ModuleCategory.UTILITIES,
                    action + " clears the query and restores the original grid while keeping search focused");
        }
        category.set(instance, ModuleCategory.SEARCH);
        set(type, field, "dragging", true);
        set(type, field, "lastClickTime", 123L);
        set(type, field, "selectionStart", 0);
        set(type, field, "selectionEnd", 2);
        type.getMethod("clearFocus").invoke(field);
        for (var expected : Map.of("dragging", false, "lastClickTime", 0L, "selectionStart", -1, "selectionEnd", -1).entrySet()) {
            Field state = type.getDeclaredField(expected.getKey());
            state.setAccessible(true);
            check(expected.getValue().equals(state.get(field)), "leaving search clears " + state.getName());
        }
        check(!(boolean) type.getField("typing").get(null) && category.get(instance) == ModuleCategory.UTILITIES,
                "navigation restores the category when leaving an empty search");
    }

    private static final class TabViews {
        final Set<TopTab> visible = EnumSet.noneOf(TopTab.class);
        final List<String> events = new ArrayList<>();
        boolean moduleOpen;
        int detailChecks;
        final MenuNavigation navigation = new MenuNavigation(
                panel(TopTab.CONFIGS), panel(TopTab.COSMETICS), panel(TopTab.CHAT),
                new MenuNavigation.Details(() -> visible.contains(TopTab.SETTINGS),
                        () -> { detailChecks++; return moduleOpen || visible.contains(TopTab.SETTINGS); },
                        () -> show(TopTab.SETTINGS),
                        () -> { events.add("-detail"); moduleOpen = false; visible.remove(TopTab.SETTINGS); }),
                () -> events.add("all"));

        private MenuNavigation.Panel panel(TopTab tab) {
            return new MenuNavigation.Panel(() -> visible.contains(tab), () -> show(tab),
                    () -> { events.add("-" + tab); visible.remove(tab); });
        }

        private void show(TopTab tab) {
            events.add("+" + tab);
            visible.add(tab);
        }
    }

    private static void panoramaGridBounds() {
        PanoramaGrid grid = new PanoramaGrid();
        grid.update(50, 420, 100, 170, 1, 90, 108, 10, 6, 20);
        check(PanoramaGrid.rows(0) == 0 && PanoramaGrid.rows(4) == 1 && PanoramaGrid.rows(5) == 2,
                "panoramas use four columns and no placeholder row");
        check(grid.cardX(0) == 65 && grid.rowY(0) == 80 && grid.indexAt(65, 100) == 0,
                "first visible pixel of a scrolled card remains interactive");
        check(grid.cardX(4) == 165 && grid.cardX(5) == 265 && grid.rowY(1) == 198,
                "two cards in a partial row are centered together");
        check(grid.indexAt(65, 200) == -1 && grid.indexAt(165, 198) == 4 && grid.indexAt(265, 198) == 5,
                "no phantom left column in the centered row");
        check(grid.indexAt(155, 100) == -1 && grid.indexAt(65, 188) == -1,
                "gaps after a card and after a row do not select anything");
        check(grid.contains(58, 100) && !grid.contains(462, 100) && !grid.contains(58, 270)
                        && grid.indexAt(165, 270) == -1 && grid.indexAt(65, 99) == -1,
                "scroll, hover and click exclude clipped pixels and the right and bottom edges");
        check(!grid.onDelete(0, 140, 90) && grid.onDelete(4, 238, 204)
                        && !grid.onDelete(4, 249, 204) && !grid.onDelete(4, 238, 215),
                "the ZIP cross uses the painted inset, size and viewport");
        grid.update(50, 420, 119.5F, 170, 1.5F, 90, 108, 10, 1, 0);
        check(grid.indexAt(280, 112) == -1 && grid.indexAt(280, 129) == 0 && grid.onDelete(0, 280, 129),
                "animated vertical offset and scaled cross apply to the same hit target");
        grid.update(50, 420, 100, 170, 1, 90, 108, 10, 0, 0);
        check(grid.indexAt(280, 129) == -1 && !grid.onDelete(0, 280, 129),
                "a search with no results leaves no interactive cards");
    }

    public static final class AccountOptions {
        public static boolean titleText = true;
        public static boolean titleButton = true;
    }

    public static final class IncompatibleAccountOptions {
        public static boolean titleText = true;
        public static final boolean titleButton = true;
    }

    private static void accountSwitcherLifecycle() {
        MainMenuIasOverrides overrides = new MainMenuIasOverrides();
        overrides.apply(AccountOptions.class.getName());
        check(!AccountOptions.titleText && !AccountOptions.titleButton, "IAS title widgets are hidden during a visit");
        overrides.apply(AccountOptions.class.getName());
        overrides.restore();
        check(AccountOptions.titleText && AccountOptions.titleButton, "resize keeps the original IAS options for removal");
        overrides.apply(IncompatibleAccountOptions.class.getName());
        check(IncompatibleAccountOptions.titleText, "a failed second IAS write restores the first option");
        overrides.apply(AccountOptions.class.getName());
        check(AccountOptions.titleText, "a failed IAS override is not retried on resize");
        overrides.restore();
        overrides.apply(AccountOptions.class.getName());
        check(!AccountOptions.titleText, "a new visit can try IAS again");
        overrides.restore();
    }

    private static void moduleViewportBounds() throws Exception {
        float menuX = 100.0F, menuY = 40.0F, menuWidth = 462.0F, menuHeight = 300.0F;
        float gridX = MenuLayout.moduleGridX(menuX);
        float gridY = MenuLayout.moduleGridY(menuY);
        float gridRight = gridX + MenuLayout.moduleGridWidth(menuWidth);
        float gridBottom = gridY + MenuLayout.moduleGridHeight(menuHeight);
        check(!MenuLayout.containsModuleGridPoint(menuX, menuY, menuWidth, menuHeight,
                        gridX + 1, gridY - 0.01),
                "category chips above the grid scissor cannot hover a module underneath");
        check(MenuLayout.containsModuleGridPoint(menuX, menuY, menuWidth, menuHeight, gridX, gridY),
                "the scissor's top-left edge remains an included module hit point");
        check(!MenuLayout.containsModuleGridPoint(menuX, menuY, menuWidth, menuHeight, gridRight, gridY + 1)
                        && !MenuLayout.containsModuleGridPoint(menuX, menuY, menuWidth, menuHeight, gridX + 1, gridBottom),
                "the module hitbox excludes the scissor's right and bottom edges");

        ClassNode module = readClass(COMPONENTS + "module/ModuleComponent");
        List<MethodInsnNode> hoverCalls = calls(method(module, "isHover"));
        check(hoverCalls.stream().anyMatch(call -> call.owner.equals("vorga/phazeclient/implement/menu/MenuLayout")
                        && call.name.equals("containsModuleGridPoint"))
                        && hoverCalls.stream().anyMatch(call -> call.owner.equals(MENU + "MenuScreen")
                        && call.name.equals("isCategoryTabAt")),
                "module hover respects both the real grid clip and exact category-chip bounds");
        ClassNode menu = readClass(MENU + "MenuScreen");
        ClassNode categories = readClass(COMPONENTS + "other/CategoryContainerComponent");
        ClassNode category = readClass(COMPONENTS + "category/CategoryComponent");
        check(callIndex(method(menu, "isCategoryTabAt"), categories.name, "isCategoryTabHover") >= 0
                        && callIndex(method(categories, "isCategoryTabHover"), category.name, "isTabHover") >= 0
                        && callIndex(method(category, "isTabHover"), "vorga/phazeclient/base/util/math/MathUtil",
                        "isHovered") >= 0,
                "tab suppression uses each painted chip's own hitbox, not an expanded row area");
        for (String animationMethod : List.of("preUpdateAnimations", "renderImmediate", "renderOptionsRow")) {
            check(calls(method(module, animationMethod)).stream().anyMatch(call -> call.name.equals("isHover")),
                    "smooth card/row hover is gated by the visible viewport: " + animationMethod);
        }
    }

    private static void nativeInputContracts() throws Exception {
        ClassNode menu = readClass(MENU + "MenuScreen");
        for (String[] signature : new String[][]{
                {"mouseClicked", "(Lnet/minecraft/client/gui/Click;Z)Z"},
                {"mouseReleased", "(Lnet/minecraft/client/gui/Click;)Z"},
                {"mouseDragged", "(Lnet/minecraft/client/gui/Click;DD)Z"},
                {"keyPressed", "(Lnet/minecraft/client/input/KeyInput;)Z"},
                {"keyReleased", "(Lnet/minecraft/client/input/KeyInput;)Z"},
                {"charTyped", "(Lnet/minecraft/client/input/CharInput;)Z"}}) {
            check(menu.methods.stream().anyMatch(method -> method.name.equals(signature[0])
                    && method.desc.equals(signature[1])), "1.21.11 input contract: " + signature[0]);
        }
        ClassNode button = readClass(MENU + "MainMenuScreen$MainMenuButtonWidget");
        check(method(button, "onPress").desc.equals("(Lnet/minecraft/client/input/AbstractInput;)V"),
                "main-menu logging preserves the native button input contract");
    }

    private static void checkTargets(MenuLayers.Modal modal, boolean popup, MenuLayers.Target keys, MenuLayers.Target pointer) {
        var layers = new MenuLayers(modal, popup);
        check(layers.keyboard() == keys && layers.pointer() == pointer, "focus and hit testing for " + layers);
    }

    private static void modalAndSelectContracts() throws Exception {
        ClassNode layers = readClass(MENU + "MenuLayers");
        MethodNode read = method(layers, "read");
        int config = callIndex(read, COMPONENTS + "other/ConfigShareModalComponent", "shouldRender");
        int waypoint = callIndex(read, COMPONENTS + "other/WaypointEditorModal", "shouldRender");
        check(config >= 0 && waypoint > config && callIndex(read, WINDOWS + "WindowManager", "hasVisibleWindows") > waypoint,
                "modal visibility is checked from the front, including closing animations");
        for (boolean popup : List.of(false, true)) {
            checkTargets(MenuLayers.Modal.CONFIG, popup, MenuLayers.Target.CONFIG, MenuLayers.Target.CONFIG);
            checkTargets(MenuLayers.Modal.FADING, popup, MenuLayers.Target.BLOCKED, MenuLayers.Target.BLOCKED);
        }
        checkTargets(MenuLayers.Modal.WAYPOINT, false, MenuLayers.Target.WAYPOINT, MenuLayers.Target.WAYPOINT);
        checkTargets(MenuLayers.Modal.WAYPOINT, true, MenuLayers.Target.WAYPOINT, MenuLayers.Target.WINDOW);
        checkTargets(MenuLayers.Modal.NONE, true, MenuLayers.Target.WINDOW, MenuLayers.Target.WINDOW);
        checkTargets(MenuLayers.Modal.NONE, false, MenuLayers.Target.CONTENT, MenuLayers.Target.CONTENT);
        for (String event : List.of("mouseClicked", "mouseReleased", "mouseDragged", "mouseScrolled",
                "handleKey", "keyReleased", "charTyped")) {
            ClassNode router = readClass(MENU + (event.startsWith("mouse") ? "MenuInputRouter" : "MenuFocus"));
            MethodNode handler = method(router, event);
            int guard = callIndex(handler, layers.name, "read");
            check(guard >= 0, "input checks modal visibility through fade-out: " + event);
            for (String lowerLayer : List.of(WINDOWS + "WindowManager", COMPONENTS + "other/ModuleDetailComponent",
                    COMPONENTS + "other/BackgroundComponent", MENU + "components/AbstractComponent")) {
                int lowerCall = firstOwnerIndex(handler, lowerLayer);
                check(lowerCall < 0 || guard < lowerCall, "modal precedes lower-layer input: " + event);
            }
        }
        ClassNode select = readClass(SETTINGS + "select/SelectComponent");
        MethodNode selector = method(select, "renderArrowSelector");
        check(callIndex(selector, SETTINGS + "SettingLabel", "renderMsdf") >= 0,
                "long select values use the shared faded marquee");
        check(calls(selector).stream().filter(call -> call.name.equals("renderSlidingValue")).count() == 2,
                "both transition values are drawn inside the selector viewport");
        check(callIndex(selector, "vorga/phazeclient/base/util/render/ScissorManager", "push") >= 0
                        && callIndex(selector, "vorga/phazeclient/base/util/render/ScissorManager", "pop") >= 0
                        && !selector.tryCatchBlocks.isEmpty(),
                "select transition clipping restores its parent clip even on failure");
        ClassNode windows = readClass(WINDOWS + "WindowManager");
        check(callIndex(method(windows, "render"), windows.name, "setInteractiveWindow") >= 0
                        && callIndex(method(windows, "clear"), windows.name, "setInteractiveWindow") >= 0
                        && callIndex(method(windows, "setInteractiveWindow"), WINDOWS + "AbstractWindow", "mouseReleased") >= 0,
                "changing the interactive window releases the previous drag");
        check(callIndex(method(windows, "renderWindowHoverDescriptions"), windows.name, "topVisibleWindow") >= 0,
                "only the top visible window supplies hover descriptions");
    }

    private static void startupAndSettingsContracts() throws Exception {
        ClassNode menu = readClass(MENU + "MenuScreen");
        MethodNode open = method(menu, "openGui");
        check(callIndex(open, "vorga/phazeclient/api/system/animation/Animation", "reset")
                        > callIndex(open, "net/minecraft/client/MinecraftClient", "setScreen"),
                "screen initialization cannot consume the first opening animation");
        MethodNode warmup = method(menu, "prewarmCategory");
        check(!warmup.tryCatchBlocks.isEmpty() && callIndex(warmup, menu.name, "render") >= 0,
                "category warmup renders with exception-safe state restoration");
        ClassNode category = readClass(COMPONENTS + "category/CategoryComponent");
        check(category.methods.stream().anyMatch(method -> callIndex(method,
                        "vorga/phazeclient/api/system/cache/ModuleOrderCache", "sorted") >= 0),
                "category construction uses the shared module order cache");
        check(callIndex(method(category, "render"), menu.name, "isStartupWarmup") >= 0,
                "warmup includes offscreen module cards");
        ClassNode detail = readClass(COMPONENTS + "other/ModuleDetailComponent");
        for (String event : List.of("open", "closeDetail")) {
            check(callIndex(method(detail, event), detail.name, "clearTextFocus") >= 0,
                    "detail navigation clears text focus: " + event);
        }
        check(callIndex(method(detail, "mouseClicked"), SETTINGS + "TextComponent", "clearFocusIfOutside") >= 0,
                "clicks outside an input clear its focus before another setting handles the click");
        check(callIndex(method(detail, "renderHeader"), detail.name, "hasBackButton") >= 0
                        && callIndex(method(detail, "mouseClicked"), detail.name, "hasBackButton") >= 0,
                "Settings hides both the Back drawing and its hit target");
        ClassNode ui = readClass(MENU + "MenuUiSettings");
        check(ui.fields.stream().anyMatch(field -> field.name.equals("customLoadingScreenEnabled")
                        && (field.access & Opcodes.ACC_VOLATILE) != 0),
                "loading-screen bootstrap state is volatile");
        check(calls(method(ui, "isCustomLoadingScreenEnabled")).isEmpty(),
                "loading-screen bootstrap lookup cannot initialize modules or config");
        check(ui.fields.stream().anyMatch(field -> field.name.equals("MAX_GUI_SCALE") && Float.valueOf(1.5F).equals(field.value)),
                "GUI scale is capped at 1.5");
        ClassNode group = readClass(SETTINGS + "GroupComponent");
        check(group.methods.stream().flatMap(method -> calls(method).stream())
                        .noneMatch(call -> call.owner.endsWith("WorldColorGroupWindow") || call.name.equals("isColorPickerStyleWindow")),
                "generic groups no longer contain AdvancedWorldColor UI branches");
    }

    private static void visibleWindowOrder() throws Exception {
        ClassNode manager = readClass(WINDOWS + "WindowManager");
        manager.superName = "java/lang/Object";
        manager.interfaces.clear();
        manager.fields.removeIf(field -> !field.name.equals("windows"));
        manager.methods.removeIf(method -> !Set.of("topVisibleWindow", "hasVisibleWindows", "keyPressed", "keyReleased",
                "charTyped", "windowAt", "mouseClicked", "mouseDragged", "mouseReleased", "mouseScrolled", "closeAll").contains(method.name));
        String originalWindow = WINDOWS + "AbstractWindow";
        String stubWindow = WindowStub.class.getName().replace('.', '/');
        for (MethodNode method : manager.methods) {
            method.desc = method.desc.replace(originalWindow, stubWindow);
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof TypeInsnNode type && type.desc.equals(originalWindow)) type.desc = stubWindow;
                if (instruction instanceof MethodInsnNode call) {
                    if (call.owner.equals(originalWindow)) call.owner = stubWindow;
                    call.desc = call.desc.replace(originalWindow, stubWindow);
                }
            }
        }
        manager.methods.add(constructor());
        Class<?> type = new OfflineClasses().define(manager);
        Object instance = type.getConstructor().newInstance();
        List<WindowStub> windows = new ArrayList<>();
        set(type, instance, "windows", windows);
        Method top = type.getDeclaredMethod("topVisibleWindow");
        top.setAccessible(true);
        check(!(boolean) type.getMethod("hasVisibleWindows").invoke(instance), "empty window manager is not modal");
        WindowStub lower = new WindowStub(false);
        WindowStub fading = new WindowStub(false);
        WindowStub finished = new WindowStub(true);
        windows.add(lower);
        windows.add(fading);
        windows.add(finished);
        check(top.invoke(instance) == fading, "finished windows are skipped, fading windows still own the top layer");
        Method shortcut = type.getMethod("keyPressed", int.class, int.class, int.class);
        check((boolean) shortcut.invoke(instance, 86, 0, 2) && lower.shortcuts == 0 && fading.shortcuts == 1
                        && finished.shortcuts == 0, "only the top visible window receives keyboard shortcuts");
        Method releaseKey = type.getMethod("keyReleased", int.class, int.class, int.class);
        Method character = type.getMethod("charTyped", int.class, int.class);
        Method scroll = type.getMethod("mouseScrolled", double.class, double.class, double.class);
        Method click = type.getMethod("mouseClicked", double.class, double.class, int.class);
        Method drag = type.getMethod("mouseDragged", double.class, double.class, int.class, double.class, double.class);
        Method release = type.getMethod("mouseReleased", double.class, double.class, int.class);
        releaseKey.invoke(instance, 86, 0, 2);
        character.invoke(instance, 97, 0);
        scroll.invoke(instance, 5, 5, 1);
        click.invoke(instance, 5, 5, 0);
        drag.invoke(instance, 200, 200, 0, 5, 6);
        release.invoke(instance, 200, 200, 0);
        check(fading.events.equals(List.of("up", "char", "scroll", "click", "drag", "release"))
                        && lower.events.isEmpty() && finished.events.isEmpty(),
                "one window receives input, including drag and release outside its bounds");
        fading.closing = true;
        check((boolean) click.invoke(instance, 5, 5, 0) && (boolean) scroll.invoke(instance, 5, 5, 1)
                        && (boolean) character.invoke(instance, 97, 0) && (boolean) releaseKey.invoke(instance, 86, 0, 2)
                        && fading.events.size() == 6 && lower.events.isEmpty(), "fade absorbs clicks, scroll and text");
        check((boolean) shortcut.invoke(instance, 86, 0, 2) && lower.shortcuts == 0 && fading.shortcuts == 1,
                "closing popup keeps input from reaching either layer");
        fading.finished = true;
        check(top.invoke(instance) == lower, "the next visible window becomes top after fade completion");
        WindowStub upper = new WindowStub(false);
        upper.left = 10;
        windows.add(upper);
        check((boolean) click.invoke(instance, 5, 5, 0) && top.invoke(instance) == lower
                        && lower.events.equals(List.of("click")), "clicking an exposed window raises it");
        check(!(boolean) click.invoke(instance, 99, 99, 0) && lower.closing && upper.closing,
                "outside click dismisses the stack and continues to the editor");
        upper.finished = true;
        lower.finished = true;
        check(!(boolean) type.getMethod("hasVisibleWindows").invoke(instance)
                        && !(boolean) shortcut.invoke(instance, 86, 0, 2), "finished fades no longer block the menu");
    }

    private static void nestedGroups() throws Exception {
        var leaf = new GroupSetting("leaf", "leaf");
        var child = new GroupSetting("child", "child").settings(leaf);
        var parent = new GroupSetting("parent", "parent").settings(child);
        var manager = new WindowManager();
        var root = new GroupWindow(parent);
        var nested = new GroupWindow(child);
        var deepest = new GroupWindow(leaf);
        var unrelated = new GroupWindow(new GroupSetting("leaf", "leaf"));
        manager.add(root);
        manager.add(nested);
        manager.add(deepest);
        manager.add(unrelated);
        manager.closeChildGroups(parent);
        check(nested.isClosing() && deepest.isClosing() && !root.isClosing() && !unrelated.isClosing(),
                "closing descendants respects setting identity even for identical names");
        check(manager.findGroup(leaf) == deepest && manager.getWindows().size() == 4,
                "closing groups stay registered until the fade ends");

        var input = new TextComponent(new TextSetting("field", "field"));
        root.getComponents().add(input);
        set(TextComponent.class, input, "myActivationId", 0);
        set(TextComponent.class, input, "typing", true);
        root.size(137, 100);
        check(input.isTyping() && root.mouseClicked(15, 10, 0) && !input.isTyping(),
                "dragging a group by its header clears text focus");
        root.mouseReleased(200, 200, 0);
    }

    private static void textFocusAndCompletion() throws Exception {
        ClassNode text = readClass(SETTINGS + "TextComponent");
        String originalParent = text.superName;
        text.superName = InputBase.class.getName().replace('.', '/');
        text.interfaces.clear();
        Set<String> retained = Set.of("hasTypingFocus", "isTyping", "clearFocus", "keyPressed", "charTyped",
                "persistCompletionText", "hasSelection", "replaceText", "deleteSelectedText", "clearSelection",
                "getStartOfSelection", "getEndOfSelection", "selectAllText", "handleTextModification", "moveCursor",
                "updateSelectionAfterCursorMove");
        text.methods.removeIf(method -> !retained.contains(method.name));
        for (MethodNode method : text.methods) {
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode call)) continue;
                if (call.owner.equals(originalParent)) call.owner = text.superName;
                if (call.owner.equals(text.name) && Set.of("pasteFromClipboard", "copyToClipboard").contains(call.name)) {
                    method.instructions.set(call, new InsnNode(Opcodes.POP));
                }
            }
        }
        text.methods.add(constructor(text.superName));
        Class<?> type = new OfflineClasses().define(text);
        Method key = type.getMethod("keyPressed", int.class, int.class, int.class);
        Method typed = type.getMethod("charTyped", int.class, int.class);
        TextSetting setting = new TextSetting("test", "test") {
            @Override public List<String> getTabCompletions() { return List.of("{player}", "{ping}"); }
        }.setText("{p").setMax(30);
        Object field = type.getConstructor().newInstance();
        set(type, null, "ACTIVE_TEXT_COMPONENT_ID", 2);
        set(type, field, "myActivationId", 2);
        set(type, field, "setting", setting);
        set(type, field, "completion", new BraceCompletion());
        set(type, field, "typing", true);
        set(type, field, "text", "{p");
        set(type, field, "cursorPosition", 2);
        set(type, field, "selectionStart", -1);
        set(type, field, "selectionEnd", -1);
        check((boolean) key.invoke(field, 86, 0, 10) && (boolean) key.invoke(field, 67, 0, 10),
                "focused settings own clipboard shortcuts before a module paste");
        check((boolean) key.invoke(field, 258, 0, 0) && setting.getText().equals("{player}"),
                "Tab completes and persists the focused template immediately");
        check((boolean) key.invoke(field, 258, 0, 1) && setting.getText().equals("{ping}"),
                "Shift+Tab cycles the same completion prefix backwards");
        set(type, null, "ACTIVE_TEXT_COMPONENT_ID", 3);
        check(!(boolean) typed.invoke(field, 'X', 0) && setting.getText().equals("{ping}"),
                "a stale typing flag cannot edit a field after another input claims focus");
        set(type, null, "ACTIVE_TEXT_COMPONENT_ID", 2);
        check((boolean) key.invoke(field, 256, 0, 0) && !(boolean) type.getMethod("isTyping").invoke(field),
                "Escape first clears template focus and consumes the event");
        set(type, field, "typing", true);
        set(type, field, "text", "abc");
        set(type, field, "cursorPosition", 3);
        set(type, field, "selectionStart", 0);
        set(type, field, "selectionEnd", 3);
        setting.setMax(3);
        check((boolean) typed.invoke(field, 'Z', 0) && setting.getText().equals("Z"),
                "typing replaces selected text even when the old value was at maximum length");
        check((boolean) typed.invoke(field, 0x1F600, 0) && setting.getText().equals("Z😀"), "supplementary input remains intact");
        key.invoke(field, 263, 0, 1);
        typed.invoke(field, 0x1F601, 0);
        check(setting.getText().equals("Z😁"), "Shift+Left selects one whole code point");
        key.invoke(field, 259, 0, 0);
        check(setting.getText().equals("Z"), "Backspace deletes one whole code point");
        check(!(boolean) typed.invoke(field, '\n', 0) && setting.getText().equals("Z"),
                "single-line text fields reject control characters");
    }

    private static void clipboardContracts() throws Exception {
        ClassNode menu = readClass(MENU + "MenuFocus");
        ClassNode card = readClass(COMPONENTS + "module/ModuleComponent");
        check(calls(method(menu, "handleKey")).stream().filter(call -> call.owner.equals(menu.name)
                        && call.name.equals("routeClipboard")).count() == 1,
                "the screen owns a single clipboard route for Ctrl/Cmd+C and Ctrl/Cmd+V");
        check(card.methods.stream().flatMap(handler -> calls(handler).stream()).noneMatch(call ->
                        call.name.contains("Clipboard") || call.name.equals("preparePaste")),
                "prewarmed module cards do not read the clipboard or reapply a paste");
        MethodNode route = method(menu, "routeClipboard");
        check(callIndex(route, COMPONENTS + "other/SearchComponent", "pasteText") >= 0
                        && callIndex(route, MENU + "ModuleClipboard", "paste") >= 0,
                "search text and module imports share the screen clipboard owner");
        for (String[] target : new String[][]{
                {SETTINGS + "TextComponent", "pasteFromClipboard"},
                {MENU + "ModuleClipboard", "readMinecraft"}}) {
            ClassNode component = readClass(target[0]);
            check(callIndex(method(component, target[1]), "net/minecraft/client/Keyboard", "getClipboard") >= 0,
                    "paste uses Minecraft's format-unavailable handling: " + target[0]);
            check(component.methods.stream().flatMap(method -> calls(method).stream()).noneMatch(call ->
                            call.owner.equals("org/lwjgl/glfw/GLFW") && call.name.equals("glfwGetClipboardString")),
                    "non-text clipboard cannot reach the raw GLFW error logger: " + target[0]);
        }
    }

    public static class InputBase {
        public float x, y, width = 82, height = 14;
        public boolean keyPressed(int key, int scan, int modifiers) { return false; }
        public boolean charTyped(int character, int modifiers) { return false; }
    }

    public static final class WindowStub {
        public boolean finished;
        public boolean closing;
        public int shortcuts;
        public int left;
        public final List<String> events = new ArrayList<>();
        public boolean isHovered(double x, double y) { return x >= left && x < 20 && y >= 0 && y < 20; }
        public boolean mouseClicked(double x, double y, int button) { return events.add("click"); }
        public boolean mouseScrolled(double x, double y, double amount) { return events.add("scroll"); }
        public boolean mouseDragged(double x, double y, int button, double dx, double dy) { return events.add("drag"); }
        public boolean mouseReleased(double x, double y, int button) { return events.add("release"); }
        public boolean charTyped(int code, int modifiers) { return events.add("char"); }
        public boolean keyReleased(int key, int scan, int modifiers) { return events.add("up"); }
        public void startCloseAnimation() { closing = true; }
        public boolean isClosing() { return closing; }
        public boolean keyPressed(int key, int scan, int modifiers) { shortcuts++; return false; }
        public WindowStub(boolean finished) { this.finished = finished; }
        public boolean isCloseAnimationFinished() { return finished; }
    }

    private static MethodNode constructor() { return constructor("java/lang/Object"); }

    private static MethodNode constructor(String parent) {
        MethodNode constructor = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        constructor.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, parent, "<init>", "()V", false));
        constructor.instructions.add(new InsnNode(Opcodes.RETURN));
        return constructor;
    }

    private static void set(Class<?> type, Object instance, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream stream = MenuV12Checks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (stream == null) throw new AssertionError("Missing class: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    private static MethodNode method(ClassNode type, String name) {
        return type.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) result.add(call);
        }
        return result;
    }

    private static int callIndex(MethodNode method, String owner, String name) {
        List<MethodInsnNode> calls = calls(method);
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).owner.equals(owner) && calls.get(i).name.equals(name)) return i;
        }
        return -1;
    }

    private static int firstOwnerIndex(MethodNode method, String owner) {
        List<MethodInsnNode> calls = calls(method);
        for (int i = 0; i < calls.size(); i++) {
            MethodInsnNode call = calls.get(i);
            if (call.owner.equals(owner) && (call.name.startsWith("mouse") || call.name.startsWith("key")
                    || call.name.equals("charTyped") || call.name.equals("closeAll"))) return i;
        }
        return -1;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static final class OfflineClasses extends ClassLoader {
        OfflineClasses() { super(MenuV12Checks.class.getClassLoader()); }
        Class<?> define(ClassNode node) {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            byte[] bytes = writer.toByteArray();
            return defineClass(node.name.replace('/', '.'), bytes, 0, bytes.length);
        }
    }
}
