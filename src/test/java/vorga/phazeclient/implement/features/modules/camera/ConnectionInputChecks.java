package vorga.phazeclient.implement.features.modules.camera;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import static org.lwjgl.glfw.GLFW.*;

public final class ConnectionInputChecks {
    public static void main(String[] args) throws IOException {
        requireHooks("KeyboardMixin", "phaze$onKeyBinds", "MarkersHud.onInput", "TotemCounterHud.onInput",
                "CoordinatesHud.onCopyKey", "ChatHelper.onVisibilityKey", "NametagHud.onKey");
        requireHooks("KeyboardMixin", "phaze$onKeyZoom", "Zoom.onInput");
        requireHooks("MouseZoomMixin", "phaze$onMouseButton", "MarkersHud.onInput", "TotemCounterHud.onInput", "Zoom.onInput");
        requireHooks("ScreenOpenMixin", "onScreenOpen", "Zoom.deactivate");
        requireHooks("InGameHudMixin", "beginHudFrame", "HotbarTweaks.advanceSlide", "ScoreboardHud.setSidebarWidth");
        requireHooks("InGameHudMixin", "renderCustomHudFallback", "MarkersHud.renderPins", "BetterF3Renderer.outsideDebug");
        requireHooks("ChatScreenInputFieldMixin", "phaze$localLength", "ChatHelper.longInputAllowed");
        requireHooks("ChatScreenInputFieldMixin", "phaze$normalizeInput", "ChatHelper.filterOutgoing");
        requireHooks("ChatScreenInputFieldMixin", "phaze$copyByClick", "ChatHelper.rightClick", "ChatHelper.copyMessage");
        requireHooks("ChatScreenInputFieldMixin", "phaze$copyByKey", "ChatHelper.copyKey", "ChatHelper.debugCopyKey", "ChatHelper.copyMessage");
        requireHooks("ChatScreenInputFieldMixin", "phaze$continueTyping", "ChatHelper.keepOpen");
        requireHooks("ChatScreenInputFieldMixin", "phaze$inputOpacity", "ChatHelper.inputOpacity");
        requireHooks("ChatHudMixin", "phaze$toggleChat", "ChatHelper.isHidden");
        requireHooks("ChatHudMixin", "phaze$tallChat", "ChatHelper.tallChat");
        requireHooks("ChatHudMixin", "phaze$tickAnimationFrame", "ChatHelper.smooth", "ChatHelper.smoothSpeed");
        requireHooks("InactivityFpsLimiterMixin", "phaze$applyCustomGuiFpsLimit", "MenuUiSettings.getGuiFpsLimit");
        requireHooks("MinecraftClientMixin", "phaze$limitMaxMenuFps", "MenuUiSettings.limitsMenuFps");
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

    private static void requireHooks(String mixin, String handler, String... expected) throws IOException {
        String resource = "/vorga/phazeclient/mixins/" + mixin + ".class";
        ClassNode subject = new ClassNode();
        try (var stream = ConnectionInputChecks.class.getResourceAsStream(resource)) {
            if (stream == null) throw new AssertionError(resource);
            new ClassReader(stream).accept(subject, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        var missing = new HashSet<>(List.of(expected));
        for (var method : subject.methods) {
            if (!method.name.equals(handler)) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field) {
                    missing.remove(field.owner.substring(field.owner.lastIndexOf('/') + 1) + "." + field.name);
                } else if (instruction instanceof MethodInsnNode call) {
                    missing.remove(call.owner.substring(call.owner.lastIndexOf('/') + 1) + "." + call.name);
                }
            }
        }
        if (!missing.isEmpty()) throw new AssertionError(mixin + "." + handler + " missing " + missing);
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
