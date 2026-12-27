package vorga.phazeclient.implement.features.modules.hud;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

final class NativeMouseInput implements HudEditorInput {
    // Fabric limits the wait to DEFAULT_TIMEOUT ticks. Give Win32 time to deliver
    // a cross-thread activation before retrying, even when it returned success.
    private static final int MAX_REQUESTS = 8;
    private static final int RETRY_TICKS = 5;
    private final WindowsMouse mouse;
    private final GlfwWindow glfw;
    private Pointer targetWindow;
    private Pointer previousForeground;
    private Pointer acquisitionOwner;
    private long window;
    private int requests;
    private int waitTicks;
    private boolean interrupted;
    private boolean pressPending;
    private ClientGameTestContext activeContext;

    NativeMouseInput() {
        this(loadMouse(), new GlfwWindow());
    }

    NativeMouseInput(WindowsMouse mouse, GlfwWindow glfw) {
        this.mouse = mouse;
        this.glfw = glfw;
    }

    private static WindowsMouse loadMouse() {
        if (!Platform.isWindows()) throw new AssertionError("Native HUD mouse verification needs a Windows desktop");
        return Native.load("user32", WindowsMouse.class);
    }

    @Override
    public void hold(ClientGameTestContext context) {
        activeContext = context;
        double[] pointer = context.computeOnClient(client -> {
            double[] position = {client.mouse.getX(), client.mouse.getY()};
            requestFocus(client.getWindow().getHandle());
            return position;
        });
        try {
            context.waitFor(client -> pollFocused());
        } catch (AssertionError failure) {
            throw inputFailure(context, "focus", failure);
        }
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        pressPending = true;
        context.getInput().holdMouse(0);
        context.runOnClient(client -> postButton(GLFW.GLFW_PRESS));
        awaitButton(context, GLFW.GLFW_PRESS);
    }

    @Override
    public void release(ClientGameTestContext context) {
        withCleanup(() -> context.runOnClient(client -> postButton(GLFW.GLFW_RELEASE)),
                () -> context.getInput().releaseMouse(0));
        awaitButton(context, GLFW.GLFW_RELEASE);
        pressPending = false;
    }

    void requestFocus(long handle) {
        if (handle == 0) throw new AssertionError("Native HUD mouse verification requires a live GLFW window");
        Pointer target = glfw.nativeWindow(handle);
        if (Pointer.nativeValue(target) == 0 || !mouse.IsWindow(target)) {
            throw new AssertionError("Native HUD mouse verification requires a live test HWND");
        }
        if (targetWindow != null && !targetWindow.equals(target)) {
            throw new AssertionError("Native HUD mouse verification cannot switch test HWNDs");
        }
        window = handle;
        targetWindow = target;
        glfw.pollEvents();
        beginWait();
        acquisitionOwner = mouse.GetForegroundWindow();
        if (acquisitionOwner == null) waitTicks = RETRY_TICKS;
        tryFocus(acquisitionOwner);
    }

    private void beginWait() {
        requests = 0;
        waitTicks = 0;
        interrupted = false;
    }

    private boolean requestDue() {
        if (interrupted || requests >= MAX_REQUESTS) return false;
        if (waitTicks > 0) {
            waitTicks--;
            return false;
        }
        requests++;
        waitTicks = RETRY_TICKS - 1;
        return true;
    }

    private void tryFocus(Pointer foreground) {
        if (glfw.cursorMode(window) != GLFW.GLFW_CURSOR_NORMAL) {
            throw new AssertionError("Native HUD mouse verification requires a normal, ungrabbed cursor");
        }
        // A transition between two HWNDs can briefly report no foreground.
        // Do not lose the owner we displaced or steal a newer user selection.
        if (acquisitionOwner == null) {
            if (foreground == null) {
                // Give a startup transition time to settle. With no known owner,
                // ask GLFW once and never treat the request itself as focus.
                if (previousForeground != null || requests != 0 || !requestDue()) return;
                if (!mouse.IsWindow(targetWindow)) throw new AssertionError("Test HWND closed during focus acquisition");
                glfw.focusWindow(window);
                return;
            }
            // Any other window selected since the initial poll belongs to the user.
            acquisitionOwner = targetWindow;
        }
        if (foreground == null) return;
        if (!targetWindow.equals(foreground) && !acquisitionOwner.equals(foreground)) interrupted = true;
        if ((targetWindow.equals(foreground) && glfw.focused(window)) || !requestDue()) return;
        if (!mouse.IsWindow(targetWindow)) throw new AssertionError("Test HWND closed during focus acquisition");
        if (!targetWindow.equals(foreground)) {
            previousForeground = foreground;
            // GLFW can already consider its own window focused while Windows does not.
            if (glfw.focused(window)) mouse.SetForegroundWindow(targetWindow);
        }
        glfw.focusWindow(window);
    }

