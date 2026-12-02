package vorga.phazeclient.api.system.cursor;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** CPU-only checks of the real compiled cursor manager with native boundaries remapped to inert fixtures. */
public final class AnimationsCursorScopeChecks {
    private static final String CURSOR = "vorga/phazeclient/api/system/cursor/CursorManager";
    private static final String MENU = "vorga/phazeclient/implement/menu/";
    private static final String ANIMATIONS = "vorga/phazeclient/implement/features/modules/other/Animations";
    private static int checks;

    public static void main(String[] args) throws Exception {
        removedOptions();
        nativeApiContracts();
        customTextContracts();
        strictScreenOwnership();
        nativeCursorSubmission();
        cachedCursorReplay();
        dragAndScrollLifecycle();
        screenTransitions();
        System.out.println("Animations cursor scope checks passed: " + checks);
    }

    private static void removedOptions() throws Exception {
        ClassNode animations = readClass(ANIMATIONS);
        for (String field : List.of("dynamicCursor", "comfortableTextSelection", "cursorSection")) {
            check(animations.fields.stream().noneMatch(item -> item.name.equals(field)), "removed setting/group: " + field);
        }
        for (String method : List.of("isDynamicCursorEnabled", "isComfortableTextSelectionEnabled")) {
            check(animations.methods.stream().noneMatch(item -> item.name.equals(method)), "removed feature gate: " + method);
        }
        ClassNode manager = readClass(CURSOR);
        check(manager.methods.stream().flatMap(method -> calls(method).stream())
                        .noneMatch(call -> call.owner.equals(ANIMATIONS) || call.owner.equals("org/lwjgl/glfw/GLFW")),
                "custom GUI cursors neither depend on Animations nor allocate/write GLFW cursors");
        for (String mixin : List.of("ClickableWidgetDragSelectMixin", "ChatScreenDragSelectMixin",
                "ClickableWidgetMixin", "MouseCursorMixin")) {
            check(!Files.exists(Path.of("src/main/java/vorga/phazeclient/mixins", mixin + ".java")),
                    "obsolete global mixin source removed: " + mixin);
        }
        ClassNode bracket = readClass("vorga/phazeclient/mixins/ScreenCursorMixin");
        for (MethodNode method : bracket.methods) {
            check(calls(method).stream().noneMatch(call -> call.owner.equals(ANIMATIONS)
                            || call.owner.equals("org/lwjgl/glfw/GLFW") || call.name.equals("startsWith")),
                    "screen cursor bracket has no module gate, native writes or package-prefix ownership: " + method.name);
        }
    }

    private static void nativeApiContracts() throws Exception {
        ClassNode text = readClass("net/minecraft/client/gui/widget/TextFieldWidget");
        MethodNode drag = method(text, "onDrag");
        check(drag.desc.equals("(Lnet/minecraft/client/gui/Click;DD)V"), "local 1.21.11 text drag uses Click input");
        check(calls(drag).stream().anyMatch(call -> call.name.equals("calculateCursorPos"))
                        && calls(drag).stream().anyMatch(call -> call.name.equals("setCursor") && call.desc.equals("(IZ)V")),
                "local native text drag calculates the cursor and extends selection");
        check(readClass("net/minecraft/client/gui/widget/ClickableWidget").methods.stream()
                        .filter(item -> item.name.equals("mouseDragged")).flatMap(item -> calls(item).stream())
                        .anyMatch(call -> call.name.equals("onDrag")),
                "native ClickableWidget forwards dragging to TextFieldWidget.onDrag");
        check(calls(method(readClass("net/minecraft/client/gui/widget/PressableWidget"), "renderWidget")).stream()
                        .anyMatch(call -> call.name.equals("setCursor")),
                "native PressableWidget still supplies hand cursors when MainMenuButtonWidget overrides drawIcon");
        check(calls(method(readClass("net/minecraft/client/gui/screen/ChatScreen"), "mouseClicked")).stream()
                        .anyMatch(call -> call.owner.equals("net/minecraft/client/gui/screen/Screen") && call.name.equals("mouseClicked")),
                "local chat forwards unhandled clicks through native screen input");
        check(calls(method(text, "renderWidget")).stream().anyMatch(call ->
                        call.owner.equals("net/minecraft/client/gui/DrawContext") && call.name.equals("setCursor")),
                "native text fields already choose their DrawContext cursor");
        ClassNode context = readClass("net/minecraft/client/gui/DrawContext");
        check(method(context, "setCursor").desc.equals("(Lnet/minecraft/client/gui/cursor/Cursor;)V"),
                "verified native DrawContext cursor submission signature");
        check(calls(method(context, "applyCursorTo")).stream().anyMatch(call ->
                        call.owner.equals("net/minecraft/client/util/Window") && call.name.equals("setCursor")),
                "Minecraft applies its native cursor through Window rather than a competing GLFW cache");
    }

