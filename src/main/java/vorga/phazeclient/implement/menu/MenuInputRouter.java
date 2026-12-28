package vorga.phazeclient.implement.menu;

import net.minecraft.client.gui.Click;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.multiselect.MultiSelectComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.select.SelectComponent;
import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;

/** Hit tests and component deltas use menu coordinates. Moving the menu uses the original pointer. */
final class MenuInputRouter {
    private final MenuScreen menu;
    private final MenuFocus focus;
    private final WindowManager windows = WindowManager.INSTANCE;

    MenuInputRouter(MenuScreen menu, MenuFocus focus) {
        this.menu = menu;
        this.focus = focus;
    }

    boolean mouseClicked(Click click, double x, double y) {
        int button = click.button();
        var layers = MenuLayers.read(menu);
        if (layers.modal() == MenuLayers.Modal.FADING) return true;
        if (layers.modal() == MenuLayers.Modal.CONFIG) {
            menu.fit(menu.getConfigShareModal()).mouseClicked(x, y, button);
            return true;
        }
        // An outside click dismisses popups and continues to the underlying editor or page.
        if (windows.mouseClicked(x, y, button)) {
            if (layers.modal() == MenuLayers.Modal.NONE && menu.getModuleDetailComponent().isOpen()) closeDropdownsOutside(x, y);
            return true;
        }
        if (layers.modal() == MenuLayers.Modal.WAYPOINT) {
            menu.getWaypointEditor().mouseClicked(x, y, button);
            return true;
        }
        if (menu.getBackgroundComponent().mouseClicked(x, y, button)) {
            focus.clearContentFocus();
            return true;
        }
        var page = menu.activePage();
        if (shouldStartMenuDrag(x, y, button, page)) {
            menu.beginDrag(click);
            return true;
        }
        if (page != null) {
            menu.fit(page).mouseClicked(x, y, button);
            return true;
        }
        var detail = menu.getModuleDetailComponent();
        boolean detailOpen = detail.isOpen();
        if (detailOpen) detail.mouseClicked(x, y, button);
        else if (menu.getSearchComponent().mouseClicked(x, y, button)
                || menu.getCategoryContainerComponent().mouseClicked(x, y, button)) return true;
        closeDropdownsOutside(x, y);
        return detailOpen;
    }

    private static void closeDropdownsOutside(double x, double y) {
        SelectComponent.handleGlobalClick(x, y);
        MultiSelectComponent.handleGlobalClick(x, y);
    }

    private boolean shouldStartMenuDrag(double x, double y, int button, AbstractComponent page) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || !MathUtil.isHovered(x, y, menu.x, menu.y, menu.width, menu.height)
                || menu.getConfigsView().isPopupOpen() || menu.getBackgroundComponent().isInteractiveHover(x, y)) return false;
        if (y < menu.y + MenuLayout.HEADER_HEIGHT) return true;
        if (page != null) return false;
        var detail = menu.getModuleDetailComponent();
        if (detail.isOpen()) return !detail.isInteractiveHover(x, y);
        return !menu.getSearchComponent().isHover(x, y) && !menu.getCategoryContainerComponent().isInteractiveHover(x, y);
    }

    boolean mouseReleased(double x, double y, int button) {
        var layers = MenuLayers.read(menu);
        if (layers.pointer() == MenuLayers.Target.WINDOW && windows.mouseReleased(x, y, button)) return true;
        if (layers.modal() != MenuLayers.Modal.NONE) return true;
        var owner = contentOwner();
        if (owner != null) {
            owner.mouseReleased(x, y, button);
            return true;
        }
        menu.getSearchComponent().mouseReleased(x, y, button);
        menu.getCategoryContainerComponent().mouseReleased(x, y, button);
        return layers.windows();
    }

    boolean mouseDragged(Click click, double x, double y, double dx, double dy) {
        int button = click.button();
        var layers = MenuLayers.read(menu);
        if (layers.modal() == MenuLayers.Modal.NONE && menu.isMenuDragging()) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) menu.moveDrag(click);
            return true;
        }
        if (layers.pointer() == MenuLayers.Target.WINDOW && windows.mouseDragged(x, y, button, dx, dy)) return true;
        if (layers.modal() != MenuLayers.Modal.NONE) return true;
        var owner = contentOwner();
        if (owner != null) {
            owner.mouseDragged(x, y, button, dx, dy);
            return true;
        }
        return menu.getSearchComponent().mouseDragged(x, y, button, dx, dy)
                || menu.getCategoryContainerComponent().mouseDragged(x, y, button, dx, dy);
    }

    boolean mouseScrolled(double x, double y, double amount) {
        var layers = MenuLayers.read(menu);
        if (layers.pointer() == MenuLayers.Target.WINDOW && windows.mouseScrolled(x, y, amount)) return true;
        if (layers.modal() != MenuLayers.Modal.NONE) return true;
        var page = menu.activePage();
        if (page != null) {
            menu.fit(page).mouseScrolled(x, y, amount);
            return true;
        }
        if (menu.fit(menu.getBackgroundComponent()).mouseScrolled(x, y, amount)) return true;
        if (!menu.getModuleDetailComponent().isOpen()) return menu.getCategoryContainerComponent().mouseScrolled(x, y, amount);
        menu.getModuleDetailComponent().mouseScrolled(x, y, amount);
        return true;
    }

    private AbstractComponent contentOwner() {
        var page = menu.activePage();
        if (page != null) return page;
        var detail = menu.getModuleDetailComponent();
        return detail.isOpen() ? detail : null;
    }
}
