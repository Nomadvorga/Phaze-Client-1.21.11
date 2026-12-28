package vorga.phazeclient.implement.menu;

import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;

/** Modal fades still block input. A waypoint's color picker takes the pointer, not its text focus. */
record MenuLayers(Modal modal, boolean windows) {
    enum Modal { NONE, CONFIG, WAYPOINT, FADING }
    enum Target { CONTENT, CONFIG, WAYPOINT, WINDOW, BLOCKED }

    static MenuLayers read(MenuScreen menu) {
        var config = menu.getConfigShareModal();
        var waypoint = menu.getWaypointEditor();
        Modal modal = Modal.NONE;
        if (config.shouldRender()) modal = config.isOpen() ? Modal.CONFIG : Modal.FADING;
        else if (waypoint.shouldRender()) modal = waypoint.isOpen() ? Modal.WAYPOINT : Modal.FADING;
        return new MenuLayers(modal, WindowManager.INSTANCE.hasVisibleWindows());
    }

    Target keyboard() {
        return switch (modal) {
            case CONFIG -> Target.CONFIG;
            case WAYPOINT -> Target.WAYPOINT;
            case FADING -> Target.BLOCKED;
            case NONE -> windows ? Target.WINDOW : Target.CONTENT;
        };
    }

    Target pointer() {
        return modal == Modal.WAYPOINT && windows ? Target.WINDOW : keyboard();
    }
}
