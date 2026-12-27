package vorga.phazeclient.implement.features.modules.hud;

import com.sun.jna.Pointer;
import org.lwjgl.glfw.GLFW;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class NativeMouseInputChecks {
    private static final long WINDOW = 42;
    private static final Pointer TARGET = new Pointer(0x540556);
    private static final Pointer OTHER = new Pointer(0x220318);
    private static final Pointer THIRD = new Pointer(0x330319);
    private static int checks;

    public static void main(String[] args) throws Exception {
        focusBeforePress();
        focusDenied();
        bothFocusSignalsRequired();
        actualButtonFeedback();
        lostFocusReleases();
        safeForegroundRestore();
        invalidTargetsAndCursor();
        initialForegroundMissing();
        foregroundTransitions();
        cleanupFailures();
        nativeApiContract();
        System.out.println("Native mouse CPU checks passed: " + checks + " (no desktop input, GLFW initialization or GPU)");
    }

    private static void focusBeforePress() {
        Fixture f = new Fixture();
        f.input.requestFocus(WINDOW);
        check(f.glfw.focusCalls == 1 && f.glfw.requestedWindow == WINDOW, "request focuses only the test GLFW handle");
        check(f.windows.posts.isEmpty(), "requesting focus does not send a click");
        rejects(() -> f.input.postButton(GLFW.GLFW_PRESS), "press cannot precede confirmed focus");
        check(f.input.pollFocused(), "poll processes the focus request and verifies both focus signals");
        f.input.postButton(GLFW.GLFW_PRESS);
        check(f.windows.posts.equals(List.of(0x0201)) && TARGET.equals(f.windows.postTarget), "press is queued only to the test HWND");
        check(f.glfw.button == GLFW.GLFW_RELEASE, "successful PostMessage alone does not count as delivery");
        check(f.input.pollButton(GLFW.GLFW_PRESS), "held state is confirmed only after native event processing");
        f.input.requestFocus(WINDOW);
        check(f.glfw.focusCalls == 1, "an already focused test window is not activated again");
    }

    private static void focusDenied() {
        Fixture f = new Fixture();
        f.glfw.acceptFocus = false;
        f.input.requestFocus(WINDOW);
        check(!f.input.pollFocused(), "an OS-denied focus request does not pass focus verification");
        check(f.glfw.focusCalls == 1, "activation has time to settle before retrying");
        for (int i = 0; i < 200; i++) check(!f.input.pollFocused(), "a denied request cannot become a successful acquisition");
        check(f.glfw.focusCalls == 8, "the bounded focus wait limits denied activation requests");
        rejects(() -> f.input.postButton(GLFW.GLFW_PRESS), "denied focus blocks button submission");
        check(f.windows.posts.isEmpty(), "no click is sent after focus denial");
        check(!f.input.restoreForeground() && f.windows.restoreCalls == 0, "failed acquisition does not change the current foreground on cleanup");
    }

    private static void bothFocusSignalsRequired() {
        Fixture f = new Fixture();
        f.glfw.acceptFocus = false;
        f.input.requestFocus(WINDOW);
        f.glfw.focus = true;
        check(!f.input.pollFocused(), "GLFW focus alone cannot substitute for the target foreground HWND");
        rejects(() -> f.input.postButton(GLFW.GLFW_PRESS), "foreign foreground blocks native press");
        f.windows.foreground = TARGET;
        f.glfw.focus = false;
        check(!f.input.pollFocused(), "target foreground alone cannot substitute for GLFW input focus");
        rejects(() -> f.input.postButton(GLFW.GLFW_PRESS), "missing GLFW focus blocks native press");
        f.glfw.focus = true;
        check(f.input.pollFocused(), "both focus signals agree before a press is allowed");
    }

    private static void actualButtonFeedback() {
        Fixture f = focusedFixture();
        f.glfw.deliverButtons = false;
        f.input.postButton(GLFW.GLFW_PRESS);
        check(!f.input.pollButton(GLFW.GLFW_PRESS), "accepted but undelivered press fails the actual-button assertion");
        f.glfw.button = GLFW.GLFW_PRESS;
        check(f.input.pollButton(GLFW.GLFW_PRESS), "the real button query remains authoritative");
        f.input.postButton(GLFW.GLFW_RELEASE);
        check(!f.input.pollButton(GLFW.GLFW_RELEASE), "accepted but undelivered release also fails verification");
        f.glfw.button = GLFW.GLFW_RELEASE;
        check(f.input.pollButton(GLFW.GLFW_RELEASE), "release requires the observed GLFW release state");
        check(f.glfw.buttonQueries >= 4, "every button predicate reads the native boundary");
        f.windows.acceptPost = false;
        rejects(() -> f.input.postButton(GLFW.GLFW_PRESS), "PostMessage failure is an assertion failure");
    }

    private static void lostFocusReleases() {
        Fixture f = focusedFixture();
        f.input.postButton(GLFW.GLFW_PRESS);
        f.glfw.loseFocusOnPoll = true;
        check(!f.input.pollButton(GLFW.GLFW_PRESS), "focus loss and its native release cannot be mistaken for a held button");
        rejects(() -> f.input.postButton(GLFW.GLFW_PRESS), "a focus race before submission blocks the press");
        f.input.postButton(GLFW.GLFW_RELEASE);
        check(f.input.pollButton(GLFW.GLFW_RELEASE), "cleanup can release the test HWND while it is unfocused");
        check(TARGET.equals(f.windows.postTarget), "cleanup never posts a release to the other foreground HWND");
    }

    private static void safeForegroundRestore() {
        Fixture f = focusedFixture();
        check(f.input.restoreForeground() && OTHER.equals(f.windows.restored), "cleanup restores the window displaced by acquisition");
        check(f.input.foregroundRestored(), "restoration is verified against GetForegroundWindow");

        f = focusedFixture();
        f.windows.foreground = THIRD;
        check(!f.input.restoreForeground() && f.windows.restoreCalls == 0, "cleanup preserves a newer user foreground selection");

        f = focusedFixture();
        f.windows.live.remove(OTHER);
        check(!f.input.restoreForeground() && f.windows.restoreCalls == 0, "a closed previous HWND is not activated");

        f = new Fixture();
        f.windows.foreground = TARGET;
        f.glfw.focus = true;
        f.input.requestFocus(WINDOW);
        check(f.glfw.focusCalls == 0 && !f.input.restoreForeground(), "initial ownership requires neither takeover nor restoration");

        f = focusedFixture();
        f.windows.foreground = THIRD;
        f.glfw.focus = false;
        f.input.requestFocus(WINDOW);
        check(f.input.pollFocused(), "a later legitimate hold can reacquire lost test-window focus");
        check(f.input.restoreForeground() && THIRD.equals(f.windows.restored), "restore follows the most recently displaced foreground");

        f = focusedFixture();
        f.windows.deliverRestore = false;
        check(f.input.restoreForeground() && !f.input.foregroundRestored(), "accepted but incomplete restoration is not reported as verified");

        Fixture denied = focusedFixture();
        denied.windows.acceptRestore = false;
        check(denied.input.restoreForeground() && !denied.input.foregroundRestored(),
                "denied activation remains unverified until the bounded ownership wait fails");
        for (int i = 0; i < 200; i++) check(!denied.input.foregroundRestored(), "permanent rejection cannot count as restored");
        check(denied.windows.restoreCalls == 8, "restoration retries are bounded");

        for (boolean accepted : List.of(true, false)) {
            Fixture delayed = focusedFixture();
            delayed.windows.acceptRestore = accepted;
            delayed.windows.deliverRestore = false;
            check(delayed.input.restoreForeground() && !delayed.input.foregroundRestored(), "restoration must be observed");
            check(delayed.windows.restoreCalls == 1, "cross-thread activation can settle before another request");
            delayed.windows.acceptRestore = delayed.windows.deliverRestore = true;
            boolean restored = false;
            for (int i = 0; i < 10 && !restored; i++) restored = delayed.input.foregroundRestored();
            check(restored && delayed.windows.restoreCalls == 2 && OTHER.equals(delayed.windows.foreground),
                    "retry recovers both rejected and accepted-but-undelivered restoration");
        }
    }

    private static void invalidTargetsAndCursor() {
        Fixture f = new Fixture();
        rejects(() -> f.input.requestFocus(0), "zero GLFW handles are rejected");
        check(f.glfw.nativeQueries == 0, "invalid handles never reach GLFW's native-window lookup");
        f.glfw.target = Pointer.NULL;
        rejects(() -> f.input.requestFocus(WINDOW), "null HWND is rejected");
        rejects(() -> f.input.postButton(GLFW.GLFW_RELEASE), "null HWND cannot receive a message");
        f.glfw.target = TARGET;
        f.windows.live.remove(TARGET);
        rejects(() -> f.input.requestFocus(WINDOW), "destroyed test HWND is rejected");

        Fixture grabbed = new Fixture();
        grabbed.glfw.cursorMode = GLFW.GLFW_CURSOR_DISABLED;
        rejects(() -> grabbed.input.requestFocus(WINDOW), "disabled cursor cannot trigger focus-related desktop recentering");
        check(grabbed.glfw.focusCalls == 0 && grabbed.windows.posts.isEmpty(), "unsafe cursor mode has no focus or input side effects");

        Fixture changed = focusedFixture();
        changed.glfw.target = THIRD;
        rejects(() -> changed.input.requestFocus(WINDOW + 1), "one helper cannot switch to a different HWND");
    }

    private static void nativeApiContract() throws Exception {
        List<MethodInsnNode> boundary = calls("NativeMouseInput$GlfwWindow");
        for (String name : List.of("glfwFocusWindow", "glfwPollEvents", "glfwGetWindowAttrib", "glfwGetMouseButton")) {
            check(boundary.stream().anyMatch(call -> call.owner.equals("org/lwjgl/glfw/GLFW") && call.name.equals(name)),
                    "runtime boundary still calls public GLFW " + name);
        }
        List<MethodInsnNode> helper = calls("NativeMouseInput");
        check(helper.stream().anyMatch(call -> call.name.equals("PostMessageW")), "runtime delivery remains a targeted Win32 message");
        for (String forbidden : List.of("SendInput", "mouse_event", "SetCursorPos", "glfwSetCursorPos", "glfwSetInputMode", "AttachThreadInput")) {
            check(java.util.stream.Stream.concat(helper.stream(), boundary.stream()).noneMatch(call -> call.name.equals(forbidden)),
                    "no global click, cursor movement or input-mode workaround: " + forbidden);
        }
        check(java.util.stream.Stream.concat(helper.stream(), boundary.stream()).noneMatch(call ->
                        call.name.startsWith("memPut") || call.owner.startsWith("sun/misc/Unsafe")
                                || call.owner.startsWith("jdk/internal/misc/Unsafe")),
                "helper never writes private GLFW/native memory");
    }

    private static void initialForegroundMissing() {
        Fixture delayed = new Fixture();
        delayed.windows.foreground = null;
        delayed.input.requestFocus(WINDOW);
        for (int i = 0; i < 4; i++) check(!delayed.input.pollFocused(), "startup transition is not confirmed focus");
        check(delayed.glfw.focusCalls == 0, "wait for a transient null owner before requesting activation");
        check(!delayed.input.pollFocused() && delayed.glfw.focusCalls == 1, "only request activation after the grace period");
        check(delayed.input.pollFocused() && delayed.glfw.requestedWindow == WINDOW, "GLFW can deliver focus after ownerless startup");
        check(!delayed.input.restoreForeground() && delayed.windows.restoreCalls == 0, "no previous owner to restore");

        Fixture denied = new Fixture();
        denied.windows.foreground = null;
        denied.glfw.acceptFocus = false;
        denied.glfw.focus = true;
        denied.input.requestFocus(WINDOW);
        for (int i = 0; i < 200; i++) check(!denied.input.pollFocused(), "GLFW alone cannot grant foreground");
        rejects(() -> denied.input.postButton(GLFW.GLFW_PRESS), "an ownerless wait never permits a native press");
        check(denied.glfw.focusCalls == 1 && denied.windows.restoreCalls == 0 && denied.windows.posts.isEmpty(),
                "one startup request, no Win32 activation or click without an owner");
        denied.windows.foreground = THIRD;
        for (int i = 0; i < 10; i++) check(!denied.input.pollFocused(), "never reactivate over a newly selected owner");
        check(denied.glfw.focusCalls == 1 && denied.windows.restoreCalls == 0, "respect new foreground after request");

        Fixture selected = new Fixture();
        selected.windows.foreground = null;
        selected.input.requestFocus(WINDOW);
        selected.windows.foreground = OTHER;
        for (int i = 0; i < 10; i++) check(!selected.input.pollFocused(), "keep the selection made during the grace period");
        check(selected.glfw.focusCalls == 0 && selected.windows.restoreCalls == 0, "no activation over a new owner");

        Fixture closed = new Fixture();
        closed.windows.foreground = null;
        closed.input.requestFocus(WINDOW);
        closed.windows.live.remove(TARGET);
        rejects(() -> { for (int i = 0; i < 5; i++) closed.input.pollFocused(); }, "revalidate the HWND after waiting");
        check(closed.glfw.focusCalls == 0, "a destroyed window cannot receive the startup request");
    }

    private static void foregroundTransitions() {
        Fixture f = new Fixture();
        f.glfw.acceptFocus = false;
        f.input.requestFocus(WINDOW);
        f.windows.foreground = null;
        check(!f.input.pollFocused(), "a transient null owner is not focus");
        f.windows.foreground = TARGET;
        f.glfw.focus = true;
        check(f.input.pollFocused(), "delayed focus was delivered");
        f.windows.foreground = null;
        check(f.input.restoreForeground() && !f.input.foregroundRestored() && f.windows.restoreCalls == 0,
                "null during release cannot skip confirmation or activate another window");
        f.windows.foreground = TARGET;
        check(!f.input.foregroundRestored() && f.input.foregroundRestored() && OTHER.equals(f.windows.restored),
                "transient null during acquisition retains the correct owner for restoration");

        f = new Fixture();
        f.glfw.acceptFocus = false;
        f.input.requestFocus(WINDOW);
        f.windows.foreground = THIRD;
        for (int i = 0; i < 10; i++) check(!f.input.pollFocused(), "other foreground is not acquisition");
        check(f.glfw.focusCalls == 1 && f.windows.posts.isEmpty(), "do not compete with a new foreground owner");

        f = focusedFixture();
        f.windows.deliverRestore = false;
        check(f.input.restoreForeground(), "begin restoration");
        f.windows.foreground = THIRD;
        check(!f.input.foregroundRestored(), "new user selection is not confirmation of the previous owner");
        f.windows.foreground = TARGET;
        for (int i = 0; i < 10; i++) check(!f.input.foregroundRestored(), "no false restoration after interruption");
        check(f.windows.restoreCalls == 1, "a user selection ends activation attempts for this wait");
        f.windows.live.remove(OTHER);
        rejects(f.input::foregroundRestored, "previous owner closed during restoration");
    }

    private static void cleanupFailures() {
        var primary = new AssertionError("native release");
        var secondary = new IllegalStateException("Fabric release");
        try {
            NativeMouseInput.withCleanup(() -> { throw primary; }, () -> { throw secondary; });
            throw new AssertionError("missing release failure");
        } catch (AssertionError failure) {
            check(failure == primary && failure.getSuppressed().length == 1 && failure.getSuppressed()[0] == secondary,
                    "a cleanup failure never masks the original release failure");
        }
        rejects(() -> NativeMouseInput.withCleanup(() -> {}, () -> { throw new AssertionError(); }),
                "a restoration failure still fails an otherwise successful test");
    }

    private static List<MethodInsnNode> calls(String name) throws Exception {
        String resource = "vorga/phazeclient/implement/features/modules/hud/" + name + ".class";
        try (InputStream input = NativeMouseInputChecks.class.getClassLoader().getResourceAsStream(resource)) {
            if (input == null) throw new AssertionError("Missing class " + resource);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            List<MethodInsnNode> calls = new ArrayList<>();
            for (var method : node.methods) for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call) calls.add(call);
            }
            return calls;
        }
    }

    private static Fixture focusedFixture() {
        Fixture fixture = new Fixture();
        fixture.input.requestFocus(WINDOW);
        check(fixture.input.pollFocused(), "fixture acquires focus through the tested native boundary");
        return fixture;
    }

    private static void rejects(Runnable action, String message) {
        boolean rejected = false;
        try { action.run(); } catch (AssertionError expected) { rejected = true; }
        check(rejected, message);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static final class Fixture {
        final FakeWindows windows = new FakeWindows();
        final FakeGlfw glfw = new FakeGlfw(windows);
        final NativeMouseInput input = new NativeMouseInput(windows, glfw);
    }

    private static final class FakeWindows implements NativeMouseInput.WindowsMouse {
        final Set<Pointer> live = new HashSet<>(List.of(TARGET, OTHER, THIRD));
        final List<Integer> posts = new ArrayList<>();
        final List<Integer> queue = new ArrayList<>();
        Pointer foreground = OTHER, postTarget, restored;
        boolean acceptPost = true, acceptRestore = true, deliverRestore = true;
        int restoreCalls;
        @Override public Pointer GetForegroundWindow() { return foreground; }
        @Override public boolean SetForegroundWindow(Pointer target) {
            restoreCalls++;
            restored = target;
            if (acceptRestore && deliverRestore) foreground = target;
            return acceptRestore;
        }
        @Override public boolean IsWindow(Pointer target) { return live.contains(target); }
        @Override public boolean PostMessageW(Pointer target, int message, Pointer wParam, Pointer lParam) {
            postTarget = target;
            posts.add(message);
            if (acceptPost) queue.add(message);
            return acceptPost;
        }
    }

    private static final class FakeGlfw extends NativeMouseInput.GlfwWindow {
        final FakeWindows windows;
        Pointer target = TARGET;
        boolean focus, pendingFocus, acceptFocus = true, deliverButtons = true, loseFocusOnPoll;
        int button = GLFW.GLFW_RELEASE, cursorMode = GLFW.GLFW_CURSOR_NORMAL, focusCalls, nativeQueries, buttonQueries;
        long requestedWindow;
        FakeGlfw(FakeWindows windows) { this.windows = windows; }
        @Override Pointer nativeWindow(long window) { nativeQueries++; return target; }
        @Override void focusWindow(long window) { focusCalls++; requestedWindow = window; pendingFocus = acceptFocus; }
        @Override boolean focused(long window) { return focus; }
        @Override int cursorMode(long window) { return cursorMode; }
        @Override int button(long window) { buttonQueries++; return button; }
        @Override void pollEvents() {
            if (pendingFocus) { windows.foreground = target; focus = true; pendingFocus = false; }
            if (deliverButtons) for (int message : windows.queue) button = message == 0x0201 ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE;
            windows.queue.clear();
            if (loseFocusOnPoll) {
                windows.foreground = OTHER;
                focus = false;
                button = GLFW.GLFW_RELEASE;
                loseFocusOnPoll = false;
            }
        }
    }
}
