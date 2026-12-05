package vorga.phazeclient.implement.features.modules.hud;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

/** Fabric's callbacks do not change GLFW's native button state; use this window's Win32 queue. */
final class NativeMouseInput implements AutoCloseable {
    private final WindowsMouse mouse;
    private final GlfwWindow glfw;
    private Pointer targetWindow;
    private Pointer previousForeground;
    private long window;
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

    void hold(ClientGameTestContext context) {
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
        // Restore Fabric's virtual pointer after draining focus/move messages; never move the desktop cursor.
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        pressPending = true;
        context.getInput().holdMouse(0);
        context.runOnClient(client -> postButton(GLFW.GLFW_PRESS));
        awaitButton(context, GLFW.GLFW_PRESS);
    }

    void release(ClientGameTestContext context) {
        try {
            context.runOnClient(client -> postButton(GLFW.GLFW_RELEASE));
        } finally {
            context.getInput().releaseMouse(0);
        }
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
        // Focusing a disabled GLFW cursor can recenter the physical pointer.
        if (glfw.cursorMode(window) != GLFW.GLFW_CURSOR_NORMAL) {
            throw new AssertionError("Native HUD mouse verification requires a normal, ungrabbed cursor");
        }
        if (!focused()) {
            Pointer foreground = mouse.GetForegroundWindow();
            if (!targetWindow.equals(foreground)) previousForeground = foreground;
            glfw.focusWindow(window);
        }
    }

    private boolean focused() {
        return targetWindow != null && targetWindow.equals(mouse.GetForegroundWindow()) && glfw.focused(window);
    }

    boolean pollFocused() {
        glfw.pollEvents();
        if (!focused()) requestFocus(window);
        return focused();
    }

    void postButton(int action) {
        // Dispatch through the real GLFW Win32 backend, never its private state
        // or a global desktop click that could reach an installed client.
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
        if (previousForeground == null || !mouse.IsWindow(previousForeground)
                || !targetWindow.equals(mouse.GetForegroundWindow())) return false;
        if (!mouse.SetForegroundWindow(previousForeground)) {
            glfw.restoreForeground(previousForeground);
        }
        // Activation across GUI threads can finish after the native call returns.
        // close() waits for observed ownership instead of trusting its return code.
        return true;
    }

    boolean foregroundRestored() {
        glfw.pollEvents();
        return previousForeground.equals(mouse.GetForegroundWindow());
    }

    private String nativeState() {
        return "target=" + targetWindow + ", foreground=" + mouse.GetForegroundWindow()
                + ", previousForeground=" + previousForeground + ", glfwFocus=" + glfw.focused(window)
                + ", glfwButton=" + glfw.button(window);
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
        Throwable primary = null;
        try {
            if (pressPending) release(context);
        } catch (RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            try {
                if (context.computeOnClient(client -> restoreForeground())) {
                    try {
                        context.waitFor(client -> foregroundRestored());
                    } catch (AssertionError failure) {
                        throw inputFailure(context, "foreground restoration", failure);
                    }
                }
            } catch (RuntimeException | Error failure) {
                if (primary == null) throw failure;
                primary.addSuppressed(failure);
            } finally {
                activeContext = null;
            }
        }
    }

    public interface WindowsMouse extends StdCallLibrary {
        Pointer GetForegroundWindow();
        boolean SetForegroundWindow(Pointer window);
        boolean IsWindow(Pointer window);
        boolean PostMessageW(Pointer window, int message, Pointer wParam, Pointer lParam);
    }

    public interface FocusApi extends StdCallLibrary {
        Pointer GetForegroundWindow();
        boolean SetForegroundWindow(Pointer window);
        int GetWindowThreadProcessId(Pointer window, Pointer processId);
        boolean AttachThreadInput(int from, int to, boolean attach);
    }

    public interface ThreadApi extends StdCallLibrary {
        int GetCurrentThreadId();
    }

    static void requestForeground(FocusApi api, int currentThread, Pointer target) {
        Pointer foreground = api.GetForegroundWindow();
        if (target.equals(foreground) || api.SetForegroundWindow(target)) return;
        int foregroundThread = api.GetWindowThreadProcessId(foreground, Pointer.NULL);
        // Cleanup runs on the test window's own foreground thread; in that case
        // restoration needs the displaced target's queue, rather than our own.
        int activationThread = foregroundThread == currentThread
                ? api.GetWindowThreadProcessId(target, Pointer.NULL) : foregroundThread;
        if (activationThread == 0 || activationThread == currentThread
                || !api.AttachThreadInput(currentThread, activationThread, true)) return;
        try {
            api.SetForegroundWindow(target);
        } finally {
            if (!api.AttachThreadInput(currentThread, activationThread, false)) {
                throw new AssertionError("Could not detach native test-window input queues");
            }
        }
    }

    /** Injectable native boundary for CPU checks; runtime uses only public GLFW APIs. */
    static class GlfwWindow {
        Pointer nativeWindow(long window) { return new Pointer(GLFWNativeWin32.glfwGetWin32Window(window)); }
        void focusWindow(long window) {
            // GLFW can already consider this window focused while another HWND
            // owns the foreground. Temporarily join the foreground input queue
            // when Windows rejects direct activation, and always detach again.
            requestForeground(Native.load("user32", FocusApi.class),
                    Native.load("kernel32", ThreadApi.class).GetCurrentThreadId(), nativeWindow(window));
            GLFW.glfwFocusWindow(window);
        }
        void restoreForeground(Pointer target) {
            requestForeground(Native.load("user32", FocusApi.class),
                    Native.load("kernel32", ThreadApi.class).GetCurrentThreadId(), target);
        }
        void pollEvents() { GLFW.glfwPollEvents(); }
        boolean focused(long window) { return GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE; }
        int cursorMode(long window) { return GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR); }
        int button(long window) { return GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT); }
    }
}
