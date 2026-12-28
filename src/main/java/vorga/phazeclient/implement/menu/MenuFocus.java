package vorga.phazeclient.implement.menu;

import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.other.SearchComponent;
import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;

/** Keyboard focus is derived from live views so navigation cannot leave a hidden input owner. */
final class MenuFocus {
    private final MenuScreen menu;
    private final MenuNavigation navigation;
    private final ModuleClipboard clipboard = new ModuleClipboard();

    MenuFocus(MenuScreen menu, MenuNavigation navigation) {
        this.menu = menu;
        this.navigation = navigation;
    }

    void releaseTextFocus() {
        clearContentFocus();
        menu.getBackgroundComponent().cancelRename();
    }

    void clearContentFocus() {
        menu.getSearchComponent().clearFocus();
        menu.getModuleDetailComponent().clearTextFocus();
    }

    private AbstractComponent keyboardOwner(MenuLayers.Target target) {
        return switch (target) {
            case CONFIG -> menu.getConfigShareModal();
            case WAYPOINT -> menu.getWaypointEditor();
            case WINDOW -> WindowManager.INSTANCE;
            case BLOCKED -> null;
            case CONTENT -> {
                var page = menu.activePage();
                if (page != null) yield page;
                if (menu.getBackgroundComponent().isEditingConfigName()) yield menu.getBackgroundComponent();
                if (menu.getModuleDetailComponent().isOpen()) yield menu.getModuleDetailComponent();
                if (SearchComponent.typing) yield menu.getSearchComponent();
                yield menu.getCategoryContainerComponent();
            }
        };
    }

    boolean keyPressed(KeyInput input) {
        return handleKey(input, clipboard);
    }

    boolean handleKey(KeyInput input, ModuleClipboard source) {
        int key = input.key();
        var target = MenuLayers.read(menu).keyboard();
        if (target == MenuLayers.Target.BLOCKED) return true;
        if (target == MenuLayers.Target.WINDOW && key == GLFW.GLFW_KEY_ESCAPE) return menu.beginClose();
        var owner = keyboardOwner(target);
        if (target == MenuLayers.Target.CONTENT) {
            if ((key == GLFW.GLFW_KEY_C || key == GLFW.GLFW_KEY_V) && input.hasCtrlOrCmd()) {
                routeClipboard(input, source, owner);
                return true;
            }
            if (key == GLFW.GLFW_KEY_F && input.hasCtrlOrCmd() && owner == menu.getCategoryContainerComponent()
                    && navigation.moduleGridActive()) {
                menu.getSearchComponent().beginSearch();
                return true;
            }
        }
        if (owner == menu.getCategoryContainerComponent() && key == GLFW.GLFW_KEY_ESCAPE) return menu.beginClose();
        if (owner.keyPressed(key, input.scancode(), input.modifiers()) || target != MenuLayers.Target.CONTENT) return true;
        if (key == GLFW.GLFW_KEY_ESCAPE) return menu.beginClose();
        return owner != menu.getCategoryContainerComponent();
    }

    boolean keyReleased(KeyInput input) {
        var owner = keyboardOwner(MenuLayers.read(menu).keyboard());
        return owner == null || owner.keyReleased(input.key(), input.scancode(), input.modifiers())
                || owner != menu.getCategoryContainerComponent();
    }

    boolean charTyped(int codepoint, int modifiers) {
        var owner = keyboardOwner(MenuLayers.read(menu).keyboard());
        return owner == null || owner.charTyped(codepoint, modifiers) || owner != menu.getCategoryContainerComponent();
    }

    private void routeClipboard(KeyInput input, ModuleClipboard source, AbstractComponent owner) {
        int key = input.key();
        boolean paste = key == GLFW.GLFW_KEY_V;
        var detail = menu.getModuleDetailComponent();
        if (owner == menu.getSearchComponent()) {
            if (paste) menu.getSearchComponent().pasteText(source.readText());
            else owner.keyPressed(key, input.scancode(), input.modifiers());
        } else if (owner == detail) {
            if (detail.keyPressedOnSetting(key, input.scancode(), input.modifiers())) return;
            var module = detail.getModule();
            if (paste) source.paste(id -> module.getIdentifier().equals(id) ? module : null);
            else source.copy(module);
        } else if (owner == menu.getCategoryContainerComponent()) {
            var active = menu.getCategoryContainerComponent().activeCategory();
            if (active == null || active.keyPressed(key, input.scancode(), input.modifiers())) return;
            if (paste) source.paste(active::moduleById);
            else source.copy(active.hoveredModule());
        } else {
            owner.keyPressed(key, input.scancode(), input.modifiers());
        }
    }
}
