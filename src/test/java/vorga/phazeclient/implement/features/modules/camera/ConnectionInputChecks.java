package vorga.phazeclient.implement.features.modules.camera;

import static org.lwjgl.glfw.GLFW.*;

public final class ConnectionInputChecks {
    public static void main(String[] args) {
        Zoom zoom = Zoom.getInstance();
        check(!zoom.route(GLFW_KEY_UNKNOWN, GLFW_PRESS, true));
        for (int code : new int[]{ GLFW_KEY_C, GLFW_MOUSE_BUTTON_4 }) {
            zoom.keybind.setKey(code);
            zoom.hold.setValue(true);
            check(!zoom.route(code, GLFW_PRESS, false));
            check(!zoom.route(code, GLFW_RELEASE, true));
            check(zoom.route(code, GLFW_PRESS, true) && Zoom.isZoomActive());
            check(zoom.route(code, GLFW_REPEAT, true) && Zoom.isZoomActive());
            check(!zoom.route(code, GLFW_RELEASE, false) && !Zoom.isZoomActive());
            zoom.hold.setValue(false);
            check(zoom.route(code, GLFW_PRESS, true));
            check(zoom.route(code, GLFW_RELEASE, true) && Zoom.isZoomActive());
            check(zoom.route(code, GLFW_PRESS, true) && !Zoom.isZoomActive());
            zoom.deactivate();
            check(!zoom.route(code, GLFW_RELEASE, true));
        }
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