    private boolean focused() {
        return targetWindow != null && targetWindow.equals(mouse.GetForegroundWindow()) && glfw.focused(window);
    }

    boolean pollFocused() {
        glfw.pollEvents();
        tryFocus(mouse.GetForegroundWindow());
        return focused();
    }

    void postButton(int action) {
        if (targetWindow == null || !mouse.IsWindow(targetWindow)) {
            throw new AssertionError("Native mouse event has no live test HWND");
        }
        if (action == GLFW.GLFW_PRESS && !focused()) {
            throw new AssertionError("Test window lost focus before native press: " + nativeState());
        }
        int message = action == GLFW.GLFW_PRESS ? 0x0201 : 0x0202;
        Pointer buttons = action == GLFW.GLFW_PRESS ? new Pointer(1) : Pointer.NULL;
        if (!mouse.PostMessageW(targetWindow, message, buttons, new Pointer(24 | (24 << 16)))) {
            throw new AssertionError("Could not post a mouse event to the test HWND: " + Native.getLastError());
        }
    }

    private void awaitButton(ClientGameTestContext context, int expected) {
        try {
            context.waitFor(client -> pollButton(expected));
        } catch (AssertionError failure) {
            throw inputFailure(context, expected == GLFW.GLFW_PRESS ? "press" : "release", failure);
        }
    }

    boolean pollButton(int expected) {
        glfw.pollEvents();
        return glfw.button(window) == expected && (expected != GLFW.GLFW_PRESS || focused());
    }

    boolean restoreForeground() {
        if (previousForeground == null || !mouse.IsWindow(previousForeground)) return false;
        glfw.pollEvents();
        Pointer foreground = mouse.GetForegroundWindow();
        if (foreground != null && !targetWindow.equals(foreground)) return false;
        beginWait();
        tryRestore(foreground);
        return true;
    }

    private void tryRestore(Pointer foreground) {
        if (foreground == null) return;
        if (!targetWindow.equals(foreground)) interrupted = true;
        if (requestDue()) mouse.SetForegroundWindow(previousForeground);
    }

    boolean foregroundRestored() {
        glfw.pollEvents();
        if (!mouse.IsWindow(previousForeground)) throw new AssertionError("Previous HWND closed during restoration");
        Pointer foreground = mouse.GetForegroundWindow();
        if (previousForeground.equals(foreground)) return true;
        tryRestore(foreground);
        return false;
    }

    private String nativeState() {
        return "target=" + targetWindow + ", foreground=" + mouse.GetForegroundWindow()
                + ", previousForeground=" + previousForeground + ", glfwFocus=" + glfw.focused(window)
                + ", glfwButton=" + glfw.button(window) + ", requests=" + requests + ", interrupted=" + interrupted;
    }

    private AssertionError inputFailure(ClientGameTestContext context, String action, AssertionError cause) {
        String state = context.computeOnClient(client -> nativeState()
                + ", hudPointer=" + client.mouse.getX() + "," + client.mouse.getY());
        return new AssertionError("Native test-window mouse " + action + " was not delivered: " + state, cause);
    }

    @Override
    public void close() {
        if (activeContext == null) return;
        ClientGameTestContext context = activeContext;
        activeContext = null;
        withCleanup(() -> {
            if (pressPending) release(context);
        }, () -> {
            if (context.computeOnClient(client -> restoreForeground())) {
                try {
                    context.waitFor(client -> foregroundRestored());
                } catch (AssertionError failure) {
                    throw inputFailure(context, "foreground restoration", failure);
                }
            }
        });
    }

    static void withCleanup(Runnable operation, Runnable cleanup) {
        Throwable primary = null;
        try {
            operation.run();
        } catch (RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            try {
                cleanup.run();
            } catch (RuntimeException | Error failure) {
                if (primary == null) throw failure;
                if (failure != primary) primary.addSuppressed(failure);
            }
        }
    }

    public interface WindowsMouse extends StdCallLibrary {
        Pointer GetForegroundWindow();
        boolean SetForegroundWindow(Pointer window);
        boolean IsWindow(Pointer window);
        boolean PostMessageW(Pointer window, int message, Pointer wParam, Pointer lParam);
    }

    static class GlfwWindow {
        Pointer nativeWindow(long window) { return new Pointer(GLFWNativeWin32.glfwGetWin32Window(window)); }
        void focusWindow(long window) { GLFW.glfwFocusWindow(window); }
        void pollEvents() { GLFW.glfwPollEvents(); }
        boolean focused(long window) { return GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE; }
        int cursorMode(long window) { return GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR); }
        int button(long window) { return GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT); }
    }
}