    private static void customTextContracts() throws Exception {
        ClassNode text = readClass(MENU + "components/implement/settings/TextComponent");
        check(!text.superName.equals("net/minecraft/client/gui/widget/TextFieldWidget"),
                "custom TextSetting inputs are not native text widgets and still need their own selection semantics");
        for (String method : List.of("hasSelection", "selectAllText", "deleteSelectedText", "moveCursor", "replaceText")) {
            check(text.methods.stream().anyMatch(item -> item.name.equals(method)), "custom text behavior retained: " + method);
        }
        check(calls(method(text, "render")).stream().anyMatch(call -> call.owner.equals(CURSOR) && call.name.equals("requestBeam")),
                "custom text input retains its I-beam request");
        check(calls(method(text, "pasteFromClipboard")).stream().anyMatch(call ->
                        call.owner.equals("net/minecraft/client/Keyboard") && call.name.equals("getClipboard")),
                "custom paste retains the coordinator's Minecraft Keyboard clipboard fix");
        check(text.methods.stream().flatMap(item -> calls(item).stream()).noneMatch(call -> call.owner.equals(ANIMATIONS)),
                "custom text editing remains independent of removed Animations settings");
        check(calls(method(readClass(MENU + "MenuScreen"), "mouseReleased")).stream()
                        .anyMatch(call -> call.owner.equals(CURSOR) && call.name.equals("endDrag")),
                "custom menu releases drag pins locally without a global Mouse mixin");
        ClassNode mainMenu = readClass(MENU + "MainMenuScreen");
        check(calls(method(mainMenu, "renderThemeSelectorModal")).stream()
                        .anyMatch(call -> call.owner.equals(CURSOR) && call.name.equals("requestBeam")),
                "custom main-menu theme search submits its I-beam through the scoped manager");
        check(calls(method(mainMenu, "renderThemeSettingsSlider")).stream()
                        .anyMatch(call -> call.owner.equals(CURSOR) && call.name.equals("requestHorizontalResize")),
                "custom main-menu sliders submit a live drag cursor");
    }

    private static void strictScreenOwnership() throws Exception {
        Harness cursor = new Harness();
        for (TestScreen screen : new TestScreen[]{new TestMenu(), new TestMainMenu(), new TestItemPicker()}) {
            check(cursor.owns(screen), "custom root is whitelisted: " + screen.getClass().getSimpleName());
        }
        for (TestScreen screen : new TestScreen[]{null, new TestScreen(), new TestChat(), new TestInventory(),
                new TestOtherMod(), new TestOtherPhazeScreen(), new TestDerivedMenu()}) {
            check(!cursor.owns(screen), "unlisted/derived screen is native-owned: " + screen);
            TestClient.INSTANCE.currentScreen = screen;
            TestContext context = new TestContext(TestCursor.CROSSHAIR);
            cursor.call("beginFrame", screen);
            cursor.call("requestBeam");
            cursor.call("beginDrag", cursor.shape("MOVE"));
            cursor.call("notifyScroll", 1.0, 1.0);
            cursor.call("endFrame", screen, context);
            check(context.submissions == 0 && context.cursor == TestCursor.CROSSHAIR,
                    "custom requests never alter native/unlisted screen cursor");
            check(cursor.field("owner").get(null) == null, "excluded screens cannot acquire ownership");
        }
    }

