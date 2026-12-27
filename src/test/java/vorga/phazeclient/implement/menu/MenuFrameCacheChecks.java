package vorga.phazeclient.implement.menu;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fStack;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import vorga.phazeclient.api.system.animation.FrameRepaint;
import vorga.phazeclient.api.system.shape.batched.GuiClipState;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

public final class MenuFrameCacheChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        dragCoordinates();
        refreshPolicy();
        invalidationsAreNeverAcknowledgedByFailedOrStaleCaptures();
        liveIslandRestoresAllClipSpaces(false);
        liveIslandRestoresAllClipSpaces(true);
        nativeIntegrationContracts();
        System.out.println("Menu frame cache checks passed: " + checks);
    }

    private static void dragCoordinates() {
        MenuDrag drag = new MenuDrag();
        for (float zoom : new float[]{0.9f, 1f, 1.5f}) {
            for (float scale : new float[]{.75f, 1f, 1.25f, 2f}) {
                double startX = 223.125 * scale, startY = 201.75 * scale;
                drag.begin(150, 160, startX, startY, scale);
                check(drag.x(startX, scale, 400, 1000, zoom) == 150, "no initial rounding jump");
                int single = drag.x(startX + 41 * scale, scale, 400, 1000, zoom);
                check(single == 191, "cursor keeps up with zoomed header");
                for (int i = 1; i <= 41; i++) {
                    check(drag.x(startX + i * scale, scale, 400, 1000, zoom) == 150 + i, "independent of event count");
                    check(drag.y(startY - i * scale, scale, 200, 800, zoom) == 160 - i, "independent Y axis");
                }
                check(drag.x(startX + 147 * scale, scale, 400, 1000, zoom) == 300, "snap at radius");
                check(drag.x(startX + 146 * scale, scale, 400, 1000, zoom) == 296, "outside radius");
                int inset = zoom > 1 ? 100 : 0;
                check(drag.x(-10000, scale, 400, 1000, zoom) == inset, "clamp left");
                check(drag.x(10000, scale, 400, 1000, zoom) == 600 - inset, "clamp right");
            }
        }
    }

    private static void refreshPolicy() {
        MenuFrameCache.State state = new MenuFrameCache.State();
        long now = 1_000_000_000L;
        check(!state.mayReplay(now, 5, 0), "a cold cache cannot replay");
        state.complete(state.begin(), 5, now, Long.MAX_VALUE, 0, 0, true);
        check(state.mayReplay(now + 1, 5, 0), "unchanged static content replays");
        check(!state.mayReplay(now + 1, 6, 0), "pointer/layout/category key changes redraw");
        check(!state.mayReplay(now + 1, 5, 1), "new published data invalidates an idle snapshot");
        check(state.mayReplay(now + MenuFrameCache.IDLE_REFRESH_NANOS - 1, 5, 0), "idle replay lasts less than 250 ms");
        check(!state.mayReplay(now + MenuFrameCache.IDLE_REFRESH_NANOS, 5, 0), "the exact idle refresh boundary redraws");
        state.complete(state.begin(), 5, now, now + 30, 0, 0, true);
        check(state.mayReplay(now + 29, 5, 0) && !state.mayReplay(now + 30, 5, 0), "caret/animation deadlines shorten idle refresh");
        state.complete(state.begin(), 5, now, Long.MIN_VALUE, 0, 0, true);
        check(!state.mayReplay(now + 1, 5, 0), "active animations redraw on the next frame");
        state.invalidate(now);
        state.complete(state.begin(), 5, now, Long.MAX_VALUE, 0, 0, true);
        check(!state.mayReplay(now + MenuFrameCache.INPUT_SETTLE_NANOS - 1, 5, 0), "input keeps rendering through the settling interval");
        check(state.mayReplay(now + MenuFrameCache.INPUT_SETTLE_NANOS, 5, 0), "the settled input frame can replay again");
        long wrap = Long.MAX_VALUE - 100;
        state.complete(state.begin(), 5, wrap, Long.MAX_VALUE, 0, 0, true);
        check(state.mayReplay(wrap + 200, 5, 0), "normal nanoTime wrap does not break idle replay");
        check(!state.mayReplay(wrap + MenuFrameCache.IDLE_REFRESH_NANOS, 5, 0), "nanoTime wrap still expires at the deadline");
    }

    private static void invalidationsAreNeverAcknowledgedByFailedOrStaleCaptures() {
        MenuFrameCache.State state = new MenuFrameCache.State();
        long now = 1_000_000_000L, token = state.begin();
        state.complete(token, 1, now, Long.MAX_VALUE, 1, 1, false);
        check(!state.mayReplay(now + 1, 1, 1), "failed/partial layer captures remain invalid");
        token = state.begin();
        state.invalidate(now);
        state.complete(token, 1, now, Long.MAX_VALUE, 1, 1, true);
        check(!state.mayReplay(now + MenuFrameCache.INPUT_SETTLE_NANOS, 1, 1), "input during capture cannot be overwritten by capture completion");
        token = state.begin();
        state.complete(token, 1, now, Long.MAX_VALUE, 1, 2, true);
        check(!state.mayReplay(now + MenuFrameCache.INPUT_SETTLE_NANOS, 1, 2), "data arriving during capture requires another extraction");
        token = state.begin();
        state.release();
        state.complete(token, 1, now, Long.MAX_VALUE, 1, 1, true);
        check(!state.mayReplay(now + 1, 1, 1), "screen removal/reload during capture cannot resurrect released content");
        long version = FrameRepaint.version();
        state.complete(state.begin(), 1, now, Long.MAX_VALUE, version, version, true);
        MenuFrameCache.onResourcesReloaded();
        check(!state.mayReplay(now + 1, 1, FrameRepaint.version()), "resource reload invalidates previously captured pixels");
        state.begin();
        check(!state.mayReplay(now + 1, 1, version), "an exception before completion leaves the old frame invalid");
    }

    private static void liveIslandRestoresAllClipSpaces(boolean throwing) throws Exception {
        DrawContext context = context();
        context.getMatrices().translate(7, 11).scale(0.75F);
        Matrix3x2f original = new Matrix3x2f(context.getMatrices());
        ScreenRect outer = new ScreenRect(0, 0, 500, 300);
        context.scissorStack.push(outer);
        GuiClipState.onBox(1, 2, 490, 280);
        RenderSystem.enableScissorForRenderTypeDraws(1, 2, 490, 280);
        MenuFrameCache.Clip originalClip = MenuFrameCache.Clip.current(context);
        ScreenRect inner = new ScreenRect(20, 30, 100, 80);
        MenuFrameCache.Clip islandClip = new MenuFrameCache.Clip(true, 4, 5, 60, 70, true, 4, 5, 60, 70, inner);
        Matrix3x2f islandMatrix = new Matrix3x2f().translate(40, 50).scale(1.5F);
        FrameRepaint.reset(); FrameRepaint.at(1234);
        long version = FrameRepaint.version();
        IllegalStateException expected = new IllegalStateException("fixture island failure");
        MenuFrameCache.Island island = new MenuFrameCache.Island(live -> {
            check(live.getMatrices().equals(islandMatrix), "island receives the captured transform exactly once");
            check(live.scissorStack.peekLast().equals(inner), "native GUI elements receive the captured parent clip");
            check(GuiClipState.boxX() == 4 && GuiClipState.boxY() == 5, "the mixed native stream receives the island clip");
            FrameRepaint.now();
            FrameRepaint.invalidate();
            if (throwing) throw expected;
        }, islandMatrix, islandClip);
        try {
            island.run(context);
            check(!throwing, "normal island completed");
        } catch (IllegalStateException failure) {
            check(throwing && failure == expected, "the original live-island failure propagates");
        }
        check(context.getMatrices().equals(original) && originalClip.matches(context),
                "normal and exceptional exits restore matrix, native scissor, mirror and vanilla clip");
        check(context.scissorStack.peekLast().equals(outer) && context.scissorStack.pop() == null,
                "the island leaves the caller's native clip stack balanced");
        check(FrameRepaint.deadline() == 1234 && FrameRepaint.version() == version + 1,
                "live animation is isolated while external data invalidation survives");
        GuiClipState.onDisable(); RenderSystem.disableScissorForRenderTypeDraws(); FrameRepaint.reset();
    }

    private static void nativeIntegrationContracts() throws Exception {
        ClassNode cache = read(MenuFrameCache.class);
        MethodNode render = method(cache, "render");
        List<String> renderCalls = calls(render);
        check(renderCalls.contains("mayReplay") && renderCalls.contains("matches") && renderCalls.contains("version"),
                "live rendering checks deadline/key, target/size/clip and publication version before replay");
        check(renderCalls.indexOf("replay") < renderCalls.indexOf("replayRequest"), "cached cursor request is published only after successful replay");
        check(renderCalls.indexOf("trackResources") < renderCalls.indexOf("mayReplay")
                        && calls(method(cache, "trackResources")).contains("registerReloader"),
                "the real resource manager is subscribed before cache replay can use old pixels");
        check(calls(method(cache, "canCapture")).containsAll(List.of("isActive", "isFlushing",
                        "getFramebufferWidth", "getFramebufferHeight", "getColorAttachmentView", "getDepthAttachmentView")),
                "nested captures and mismatched output dimensions/attachments bypass the menu cache");
        List<String> target = calls(method(read(nested("FrameTarget")), "matches"));
        check(target.containsAll(List.of("getFramebuffer", "getColorAttachmentView", "getDepthAttachmentView",
                        "getFramebufferWidth", "getFramebufferHeight", "getScaledWidth", "getScaledHeight", "getScaleFactor", "equals", "matches")),
                "replay checks target identity, both attachment identities, physical/GUI sizes, scale, transform and clip");
        List<String> open = calls(method(read(nested("Layer")), "openCapture"));
        check(open.indexOf("flush") < open.indexOf("clearColorAndDepthTextures")
                        && open.indexOf("clearColorAndDepthTextures") < open.indexOf("begin"),
                "all stream kinds drain before a layer is cleared and capture changes the output target");
        List<String> close = calls(method(cache, "closeCapture"));
        check(close.containsAll(List.of("commit", "close", "abortThrough", "addSuppressed", "closed")),
                "failed or unbalanced nested captures unwind through their owner without hiding the original failure");
        check(method(cache, "release").tryCatchBlocks.stream().anyMatch(block -> block.type == null),
                "capture-close failure cannot skip layer disposal");
        List<String> replay = calls(method(cache, "replay"));
        check(replay.equals(List.of("drawCached", "hasContent", "hasContent", "drawCached", "run", "drawCached")),
                "warm replay retains under/live-island/over ordering");
        ClassNode menu = read(MenuScreen.class);
        for (String input : new String[]{"openGui", "mouseClicked", "mouseReleased", "mouseDragged", "mouseScrolled", "keyPressed", "keyReleased", "charTyped"}) {
            check(calls(method(menu, input)).getFirst().equals("invalidateFrame"), "every input invalidates before early returns: " + input);
        }
        List<String> cacheable = calls(method(menu, "isFrameCacheable"));
        check(cacheable.contains("hasVisibleWindows") && cacheable.stream().filter("shouldRender"::equals).count() == 2,
                "visible modal/window fades bypass caching");
        List<String> removed = calls(method(menu, "removed"));
        check(removed.contains("closeCosmeticsView") && removed.contains("release"), "screen removal preserves cosmetics cleanup and releases cache layers");
        check(calls(method(menu, "frameCacheKey")).containsAll(List.of("messagesVersion", "getStatusChangedAt", "getConversations")),
                "stationary-pointer message updates and action errors enter the frame key");
        List<Class<?>> types = new ArrayList<>(List.of(MenuFrameCache.class));
        types.addAll(List.of(MenuFrameCache.class.getDeclaredClasses()));
        for (Class<?> type : types) {
            boolean nativeSafe = true;
            for (MethodNode method : read(type).methods) {
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call) {
                        nativeSafe &= !call.owner.startsWith("org/lwjgl/opengl/") && !call.owner.startsWith("org/lwjgl/glfw/");
                    }
                }
            }
            check(nativeSafe, "cache does not query raw GL state or bypass cursor ownership: " + type.getSimpleName());
        }
    }

    private static Class<?> nested(String simpleName) {
        for (Class<?> type : MenuFrameCache.class.getDeclaredClasses()) {
            if (type.getSimpleName().equals(simpleName)) return type;
        }
        throw new AssertionError("Missing menu cache helper: " + simpleName);
    }

    private static DrawContext context() throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field unsafe = unsafeType.getDeclaredField("theUnsafe"); unsafe.setAccessible(true);
        DrawContext context = (DrawContext) unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe.get(null), DrawContext.class);
        Field matrices = DrawContext.class.getDeclaredField("matrices"); matrices.setAccessible(true);
        matrices.set(context, new Matrix3x2fStack(16));
        var constructor = DrawContext.ScissorStack.class.getDeclaredConstructor(); constructor.setAccessible(true);
        Field scissor = DrawContext.class.getDeclaredField("scissorStack"); scissor.setAccessible(true);
        scissor.set(context, constructor.newInstance());
        return context;
    }

    private static ClassNode read(Class<?> type) throws Exception {
        ClassNode node = new ClassNode();
        try (InputStream input = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            if (input == null) throw new AssertionError("Missing bytecode for " + type.getName());
            new ClassReader(input).accept(node, 0);
        }
        return node;
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(value -> value.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<String> calls(MethodNode method) {
        List<String> names = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) names.add(call.name);
        }
        return names;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
