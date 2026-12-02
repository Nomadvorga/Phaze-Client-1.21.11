package vorga.phazeclient.api.system.cursor;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.cursor.Cursor;
import net.minecraft.client.gui.cursor.StandardCursors;
import net.minecraft.client.gui.screen.Screen;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.implement.menu.ItemPickerScreen;
import vorga.phazeclient.implement.menu.MainMenuScreen;
import vorga.phazeclient.implement.menu.MenuScreen;

/** Always-on cursor requests for Phaze's custom GUI, committed by Minecraft's native render lifecycle. */
public final class CursorManager {
    public static final int SHAPE_ARROW = GLFW.GLFW_ARROW_CURSOR;
    public static final int SHAPE_HAND = GLFW.GLFW_HAND_CURSOR;
    public static final int SHAPE_BEAM = GLFW.GLFW_IBEAM_CURSOR;
    public static final int SHAPE_NOT_ALLOWED = GLFW.GLFW_NOT_ALLOWED_CURSOR;
    public static final int SHAPE_MOVE = GLFW.GLFW_RESIZE_ALL_CURSOR;
    public static final int SHAPE_VRESIZE = GLFW.GLFW_VRESIZE_CURSOR;
    public static final int SHAPE_HRESIZE = GLFW.GLFW_HRESIZE_CURSOR;

    private static final long SCROLL_OVERRIDE_NANOS = 150L * 1_000_000L;
    private static Screen owner;
    private static boolean frameActive;
    private static int requestedShape = SHAPE_ARROW;
    private static int requestedPriority;
    private static int scrollOverrideShape;
    private static long scrollOverrideUntilNanos;
    private static int dragOverrideShape;

    private CursorManager() {}

    /** Exact roots only: chat, inventories, vanilla screens and other mods retain native behavior. */
    public static boolean ownsCursor(Screen screen) {
        return screen != null && (screen.getClass() == MenuScreen.class
                || screen.getClass() == MainMenuScreen.class || screen.getClass() == ItemPickerScreen.class);
    }

    public static void beginFrame(Screen screen) {
        if (!ownsCursor(screen) || screen != currentScreen()) {
            reset();
            return;
        }
        if (owner != screen) reset();
        owner = screen;
        requestedShape = SHAPE_ARROW;
        requestedPriority = 0;
        frameActive = true;
    }

    public static void requestHand() { requestShape(SHAPE_HAND, 1); }
    public static void requestBeam() { requestShape(SHAPE_BEAM, 5); }
    public static void requestNotAllowed() { requestShape(SHAPE_NOT_ALLOWED, 4); }
    public static void requestMove() { requestShape(SHAPE_MOVE, 3); }
    public static void requestHorizontalResize() { requestShape(SHAPE_HRESIZE, 2); }
    public static void requestVerticalResize() { requestShape(SHAPE_VRESIZE, 2); }

    public static int requestedShape() { return requestedShape; }
    public static int requestedPriority() { return requestedPriority; }

    /** Reissues the hover request from cached custom-GUI drawing through the same ownership and frame checks. */
    public static void replayRequest(int shape, int priority) {
        requestShape(shape, priority);
    }

    public static void beginDrag(int shape) {
        if (!hasOwner()) return;
        dragOverrideShape = shape;
    }

    public static void endDrag() {
        dragOverrideShape = 0;
    }

    public static void notifyScroll(double horizontal, double vertical) {
        if (!hasOwner()) return;
        double absH = Math.abs(horizontal);
        double absV = Math.abs(vertical);
        if (absH == 0.0 && absV == 0.0) return;
        scrollOverrideShape = absV >= absH ? SHAPE_VRESIZE : SHAPE_HRESIZE;
        scrollOverrideUntilNanos = System.nanoTime() + SCROLL_OVERRIDE_NANOS;
    }

    public static void endFrame(Screen screen, DrawContext context) {
        if (!frameActive || owner != screen || !hasOwner()) return;
        frameActive = false;
        int shape;
        if (dragOverrideShape != 0) {
            shape = dragOverrideShape;
        } else if (scrollOverrideShape != 0 && System.nanoTime() < scrollOverrideUntilNanos) {
            shape = scrollOverrideShape;
        } else {
            scrollOverrideShape = 0;
            scrollOverrideUntilNanos = 0L;
            // Native widgets already chose their cursor on this DrawContext. Preserve it when no custom control asked.
            if (requestedPriority == 0) return;
            shape = requestedShape;
        }
        context.setCursor(cursorFor(shape));
    }

    /** Only forget our requests. Minecraft owns the OS cursor, including screen transitions. */
    public static void reset() {
        owner = null;
        frameActive = false;
        requestedShape = SHAPE_ARROW;
        requestedPriority = 0;
        scrollOverrideShape = 0;
        scrollOverrideUntilNanos = 0L;
        dragOverrideShape = 0;
    }

    private static boolean hasOwner() {
        if (owner != null && ownsCursor(owner) && owner == currentScreen()) return true;
        reset();
        return false;
    }

    private static void requestShape(int shape, int priority) {
        if (!frameActive || !hasOwner() || priority < requestedPriority) return;
        if (priority == requestedPriority && requestedShape == SHAPE_BEAM && shape != SHAPE_BEAM) return;
        requestedShape = shape;
        requestedPriority = priority;
    }

    private static Cursor cursorFor(int shape) {
        return switch (shape) {
            case SHAPE_HAND -> StandardCursors.POINTING_HAND;
            case SHAPE_BEAM -> StandardCursors.IBEAM;
            case SHAPE_NOT_ALLOWED -> StandardCursors.NOT_ALLOWED;
            case SHAPE_MOVE -> StandardCursors.RESIZE_ALL;
            case SHAPE_VRESIZE -> StandardCursors.RESIZE_NS;
            case SHAPE_HRESIZE -> StandardCursors.RESIZE_EW;
            default -> StandardCursors.ARROW;
        };
    }

    private static Screen currentScreen() {
        MinecraftClient client = MinecraftClient.getInstance();
        return client == null ? null : client.currentScreen;
    }
}