    private static void nativeCursorSubmission() throws Exception {
        Harness cursor = new Harness();
        TestMenu screen = new TestMenu();
        TestClient.INSTANCE.currentScreen = screen;
        TestContext nativeWidget = new TestContext(TestCursor.IBEAM);
        cursor.call("beginFrame", screen);
        cursor.call("endFrame", screen, nativeWidget);
        check(nativeWidget.submissions == 0 && nativeWidget.cursor == TestCursor.IBEAM,
                "no custom hit preserves the native widget's cursor choice");
        for (Map.Entry<String, TestCursor> request : Map.of(
                "requestHand", TestCursor.POINTING_HAND, "requestBeam", TestCursor.IBEAM,
                "requestNotAllowed", TestCursor.NOT_ALLOWED, "requestMove", TestCursor.RESIZE_ALL,
                "requestHorizontalResize", TestCursor.RESIZE_EW, "requestVerticalResize", TestCursor.RESIZE_NS).entrySet()) {
            TestContext context = new TestContext(TestCursor.ARROW);
            cursor.call("beginFrame", screen);
            cursor.call(request.getKey());
            check(context.submissions == 0, "requests do not write the OS cursor during hit testing");
            cursor.call("endFrame", screen, context);
            check(context.cursor == request.getValue() && context.submissions == 1, "native cursor mapping: " + request.getKey());
            cursor.call("endFrame", screen, context);
            check(context.submissions == 1, "a frame submits at most once");
        }
        TestContext context = new TestContext(TestCursor.ARROW);
        cursor.call("beginFrame", screen);
        for (String request : List.of("requestHand", "requestNotAllowed", "requestBeam", "requestHand", "requestMove")) cursor.call(request);
        cursor.call("endFrame", screen, context);
        check(context.cursor == TestCursor.IBEAM, "beam wins overlapping custom hover priorities");
        cursor.call("requestHand");
        check(cursor.field("requestedShape").getInt(null) == cursor.shape("BEAM"), "requests outside render frames are ignored");
    }

    private static void dragAndScrollLifecycle() throws Exception {
        Harness cursor = new Harness();
        TestMenu screen = new TestMenu();
        TestClient.INSTANCE.currentScreen = screen;
        cursor.call("beginFrame", screen);
        cursor.call("beginDrag", cursor.shape("HRESIZE"));
        for (int frame = 0; frame < 20; frame++) {
            TestContext context = new TestContext(TestCursor.ARROW);
            cursor.call("beginFrame", screen);
            cursor.call("requestBeam");
            cursor.call("endFrame", screen, context);
            check(context.cursor == TestCursor.RESIZE_EW, "stationary custom slider drag remains pinned, frame=" + frame);
        }
        cursor.call("endDrag");
        TestContext hover = new TestContext(TestCursor.ARROW);
        cursor.call("beginFrame", screen);
        cursor.call("requestHand");
        cursor.call("endFrame", screen, hover);
        check(hover.cursor == TestCursor.POINTING_HAND, "release restores hover on the next native frame");
        for (double[] delta : new double[][]{{0, 1}, {1, 0}, {1, -2}, {-2, 1}}) {
            cursor.call("notifyScroll", delta[0], delta[1]);
            cursor.field("scrollOverrideUntilNanos").setLong(null, Long.MAX_VALUE);
            TestContext context = new TestContext(TestCursor.ARROW);
            cursor.call("beginFrame", screen);
            cursor.call("requestBeam");
            cursor.call("endFrame", screen, context);
            check(context.cursor == (Math.abs(delta[1]) >= Math.abs(delta[0]) ? TestCursor.RESIZE_NS : TestCursor.RESIZE_EW),
                    "scroll override follows the dominant axis");
        }
        cursor.field("scrollOverrideUntilNanos").setLong(null, 0L);
        TestContext expired = new TestContext(TestCursor.ARROW);
        cursor.call("beginFrame", screen);
        cursor.call("requestBeam");
        cursor.call("endFrame", screen, expired);
        check(expired.cursor == TestCursor.IBEAM && cursor.field("scrollOverrideShape").getInt(null) == 0,
                "expired scroll returns to hover and forgets its shape");
        cursor.call("notifyScroll", 0.0, 0.0);
        check(cursor.field("scrollOverrideShape").getInt(null) == 0, "zero scroll never arms a cursor override");
    }

