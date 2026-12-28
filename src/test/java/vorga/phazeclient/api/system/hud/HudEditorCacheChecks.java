package vorga.phazeclient.api.system.hud;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class HudEditorCacheChecks {
    private static final String HUD = "vorga/phazeclient/api/system/hud/";
    private static int checks;

    public static void main(String[] args) throws Exception {
        cadence();
        transformedReplay();
        paperDollBounds();
        dispatch();
        paperDollNativeComposition();
        captures();
        System.out.println("HUD editor cache checks passed: " + checks + " (no game FPS benchmark)");
    }

    private static void cadence() {
        int fps = HudAnimationRefreshClock.HZ;
        check(fps == 120, "shared composition target");
        var clock = new HudAnimationRefreshClock();
        long interval = 1_000_000_000L / fps;
        long start = 8_000_000_000L;
        check(clock.due(start), "first capture is due");
        clock.captured(start);
        check(!clock.due(start + interval - 1) && clock.due(start + interval), "nanosecond deadline is exact");
        check(clock.due(start + interval), "due queries do not consume a failed/skipped capture");
        clock.captured(start + interval * 3 + interval / 3);
        check(!clock.due(start + interval * 4 - 1) && clock.due(start + interval * 4), "late frames retain cadence phase");
        long early = start + interval * 3 + interval / 2;
        clock.captured(early);
        check(!clock.due(start + interval * 4) && clock.due(early + interval), "early publication reschedules the whole HUD");
        clock.reset();
        check(clock.due(start), "explicit invalidation is immediate");

        for (int display : new int[]{30, 60, 90, 120, 144, 165, 240, 500, 770, 800, 1000, 2000}) {
            clock.reset();
            int count = 0;
            for (int frame = 0; frame < display * 2; frame++) {
                long now = start + frame * 1_000_000_000L / display;
                if (!clock.due(now)) continue;
                clock.captured(now);
                count++;
                check(!clock.due(now), "one successful capture per display frame");
            }
            check(count == Math.min(fps, display) * 2, "composition follows the available frame rate up to 120 Hz at " + display);
        }
    }

    private static void transformedReplay() {
        Random random = new Random(0xD12A6);
        for (int i = 0; i < 10_000; i++) {
            int fw = 320 + random.nextInt(2000), fh = 240 + random.nextInt(1200);
            float x = random.nextFloat() * (fw - 100), y = random.nextFloat() * (fh - 60);
            float width = 16 + random.nextFloat() * 80, height = 12 + random.nextFloat() * 48;
            float scale = 0.5F + random.nextFloat() * 5.5F, padding = random.nextFloat() * 20;
            HudCachedTransform cached = HudCachedTransform.capture(x, y, width, height, scale, padding, fw, fh);
            check(cached != null, "visible positive bounds produce a crop");
            check(cached.left() >= 0 && cached.top() >= 0 && cached.right() <= fw && cached.bottom() <= fh,
                    "crop is inside the texture");
            check(cached.left() <= x && cached.top() <= y && cached.right() >= x + width && cached.bottom() >= y + height,
                    "crop keeps the full widget and fractional edges");
            float liveX = random.nextFloat() * fw, liveY = random.nextFloat() * fh;
            float liveScale = 0.5F + random.nextFloat() * 5.5F;
            close(cached.mapX(x, liveX, liveScale), liveX, "mouse translation is live");
            close(cached.mapY(y, liveY, liveScale), liveY, "vertical translation is live");
            close(cached.mapX(x + width, liveX, liveScale), liveX + width * liveScale / scale, "resizing changes replay width");
            close(cached.mapY(y + height, liveY, liveScale), liveY + height * liveScale / scale, "resizing changes replay height");
            check(cached.x() == x && cached.y() == y && cached.scale() == scale, "live motion never overwrites the published transform");
        }
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            check(HudCachedTransform.capture(invalid, 10, 20, 20, 1, 4, 200, 100) == null, "invalid position rejected");
            check(HudCachedTransform.capture(10, 10, 20, 20, invalid, 4, 200, 100) == null, "invalid scale rejected");
            check(HudCachedTransform.capture(10, 10, 20, 20, 1, invalid, 200, 100) == null, "invalid crop padding rejected");
        }
        check(HudCachedTransform.capture(10, 10, 0, 20, 1, 4, 200, 100) == null, "empty widget rejected");
        check(HudCachedTransform.capture(250, 10, 20, 20, 1, 4, 200, 100) == null, "offscreen widget has no replay");
        check(HudCachedTransform.capture(10, 10, 20, 20, 1, 4, 0, 100) == null, "minimized target rejected");
    }

    private static void dispatch() throws Exception {
        ClassNode hud = read("vorga/phazeclient/implement/hud/CustomHudRenderer");
        MethodNode frame = method(hud, "renderCustomHud");
        int sample = index(frame, "sampleFrame"), logic = index(frame, "updateCachedHudInteractions");
        MethodNode replay = method(read("vorga/phazeclient/implement/hud/HudLayers"), "replay");
        int refresh = index(frame, "shouldRefresh"), composite = index(frame, "replay");
        check(sample < logic && logic < refresh && refresh < composite, "live input runs before deciding whether to capture");
        check(index(replay, "blit") < index(replay, "drawIsolatedHud") && index(frame, "renderLiveHudEditor") > composite,
                "selected replay and handles follow the shared cache");
        MethodNode dispatch = method(hud, "renderHudInternal");
        check(index(dispatch, "drawOrder") < index(dispatch, "renderBufferedHudInternal")
                        && index(dispatch, "renderBufferedHudInternal") < Integer.MAX_VALUE,
                "the dispatcher follows the registered order");
        for (var instruction : dispatch.instructions) {
            check(!(instruction instanceof InvokeDynamicInsnNode) && instruction.getOpcode() != Opcodes.NEW,
                    "no per-panel callbacks or wrappers allocated during dispatch");
        }
        check(calls(dispatch).stream().noneMatch(call -> call.name.equals("iterator")
                        || call.owner.startsWith("vorga/phazeclient/implement/features/modules/hud/")
                        && !call.owner.endsWith("/RectHudModule")), "no panel enumeration or iterator in the hot path");
        List<String> layers = calls(replay).stream().map(call -> call.name)
                .filter(name -> name.equals("drawIsolatedHud") || name.equals("drawLive")).toList();
        check(layers.equals(List.of("drawIsolatedHud", "drawLive", "drawIsolatedHud")),
                "selected keys replay their blur first and other selected panels replay over the live keys");
        for (MethodInsnNode call : calls(frame)) if (call.name.equals("shouldRefresh")) {
            check(call.desc.equals("(ZJ)Z") && call.getPrevious() instanceof MethodInsnNode now
                    && now.name.equals("nowNs") && now.getPrevious().getPrevious().getOpcode() == Opcodes.ICONST_0,
                    "chat/mouse state never forces a capture and the deadline uses the sampled clock");
        }
        MethodNode sampleFrame = method(hud, "sampleFrame");
        check(calls(sampleFrame).stream().filter(call -> call.name.equals("glfwGetMouseButton")).count() == 2
                && calls(sampleFrame).stream().anyMatch(call -> call.name.equals("advance")),
                "left and right buttons sampled once for clicks and live keys");
        check(calls(method(hud, "renderHudInternal")).stream().noneMatch(call -> call.name.equals("glfwGetMouseButton")),
                "captures never poll buttons a second time");
        MethodNode capture = method(hud, "captureBatch");
        check(index(capture, "beginCapture") < index(capture, "isCaptureActive")
                        && index(capture, "isCaptureActive") < index(capture, "captureBaseFrameForBlur")
                        && index(capture, "captureBaseFrameForBlur") < index(capture, "renderHudInternal"),
                "only a successful batch capture samples the world before drawing its widgets");
        MethodNode input = method(hud, "updateCachedHudInteractions");
        check(calls(input).stream().noneMatch(call -> call.name.equals("invalidate") || call.name.startsWith("render")
                        || call.name.equals("drawItem") || call.name.equals("openCapture") || call.name.equals("computeLayout")),
                "mouse input neither renders content nor dirties caches");
        check(calls(input).stream().anyMatch(call -> call.name.equals("selectIsolatedHud")), "input only changes cache membership on selection/release");
        ClassNode editor = read("vorga/phazeclient/implement/hud/HudEditor");
        check(index(input, "updateCached") < index(input, "selectIsolatedHud"), "select after the common editor handles input");
        check(calls(method(editor, "updateCached")).stream().anyMatch(call -> call.name.equals("update")),
                "cached input uses the common drag and resize handler");
        MethodNode layout = method(hud, "layout");
        check(index(layout, "isBatchPass") < index(layout, "update"), "layout keeps direct input out of captures");
        ClassNode painter = read("vorga/phazeclient/implement/hud/HudPanelPainter");
        for (String name : List.of("renderRectHud", "renderConsumableHud", "renderInventoryHud", "renderPaperDollHud")) {
            check(painter.methods.stream().filter(m -> m.name.equals(name)).flatMap(m -> calls(m).stream())
                            .anyMatch(call -> call.name.equals("layout")), name + " uses the common layout");
        }
        check(calls(method(read("vorga/phazeclient/implement/hud/ArmorRenderer"), "draw")).stream()
                .anyMatch(call -> call.name.equals("layout")), "Armor uses the common layout");
        check(hud.methods.stream().noneMatch(m -> m.name.equals("drawPaperDoll")), "PaperDoll has no unthrottled TAIL path");
        check(read("vorga/phazeclient/mixins/InGameHudMixin").methods.stream().noneMatch(m -> m.name.contains("PaperDoll")),
                "PaperDoll has no unthrottled vanilla hook");
        ClassNode bindings = read("vorga/phazeclient/implement/hud/HudPanelRenderers");
        check(java.util.Arrays.stream(method(bindings, "register").instructions.toArray())
                        .filter(i -> i instanceof InvokeDynamicInsnNode)
                        .flatMap(i -> java.util.Arrays.stream(((InvokeDynamicInsnNode) i).bsmArgs))
                        .anyMatch(arg -> arg instanceof Handle handle && handle.getOwner().equals(painter.name)
                                && handle.getName().equals("renderPaperDollHud")),
                "PaperDoll participates in the common dispatcher");
        check(calls(method(hud, "renderCustomHud")).stream().anyMatch(call -> call.name.equals("hasEnabledPanel")),
                "HUD rendering checks the whole registry, including standalone Pack Display");
        MethodNode child = method(hud, "renderBufferedHudInternal");
        check(index(frame, "hasEnabledPanel") < index(frame, "prescanBlurStateFlips")
                        && index(frame, "discardPanels") < sample
                        && index(method(hud, "discardPanels"), "discardContent") < Integer.MAX_VALUE,
                "an empty HUD drops cached content before scanning blur or polling input");
        check(index(child, "draw") < index(child, "openCapture"), "neighbour draws are flushed before child capture");
    }

    private static void paperDollBounds() {
        for (int[] frame : new int[][]{{320, 240}, {1920, 1080}, {2560, 1440}, {3440, 1440}}) {
            int width = frame[0], height = frame[1];
            for (float guiScale : new float[]{1, 2, 3, 4}) {
                float x = width * 0.4F, y = height * 0.3F, scale = 1.5F * guiScale;
                float left = x - 25 * scale;
                HudCachedTransform local = HudCachedTransform.captureAnchored(x, left, y, 50 * scale, 60 * scale,
                        scale, 4 * scale, width, height);
                check(local != null && local.left() == Math.max(0, (int) Math.floor(left - 4 * scale))
                                && local.right() == Math.min(width, (int) Math.ceil(left + 54 * scale)),
                        "local model capture includes both sides of the center pivot");
                close(local.mapX(x, x + 17, scale * 1.25F), x + 17, "model pivot follows drag and resize");
                HudCachedTransform cached = HudCachedTransform.captureAnchored(x, left, y, 50 * scale, 60 * scale,
                        scale, Math.max(width, height), width, height);
                check(cached != null && cached.left() == 0 && cached.top() == 0
                                && cached.right() == width && cached.bottom() == height,
                        "unknown vehicle or cosmetic bounds retain full frame fallback");
                close(cached.mapX(x - 80 * scale, x + 17, scale * 1.25F), x + 17 - 100 * scale,
                        "cosmetics outside the panel follow cached drag/scale");
            }
        }
    }

    private static void paperDollNativeComposition() throws Exception {
        ClassNode hud = read("vorga/phazeclient/implement/hud/CustomHudRenderer");
        check(hud.methods.stream().flatMap(m -> calls(m).stream()).noneMatch(c -> c.owner.endsWith("/KillStreakHud")),
                "retired Kill Streak no longer participates in HUD rendering");
        ClassNode layers = read("vorga/phazeclient/implement/hud/HudLayers");
        MethodNode capture = method(layers, "captureEditedHudTransform");
        check(index(capture, "capturePadding") < index(capture, "captureAnchored")
                        && index(capture, "anchorX") < index(capture, "captureAnchored")
                        && index(method(layers, "prepareBatchedHudBlit"), "capturePadding") < Integer.MAX_VALUE,
                "model replay uses measured extents in both captures and a separate model pivot");
        check(calls(method(layers, "capturePadding")).stream().anyMatch(c -> c.owner.endsWith("/PaperDollRenderer")
                        && c.name.equals("capturePadding")), "native model renderer supplies crop padding");
        check(calls(capture).stream().anyMatch(c -> c.owner.equals("java/lang/Math") && c.name.equals("max")
                        && c.desc.equals("(II)I")), "PaperDoll retains a full framebuffer fallback for unbounded models");
        ClassNode renderer = read("vorga/phazeclient/implement/hud/PaperDollRenderer");
        MethodNode draw = method(renderer, "draw");
        check(index(draw, "getScaledWidth") < index(draw, "addSpecialElement")
                        && index(draw, "getScaledHeight") < index(draw, "addSpecialElement"),
                "native model placement knows viewport dimensions before the outer drag crop");
        check(index(draw, "flush") < index(draw, "createNewRootLayer")
                        && index(draw, "createNewRootLayer") < index(draw, "addSpecialElement"),
                "native PaperDoll submission follows prior HUD work on a new root layer");
        check(index(draw, "use") < index(draw, "flush")
                        && calls(draw).stream().anyMatch(c -> c.name.equals("flush") && c.owner.endsWith("/MsdfBatch"))
                        && calls(draw).stream().noneMatch(c -> c.name.startsWith("flush") && c.owner.endsWith("/GuiBatch")),
                "PaperDoll drains the independent native stream without submitting queued GUI draws");
        MethodNode waila = method(read("vorga/phazeclient/implement/hud/WailaRenderer"), "renderWailaHud");
        check(index(waila, "renderRectHud") < index(waila, "drawItem")
                        && index(waila, "drawItem") < index(waila, "renderScaledHudTextColored")
                        && index(waila, "renderScaledHudTextColored") < Integer.MAX_VALUE
                        && calls(waila).stream().noneMatch(c -> c.name.equals("draw") || c.name.startsWith("flush")),
                "Waila queues background, item and text in order without a GUI submission barrier");
        check(calls(draw).stream().noneMatch(c -> c.name.equals("beginCapture") || c.name.equals("drawEntity")),
                "PaperDoll preserves the 1.21.11 special-element compositor");
        MethodNode extract = method(renderer, "extractRenderState");
        check(calls(draw).stream().anyMatch(c -> c.owner.equals(renderer.name) && c.name.equals(extract.name)),
                "every deferred PaperDoll part uses the sanitized extraction path");
        boolean suppressesName = false;
        for (AbstractInsnNode instruction : extract.instructions) {
            if (instruction instanceof FieldInsnNode field && field.name.equals("displayName")
                    && field.getOpcode() == Opcodes.PUTFIELD && field.getPrevious().getOpcode() == Opcodes.ACONST_NULL) {
                suppressesName = true;
            }
        }
        check(suppressesName, "deferred entity state continues to suppress nametags");
        ClassNode doll = read("vorga/phazeclient/implement/features/modules/hud/PaperDoll");
        MethodNode constructor = method(doll, "<init>");
        check(calls(constructor).stream().filter(c -> c.name.equals("selected"))
                        .anyMatch(c -> c.getPrevious() instanceof LdcInsnNode value && "Static".equals(value.cst)),
                "new PaperDoll profiles default to Static");
        for (String hidden : List.of("otherSection", "cornerRounding")) {
            boolean hidesSetting = false;
            for (AbstractInsnNode instruction : constructor.instructions) {
                if (!(instruction instanceof FieldInsnNode field) || !field.name.equals(hidden)) continue;
                for (AbstractInsnNode next = instruction.getNext(); next != null; next = next.getNext()) {
                    if (next instanceof MethodInsnNode call) {
                        hidesSetting = call.name.equals("setVisible");
                        break;
                    }
                }
            }
            check(hidesSetting, "PaperDoll hides inherited " + hidden);
        }
    }

    private static void captures() throws Exception {
        MethodNode redirect = method(read("vorga/phazeclient/mixins/MinecraftClientMixin"), "phaze$redirectFramebufferToBatchCapture");
        check(calls(redirect).stream().anyMatch(call -> call.owner.equals(HUD + "HudBuffer") && call.name.equals("getActiveCaptureFramebuffer")),
                "render layers rebind the innermost framebuffer");
        check(calls(method(read(HUD + "HudCapture"), "close")).stream().anyMatch(call -> call.name.equals("restoreCaptureTarget")),
                "child exit restores its parent framebuffer reference and sentinel");
        check(calls(method(read(HUD + "HudBuffer"), "abortAllCaptures")).stream().anyMatch(call -> call.owner.equals(HUD + "HudCapture") && call.name.equals("abortAll")),
                "lifecycle aborts the stack in nesting order, not weak-set order");
        ClassNode batch = read(HUD + "BatchedHudBuffer");
        MethodNode clock = batch.methods.stream().filter(m -> m.name.equals("shouldRefresh")
                && m.desc.equals("(ZJ)Z")).findFirst().orElseThrow();
        check(batch.methods.stream().flatMap(m -> calls(m).stream()).filter(c -> c.owner.equals(HUD + "HudAnimationRefreshClock")
                && c.name.equals("captured")).count() == 1, "one publication advances the shared clock");
        check(calls(clock).stream().noneMatch(c -> c.name.equals("nanoTime")), "use the supplied frame timestamp");
        check(index(clock, "getFramebufferWidth") < index(clock, "due"), "resize invalidates the batch immediately");
        ClassNode selected = read(HUD + "HudBuffer");
        check(index(method(selected, "openCapture"), "getFramebufferWidth") < Integer.MAX_VALUE, "child capture follows resize");
        for (ClassNode layer : List.of(selected, read("vorga/phazeclient/api/system/shape/implement/Blur"))) {
            check(layer.fields.stream().noneMatch(f -> f.desc.equals("L" + HUD + "HudAnimationRefreshClock;")),
                    layer.name + " follows every composition without a second clock");
        }
        MethodNode transformed = method(read(HUD + "HudBlit"), "drawTransformed");
        check(calls(transformed).stream().noneMatch(call -> call.name.equals("getFramebuffer") || call.name.contains("TexParameter") || call.name.equals("setTexFilter")),
                "transformed composition neither rebinds main nor changes texture filtering");
        check(calls(transformed).stream().anyMatch(call -> call.name.equals("capture")) && !transformed.tryCatchBlocks.isEmpty(),
                "transformed replay restores GL state on all exits");
        check(read(HUD + "HudBuffer").fields.stream().anyMatch(f -> f.name.equals("textureFilter") && (f.access & Opcodes.ACC_FINAL) != 0),
                "filtering is an owned per-buffer allocation policy");
    }

    private static void close(float actual, float expected, String message) {
        check(Math.abs(actual - expected) <= Math.max(0.001F, Math.abs(expected) * 0.000001F), message);
    }

    private static ClassNode read(String name) throws Exception {
        try (InputStream input = HudEditorCacheChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) if (instruction instanceof MethodInsnNode call) result.add(call);
        return result;
    }

    private static int index(MethodNode method, String name) {
        return calls(method).stream().filter(call -> call.name.equals(name)).mapToInt(method.instructions::indexOf).min().orElse(Integer.MAX_VALUE);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
