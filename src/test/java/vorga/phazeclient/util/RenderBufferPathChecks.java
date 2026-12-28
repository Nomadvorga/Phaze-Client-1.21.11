package vorga.phazeclient.util;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.Opcodes;
import net.minecraft.client.render.entity.state.TntEntityRenderState;
import vorga.phazeclient.implement.features.modules.overlay.TntCountdown;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class RenderBufferPathChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        blockOverlayUsesBuffers();
        hitboxesUseShaderBackedBuffers();
        tntLabelsUseLateOverlay();
        tntQueueAndFormatting();
        System.out.println("RenderBufferPathChecks: " + checks + " checks passed");
    }

    private static void blockOverlayUsesBuffers() throws Exception {
        ClassNode mixin = readClass("vorga/phazeclient/mixins/WorldRendererBlockOutlineMixin");
        MethodNode outline = method(mixin, "phaze$bufferOutline");
        MethodNode fill = method(mixin, "phaze$drawFill");
        check(calls(outline, "vorga/phazeclient/api/system/render/Render3DUtil", "drawShapeOutline") == 1,
                "custom block outline emits voxel edges through the buffered renderer");
        check(calls(mixin, "vorga/phazeclient/api/system/render/Render3DUtil", "drawBoxFill") == 1,
                "filled block overlay emits faces through the buffered renderer");
        ClassNode geometry = readClass("vorga/phazeclient/api/system/render/Render3DUtil");
        MethodNode shape = method(geometry, "drawShapeOutline");
        MethodNode fillVertices = methodWithCall(geometry, "vertexBoxFill",
                "net/minecraft/client/render/BufferBuilder", "vertex");
        check(calls(shape, "net/minecraft/client/render/BufferBuilder", "vertex") == 0
                        && calls(shape, "vorga/phazeclient/api/system/render/Render3DUtil", "begin") == 1,
                "shape edges use the internal BufferBuilder factory, not a VertexConsumer argument");
        check(calls(fillVertices, "net/minecraft/client/render/BufferBuilder", "vertex") >= 24,
                "block faces write their vertices directly into BufferBuilder");
    }

    private static void hitboxesUseShaderBackedBuffers() throws Exception {
        ClassNode geometry = readClass("vorga/phazeclient/api/system/render/Render3DUtil");
        MethodNode box = methodWithCall(geometry, "drawBox",
                "vorga/phazeclient/api/system/render/Render3DUtil", "drawBoxOutline");
        check(calls(box, "vorga/phazeclient/api/system/render/Render3DUtil", "drawBoxFill") == 1
                        && calls(box, "vorga/phazeclient/api/system/render/Render3DUtil", "drawBoxOutline") == 1,
                "hitbox helper independently emits optional fill and buffered outline");
        MethodNode begin = method(geometry, "begin");
        check(calls(begin, "vorga/phazeclient/api/system/render/WorldOverlayRenderer", "buffer") == 1,
                "world rendering records BufferBuilder batches instead of drawing through consumers");
        ClassNode overlay = readClass("vorga/phazeclient/api/system/render/WorldOverlayRenderer");
        MethodNode pipeline = method(overlay, "pipeline");
        check(calls(pipeline, "com/mojang/blaze3d/pipeline/RenderPipeline$Builder", "withVertexShader") == 1,
                "overlay batch pipeline is shader-backed (including filled hitboxes)");
        check(calls(methodWithCall(overlay, "drawBuffer", "vorga/phazeclient/api/system/draw/GpuDraw", "draw"),
                        "vorga/phazeclient/api/system/draw/GpuDraw", "draw") == 1,
                "buffered overlay batches are submitted through the GPU shader renderer");
        check(hasConstant(pipeline, "position_color") && hasConstant(pipeline, "rendertype_lines"),
                "buffered surfaces and outlines select their shader programs");
    }

    private static void tntLabelsUseLateOverlay() throws Exception {
        ClassNode countdown = readClass("vorga/phazeclient/implement/features/modules/overlay/TntCountdown");
        MethodNode capture = method(countdown, "captureTimer");
        check(hasField(capture, "net/minecraft/client/render/entity/state/TntEntityRenderState", "x")
                        && hasField(capture, "net/minecraft/client/render/entity/state/TntEntityRenderState", "y")
                        && hasField(capture, "net/minecraft/client/render/entity/state/TntEntityRenderState", "z")
                        && hasField(capture, "net/minecraft/client/render/entity/state/TntEntityRenderState", "fuse"),
                "TNT labels snapshot interpolated entity positions and fuse during render-state extraction");

        ClassNode entityMixin = readClass("vorga/phazeclient/mixins/TntEntityRendererMixin");
        MethodNode captureHook = method(entityMixin, "phaze$captureTntCountdown");
        check(calls(captureHook, "vorga/phazeclient/implement/features/modules/overlay/TntCountdown", "captureTimer") == 1
                        && injectionMethodContains(captureHook, "updateRenderState(")
                        && !injectionMethodContains(captureHook, "render(Lnet/minecraft/client/render/entity/state/TntEntityRenderState;"),
                "TNT render state is captured before ordered entity commands rather than at renderer tail");

        MethodNode renderCaptured = method(countdown, "renderCapturedTimers");
        check(calls(capture, countdown.name, "isEnabled") == 1 && calls(renderCaptured, countdown.name, "isEnabled") == 1,
                "disabled or suppressed timers are rejected at extraction and submission");
        String iris = "vorga/phazeclient/api/system/render/IrisCompat";
        check(calls(method(countdown, "beginOverlayFrame"), iris, "isShadowPass") == 1
                        && calls(capture, iris, "isShadowPass") == 1 && calls(renderCaptured, iris, "isShadowPass") == 1,
                "nested shadow passes must not overwrite, append to or consume the main camera queue");
        check(calls(renderCaptured, "vorga/phazeclient/api/system/render/WorldOverlayRenderer", "isRecording") == 1
                        && calls(renderCaptured, "vorga/phazeclient/implement/features/modules/overlay/TntCountdown", "renderTimer") == 1,
                "captured labels are recorded only while the late world overlay is active");
        MethodNode render = method(countdown, "renderTimer");
        check(opcodeCount(render, Opcodes.NEW) == 0 && calls(render, "net/minecraft/client/font/TextRenderer", "getWidth") == 0,
                "individual labels reuse the billboard stack and the frame's measured text width");
        check(calls(render, "net/minecraft/client/font/TextRenderer", "draw") == 1
                        && hasField(render, "vorga/phazeclient/api/system/render/WorldOverlayRenderer", "CONSUMERS"),
                "TNT glyphs retain TextRenderer and VertexConsumerProvider rendering");
        check(hasField(render, "net/minecraft/client/font/TextRenderer$TextLayerType", "SEE_THROUGH")
                        && calls(render, "net/minecraft/client/render/command/OrderedRenderCommandQueue", "submitText") == 0,
                "TNT glyphs use the see-through text layer instead of entity-depth text commands");
        check(calls(render, "net/minecraft/client/util/math/MatrixStack", "multiply") == 1
                        && calls(render, "vorga/phazeclient/implement/features/modules/overlay/TntCountdown", "drawBackground") == 1,
                "labels billboard to the active camera and record their background in the late pass");
        check(opcodeCount(render, Opcodes.DSUB) == 3,
                "captured world positions subtract the camera position exactly once on all axes");

        MethodNode background = method(countdown, "drawBackground");
        MethodInsnNode backgroundBatch = null;
        for (var instruction : background.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals("vorga/phazeclient/api/system/render/WorldOverlayRenderer")
                    && call.name.equals("buffer")) backgroundBatch = call;
        }
        check(backgroundBatch != null && hasField(background, "net/minecraft/client/render/VertexFormats", "POSITION_COLOR")
                        && previousCode(backgroundBatch).getOpcode() == Opcodes.ICONST_0,
                "the TNT background uses a dedicated no-depth color quad so the TNT model cannot occlude it");

        ClassNode worldMixin = readClass("vorga/phazeclient/mixins/TntCountdownWorldRendererMixin");
        MethodNode begin = method(worldMixin, "phaze$beginTntCountdownFrame");
        MethodNode end = method(worldMixin, "phaze$recordTntCountdownLabels");
        check(calls(begin, "vorga/phazeclient/implement/features/modules/overlay/TntCountdown", "beginOverlayFrame") == 1
                        && calls(end, "vorga/phazeclient/implement/features/modules/overlay/TntCountdown", "renderCapturedTimers") == 1,
                "the WorldRenderer captures one frame and records TNT labels before the generic overlay draw");
        check(injectionAt(begin, "HEAD") && injectionAt(end, "TAIL"),
                "TNT snapshots are cleared before extraction and labels enter the late pass after extraction");
    }

    private static void tntQueueAndFormatting() throws Exception {
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        TntCountdown module = TntCountdown.getInstance();
        var count = TntCountdown.class.getDeclaredField("pendingCount");
        var snapshots = TntCountdown.class.getDeclaredField("SNAPSHOTS");
        count.setAccessible(true);
        snapshots.setAccessible(true);
        List<?> pool = (List<?>) snapshots.get(null);
        TntEntityRenderState state = new TntEntityRenderState();
        TntCountdown.beginOverlayFrame();
        module.showText.setValue(true);
        module.setStateSilent(false);
        TntCountdown.captureTimer(state);
        check(count.getInt(null) == 0, "Show Text cannot override disabled TNT Countdown");
        module.setStateSilent(true);
        module.showText.setValue(false);
        TntCountdown.captureTimer(state);
        check(count.getInt(null) == 0, "hidden timers do not enter the queue");
        module.showText.setValue(true);
        TntCountdown.captureTimer(state);
        check(count.getInt(null) == 1, "enabled timers enter the queue");
        Object first = pool.getFirst();
        TntCountdown.renderCapturedTimers(null, null);
        check(count.getInt(null) == 0, "interrupted main-camera submission releases all pending timers");
        for (int i = 0; i < 600; i++) TntCountdown.captureTimer(state);
        check(count.getInt(null) == 600 && pool.getFirst() == first, "reused storage must not limit visible timer count");
        TntCountdown.beginOverlayFrame();
        check(count.getInt(null) == 0 && pool.size() <= 512, "transient peaks do not retain unbounded snapshots");

        for (String mode : List.of("Ticks", "0.0s", "0.00s")) {
            module.timeFormat.setSelected(mode);
            for (float fuse : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -2.5f, -0f, 0f, 0.1f, 2.5f, 200f, 201f, 6000f}) {
                checkTimer(module, mode, fuse);
            }
            // Check both sides of each rounding boundary, including binary float ties.
            float step = mode.equals("Ticks") ? 1.0f : mode.equals("0.0s") ? 2.0f : 0.2f;
            for (int i = 0; i < Math.round(200 / step); i++) {
                float boundary = (i + 0.5f) * step;
                checkTimer(module, mode, Math.nextDown(boundary));
                checkTimer(module, mode, boundary);
                checkTimer(module, mode, Math.nextUp(boundary));
            }
        }
    }

    private static void checkTimer(TntCountdown module, String mode, float fuse) {
        float seconds = Math.max(0.0f, fuse / 20.0f);
        String expected = switch (mode) {
            case "Ticks" -> String.format(Locale.ROOT, "%.0f", fuse);
            case "0.0s" -> String.format(Locale.ROOT, "%.1fs", seconds);
            default -> String.format(Locale.ROOT, "%.2fs", seconds);
        };
        check(module.getDisplayText(fuse).equals(expected), mode + " rounding at " + fuse + " expected " + expected);
    }

    private static boolean injectionAt(MethodNode method, String location) {
        if (method.visibleAnnotations == null) return false;
        for (AnnotationNode annotation : method.visibleAnnotations) {
            if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;")) continue;
            if (annotation.values == null) continue;
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (!annotation.values.get(i).equals("at")) continue;
                Object pointsValue = annotation.values.get(i + 1);
                if (!(pointsValue instanceof List<?> points)) continue;
                for (Object pointValue : points) {
                    if (!(pointValue instanceof AnnotationNode point)) continue;
                    if (point.values == null) continue;
                    for (int j = 0; j < point.values.size(); j += 2) {
                        if (point.values.get(j).equals("value") && location.equals(point.values.get(j + 1))) return true;
                    }
                }
            }
        }
        return false;
    }

    private static int opcodeCount(MethodNode method, int opcode) {
        int count = 0;
        for (var instruction : method.instructions) if (instruction.getOpcode() == opcode) count++;
        return count;
    }

    private static org.objectweb.asm.tree.AbstractInsnNode previousCode(org.objectweb.asm.tree.AbstractInsnNode instruction) {
        var previous = instruction.getPrevious();
        while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
        return previous;
    }

    private static boolean injectionMethodContains(MethodNode method, String fragment) {
        List<AnnotationNode> annotations = new ArrayList<>();
        if (method.visibleAnnotations != null) annotations.addAll(method.visibleAnnotations);
        if (method.invisibleAnnotations != null) annotations.addAll(method.invisibleAnnotations);
        for (AnnotationNode annotation : annotations) {
            if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;") || annotation.values == null) continue;
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (!annotation.values.get(i).equals("method")) continue;
                Object value = annotation.values.get(i + 1);
                if (value instanceof String methodName && methodName.contains(fragment)) return true;
                if (value instanceof List<?> methods && methods.stream().anyMatch(name -> name instanceof String methodName
                        && methodName.contains(fragment))) return true;
            }
        }
        return false;
    }

    private static boolean hasConstant(MethodNode method, String value) {
        for (var instruction : method.instructions) {
            if (instruction instanceof LdcInsnNode constant && value.equals(constant.cst)) return true;
        }
        return false;
    }

    private static boolean hasField(MethodNode method, String owner, String name) {
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.owner.equals(owner) && field.name.equals(name)) return true;
        }
        return false;
    }

    private static long calls(MethodNode method, String owner, String name) {
        long count = 0;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) count++;
        }
        return count;
    }

    private static long calls(ClassNode owner, String callOwner, String callName) {
        long count = 0;
        for (MethodNode method : owner.methods) count += calls(method, callOwner, callName);
        return count;
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream input = RenderBufferPathChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode owner, String name) {
        List<MethodNode> matches = new ArrayList<>();
        for (MethodNode method : owner.methods) if (method.name.equals(name)) matches.add(method);
        if (matches.size() != 1) throw new AssertionError("Expected one method " + name + " in " + owner.name);
        return matches.get(0);
    }

    private static MethodNode methodWithCall(ClassNode owner, String name, String callOwner, String callName) {
        return owner.methods.stream().filter(method -> method.name.equals(name)
                        && calls(method, callOwner, callName) > 0)
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + name + " calling " + callOwner + "." + callName));
    }

    private static void check(boolean success, String message) {
        checks++;
        if (!success) throw new AssertionError(message);
    }
}