    private static void cachedCursorReplay() throws Exception {
        Harness cursor = new Harness();
        TestMenu screen = new TestMenu();
        TestClient.INSTANCE.currentScreen = screen;
        cursor.call("beginFrame", screen);
        cursor.call("requestHand");
        int cachedShape = (int) cursor.call("requestedShape");
        int cachedPriority = (int) cursor.call("requestedPriority");
        check(cachedShape == cursor.shape("HAND") && cachedPriority == 1, "cache captures the real hover request and priority");
        cursor.call("endFrame", screen, new TestContext(TestCursor.ARROW));
        for (int frame = 0; frame < 5; frame++) {
            TestContext context = new TestContext(TestCursor.ARROW);
            cursor.call("beginFrame", screen);
            cursor.call("replayRequest", cachedShape, cachedPriority);
            cursor.call("endFrame", screen, context);
            check(context.cursor == TestCursor.POINTING_HAND, "cached drawing preserves its custom hand request, frame=" + frame);
        }
        cursor.call("beginDrag", cursor.shape("HRESIZE"));
        TestContext dragging = new TestContext(TestCursor.ARROW);
        cursor.call("beginFrame", screen);
        cursor.call("replayRequest", cachedShape, cachedPriority);
        cursor.call("endFrame", screen, dragging);
        check(dragging.cursor == TestCursor.RESIZE_EW, "live drag overrides cached hover without freezing the cursor");
        cursor.call("endDrag");
        TestContext released = new TestContext(TestCursor.ARROW);
        cursor.call("beginFrame", screen);
        cursor.call("replayRequest", cachedShape, cachedPriority);
        cursor.call("endFrame", screen, released);
        check(released.cursor == TestCursor.POINTING_HAND, "release restores cached hover without waiting for repaint");
        TestContext empty = new TestContext(TestCursor.CROSSHAIR);
        cursor.call("beginFrame", screen);
        cursor.call("replayRequest", cursor.shape("ARROW"), 0);
        cursor.call("endFrame", screen, empty);
        check(empty.submissions == 0, "a cached empty request cannot overwrite a native widget's cursor");
        TestContext beam = new TestContext(TestCursor.ARROW);
        cursor.call("beginFrame", screen);
        cursor.call("requestBeam");
        cursor.call("replayRequest", cursor.shape("HAND"), 5);
        cursor.call("endFrame", screen, beam);
        check(beam.cursor == TestCursor.IBEAM, "cached equal-priority requests cannot displace a live I-beam");
        cursor.call("beginFrame", screen);
        TestClient.INSTANCE.currentScreen = new TestChat();
        cursor.call("replayRequest", cachedShape, cachedPriority);
        check(cursor.field("owner").get(null) == null && cursor.field("requestedPriority").getInt(null) == 0,
                "cached replay clears stale ownership instead of acquiring a native screen's cursor");
        TestContext chat = new TestContext(TestCursor.IBEAM);
        cursor.call("endFrame", screen, chat);
        check(chat.submissions == 0, "cached custom drawing never submits a cursor after a native screen transition");
    }

