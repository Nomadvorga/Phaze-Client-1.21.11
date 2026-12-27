package vorga.phazeclient.api.system.hud;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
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
        policy();
        transformedReplay();
        paperDollBounds();
        dispatch();
        paperDollNativeComposition();
        captures();
        System.out.println("HUD editor cache checks passed: " + checks + " (no game FPS benchmark)");
    }

    private static void cadence() {
        for (int fps : new int[]{10, 30, 60, 120, 144, 180, 240, 360}) {
            HudAnimationRefreshClock clock = new HudAnimationRefreshClock(fps);
            long interval = 1_000_000_000L / fps;
            long start = 8_000_000_000L;
            check(clock.due(start), "first capture is due");
            clock.captured(start);
            check(!clock.due(start + interval - 1) && clock.due(start + interval), "nanosecond deadline is exact: " + fps);
            check(clock.due(start + interval), "due queries do not consume a failed/skipped capture");
            clock.captured(start + interval * 3 + interval / 3);
            check(!clock.due(start + interval * 4 - 1) && clock.due(start + interval * 4), "late frames retain cadence phase");
            clock.reset();
            check(clock.due(start), "explicit invalidation is immediate");

            for (int displayFps : new int[]{500, 770, 800, 1000, 2000}) {
                clock.reset();
                int count = 0;
                for (int frame = 0; frame < displayFps * 2; frame++) {
                    long now = start + frame * 1_000_000_000L / displayFps;
                    if (clock.due(now)) {
                        clock.captured(now);
                        count++;
                        check(!clock.due(now), "one successful capture per display frame");
                    }
                }
                check(Math.abs(count - fps * 2) <= 1, "uncapped rendering does not increase content refresh: " + fps + "/" + displayFps);
            }
            clock.setFps(fps == 10 ? 30 : 10);
            check(clock.due(start), "changing the refresh setting resets its schedule");
        }

        for (int display : new int[]{144, 165, 240, 800}) {
            var composition = new HudAnimationRefreshClock(120);
            var layer = new HudAnimationRefreshClock(120);
            int captures = 0, outputs = 0;
            for (int frame = 0; frame < display; frame++) {
                long now = frame * 1_000_000_000L / display;
                if (frame != 1 && !composition.due(now)) continue;
                composition.captured(now);
                outputs++;
                if (layer.due(now) || HudRefreshPolicy.followsBatch(120, 120)) {
                    layer.captured(now);
                    captures++;
                }
            }
            check(outputs >= 120 && captures == outputs, "early FPS change cannot desynchronize the editor or blur at " + display);
        }
        HudAnimationRefreshClock parent = new HudAnimationRefreshClock(120);
        HudAnimationRefreshClock selected = new HudAnimationRefreshClock(30);
        int parentCount = 0, selectedCount = 0;
        for (int frame = 0; frame < 2000; frame++) {
            long now = 12_000_000_000L + frame * 1_000_000L;
            if (!parent.due(now)) continue;
            parent.captured(now);
            parentCount++;
            if (selected.due(now) || HudRefreshPolicy.followsBatch(30, 120)) {
                selected.captured(now);
                selectedCount++;
            }
        }
        check(parentCount == 240 && selectedCount == 60, "child captures retain their own rate inside a faster batch");
    }

    private static void policy() {
        for (int configured : new int[]{10, 30, 60, 120}) {
            for (int blurFps : new int[]{10, 60, 120, 180, 240, 360}) {
                check(HudRefreshPolicy.batch(configured, false, blurFps) == configured,
                        "idle chat/menu keep the configured budget");
                check(HudRefreshPolicy.batch(configured, true, blurFps) == Math.max(configured, Math.max(120, blurFps)),
                        "shared blur retains the 120 Hz minimum and any higher configured budget");
                for (boolean blur : new boolean[]{false, true}) {
                    int expected = Math.max(configured, blur ? Math.max(120, blurFps) : 1);
                    check(HudRefreshPolicy.background(blurFps) == Math.max(120, blurFps),
                            "the sampled world follows the same minimum as its compositor");
                    check(HudRefreshPolicy.batch(configured, blur, blurFps, true) == Math.max(120, expected),
                            "live animation refreshes at 120 Hz or a higher blur rate");
                    check(HudRefreshPolicy.edited(configured, blur, blurFps, true) == Math.max(120, expected),
                            "isolated animations retain their cadence");
                    check(HudRefreshPolicy.edited(configured, blur, blurFps) == expected,
                            "selected backgrounds use settings, not mouse/display FPS");
                }
            }
        }
        check(HudRefreshPolicy.edited(0, true, 999) == 360, "refresh settings have bounded safe limits");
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
        int refresh = index(frame, "shouldRefresh"), blit = index(frame, "blit");
        check(sample < logic && logic < refresh && refresh < blit, "live input runs before deciding whether to capture");
        check(index(frame, "drawIsolatedHud") > blit && index(frame, "renderLiveHudEditor") > blit,
                "selected replay and handles follow the shared cache");
        List<MethodInsnNode> panels = calls(method(hud, "renderHudInternal"));
        check(panels.getLast().name.equals("renderBufferedHud")
                        && panels.get(panels.size() - 2).owner.endsWith("/KeystrokesHud"),
                "idle keys and their blur keep the same top position as animated keys");
        List<String> layers = calls(frame).stream().map(call -> call.name)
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
        for (String name : List.of("renderRectHud", "renderConsumableHud", "renderInventoryHud", "renderPaperDollHud")) {
            check(hud.methods.stream().filter(m -> m.name.equals(name)).flatMap(m -> calls(m).stream())
                            .anyMatch(call -> call.name.equals("layout")), name + " uses the common layout");
        }
        check(calls(method(read("vorga/phazeclient/implement/hud/ArmorRenderer"), "draw")).stream()
                .anyMatch(call -> call.name.equals("layout")), "Armor uses the common layout");
        check(hud.methods.stream().noneMatch(m -> m.name.equals("drawPaperDoll")), "PaperDoll has no unthrottled TAIL path");
        check(read("vorga/phazeclient/mixins/InGameHudMixin").methods.stream().noneMatch(m -> m.name.contains("PaperDoll")),
                "PaperDoll has no unthrottled vanilla hook");
        check(hud.methods.stream().flatMap(m -> calls(m).stream()).anyMatch(call -> call.name.equals("renderPaperDollHud")),
                "PaperDoll participates in the common dispatcher");
        check(calls(method(hud, "renderCustomHud")).stream().anyMatch(call -> call.name.equals("hasEnabledPanel")),
                "HUD rendering checks the whole registry, including standalone Pack Display");
        MethodNode child = method(hud, "renderBufferedHudInternal");
        check(index(child, "shouldUpdate") < index(child, "openCapture"), "selected content has an independent clock");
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
        MethodNode capture = method(hud, "captureEditedHudTransform");
        check(index(capture, "capturePadding") < index(capture, "captureAnchored")
                        && index(capture, "anchorX") < index(capture, "captureAnchored")
                        && index(method(hud, "prepareBatchedHudBlit"), "capturePadding") < Integer.MAX_VALUE,
                "model replay uses measured extents in both captures and a separate model pivot");
        check(calls(method(hud, "capturePadding")).stream().anyMatch(c -> c.owner.endsWith("/PaperDollRenderer")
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
        for (String name : List.of("HudBuffer", "BatchedHudBuffer")) {
            ClassNode buffer = read(HUD + name);
            MethodNode clock = buffer.methods.stream().filter(m -> m.name.equals(name.equals("HudBuffer") ? "shouldUpdate" : "shouldRefresh")
                    && m.desc.endsWith("J)Z")).findFirst().orElseThrow();
            check(buffer.methods.stream().flatMap(m -> calls(m).stream()).filter(c -> c.owner.equals(HUD + "HudAnimationRefreshClock")
                    && c.name.equals("captured")).count() == 1, name + " advances only from the capture completion callback");
            check(calls(clock).stream().noneMatch(c -> c.name.equals("nanoTime")), name + " uses the frame timestamp supplied by its caller");
            check(calls(clock).stream().anyMatch(call -> call.name.equals("getFramebufferWidth")), "resize invalidates " + name + " immediately");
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