    private static void screenTransitions() throws Exception {
        Harness cursor = new Harness();
        TestMenu previous = new TestMenu();
        TestClient.INSTANCE.currentScreen = previous;
        cursor.call("beginFrame", previous);
        cursor.call("beginDrag", cursor.shape("HRESIZE"));
        cursor.call("notifyScroll", 0.0, 1.0);
        TestClient.INSTANCE.currentScreen = new TestChat();
        TestContext context = new TestContext(TestCursor.IBEAM);
        cursor.call("endFrame", previous, context);
        check(context.submissions == 0 && context.cursor == TestCursor.IBEAM, "a screen swap during rendering cannot overwrite chat's native cursor");
        check(cursor.field("dragOverrideShape").getInt(null) == 0 && cursor.field("scrollOverrideShape").getInt(null) == 0,
                "screen swap clears both custom drag and scroll state");
        TestMainMenu next = new TestMainMenu();
        TestClient.INSTANCE.currentScreen = next;
        cursor.call("beginFrame", next);
        cursor.call("requestHand");
        cursor.call("endFrame", next, context);
        check(context.cursor == TestCursor.POINTING_HAND, "a different custom root starts without stale overrides");
        cursor.call("reset");
        int submissions = context.submissions;
        cursor.call("endFrame", next, context);
        check(context.submissions == submissions && cursor.field("owner").get(null) == null,
                "screen removal forgets state without writing to the OS or a later screen");
        cursor.call("beginFrame", previous);
        check(cursor.field("owner").get(null) == null, "offscreen custom-root rendering cannot acquire the active cursor");
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream stream = AnimationsCursorScopeChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (stream == null) throw new AssertionError("Missing compiled class: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode owner, String name) {
        return owner.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        return Arrays.stream(method.instructions.toArray()).filter(item -> item instanceof MethodInsnNode)
                .map(item -> (MethodInsnNode) item).toList();
    }

    private static String name(Class<?> type) { return type.getName().replace('.', '/'); }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static final class Harness {
        private final Class<?> type;

        Harness() throws Exception {
            Map<String, String> replacements = Map.of(
                    "net/minecraft/client/MinecraftClient", name(TestClient.class),
                    "net/minecraft/client/gui/DrawContext", name(TestContext.class),
                    "net/minecraft/client/gui/screen/Screen", name(TestScreen.class),
                    "net/minecraft/client/gui/cursor/Cursor", name(TestCursor.class),
                    "net/minecraft/client/gui/cursor/StandardCursors", name(TestCursors.class),
                    MENU + "MenuScreen", name(TestMenu.class),
                    MENU + "MainMenuScreen", name(TestMainMenu.class),
                    MENU + "ItemPickerScreen", name(TestItemPicker.class));
            ClassWriter writer = new ClassWriter(0);
            readClass(CURSOR).accept(new ClassRemapper(writer, new SimpleRemapper(replacements)));
            type = new OfflineClasses().define(writer.toByteArray());
            call("reset");
        }

        boolean owns(TestScreen screen) throws Exception { return (boolean) call("ownsCursor", screen); }
        int shape(String name) throws Exception { return type.getField("SHAPE_" + name).getInt(null); }
        Object call(String name, Object... args) throws Exception {
            Method method = Arrays.stream(type.getMethods()).filter(item -> item.getName().equals(name)).findFirst().orElseThrow();
            return method.invoke(null, args);
        }
        Field field(String name) throws Exception {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }

    private static final class OfflineClasses extends ClassLoader {
        OfflineClasses() { super(AnimationsCursorScopeChecks.class.getClassLoader()); }
        Class<?> define(byte[] bytes) { return defineClass(null, bytes, 0, bytes.length); }
    }

    public static class TestScreen {}
    public static class TestMenu extends TestScreen {}
    public static final class TestMainMenu extends TestScreen {}
    public static final class TestItemPicker extends TestScreen {}
    public static final class TestDerivedMenu extends TestMenu {}
    public static final class TestChat extends TestScreen {}
    public static final class TestInventory extends TestScreen {}
    public static final class TestOtherMod extends TestScreen {}
    public static final class TestOtherPhazeScreen extends TestScreen {}
    public enum TestCursor { ARROW, IBEAM, CROSSHAIR, POINTING_HAND, RESIZE_NS, RESIZE_EW, RESIZE_ALL, NOT_ALLOWED }
    public static final class TestCursors {
        public static final TestCursor ARROW = TestCursor.ARROW, IBEAM = TestCursor.IBEAM,
                POINTING_HAND = TestCursor.POINTING_HAND, RESIZE_NS = TestCursor.RESIZE_NS,
                RESIZE_EW = TestCursor.RESIZE_EW, RESIZE_ALL = TestCursor.RESIZE_ALL, NOT_ALLOWED = TestCursor.NOT_ALLOWED;
    }
    public static final class TestContext {
        TestCursor cursor;
        int submissions;
        TestContext(TestCursor initial) { cursor = initial; }
        public void setCursor(TestCursor cursor) { this.cursor = cursor; submissions++; }
    }
    public static final class TestClient {
        static final TestClient INSTANCE = new TestClient();
        public TestScreen currentScreen;
        public static TestClient getInstance() { return INSTANCE; }
    }
}
