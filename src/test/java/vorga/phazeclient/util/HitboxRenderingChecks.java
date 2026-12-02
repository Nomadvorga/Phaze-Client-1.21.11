package vorga.phazeclient.util;

import net.minecraft.client.render.DrawStyle;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.debug.gizmo.BoxGizmo;
import net.minecraft.world.debug.gizmo.GizmoCollector;
import net.minecraft.world.debug.gizmo.GizmoDrawer;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import net.minecraft.world.debug.gizmo.TextGizmo;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** CPU-only style, retained-gizmo, submission-proof and mapped injection regressions. */
public final class HitboxRenderingChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        styleParity();
        retainedStyles();
        nativeGeometry();
        submissionProof();
        injectionContract();
        System.out.println("HitboxRenderingChecks: " + checks + " checks passed");
    }

    private static void styleParity() {
        HitboxStyleCache cache = new HitboxStyleCache();
        int[] colors = {0, -1, 0x01ABCDEF, 0x80FEDCBA, 0xFFFF3030};
        float[] widths = {1, 1.5F, 6, 0, -0.0F, -1, Float.NaN, Float.POSITIVE_INFINITY};
        float[] opacities = {0, -0.0F, 0.3F, 0.5F, 1, -1, 2, Float.NaN,
                Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.intBitsToFloat(0x7FC00001)};
        for (boolean targeted : new boolean[]{false, true}) {
            for (boolean filled : new boolean[]{false, true}) {
                for (int color : colors) for (float width : widths) for (float opacity : opacities) {
                    assertStyle(cache.get(targeted, color, width, filled, opacity), color, width, filled, opacity);
                }
            }
        }
        Random random = new Random(474506);
        for (int i = 0; i < 10_000; i++) {
            int color = random.nextInt();
            float width = random.nextFloat() * 5 + 1;
            float opacity = random.nextFloat() * 3 - 1;
            boolean filled = random.nextBoolean();
            assertStyle(cache.get(random.nextBoolean(), color, width, filled, opacity), color, width, filled, opacity);
        }
        DrawStyle normal = cache.get(false, -1, 1, true, 0.3F);
        DrawStyle targeted = cache.get(true, 0xFFFF3030, 1, true, 0.3F);
        for (int i = 0; i < 10_000; i++) {
            check(cache.get(false, -1, 1, true, 0.3F) == normal, "normal style reuses identity across entities/frames");
            check(cache.get(true, 0xFFFF3030, 1, true, 0.3F) == targeted, "targeted style does not evict normal style");
        }
        DrawStyle outline = cache.get(false, 0x80ABCDEF, 2.5F, false, 0);
        check(cache.get(false, 0x80ABCDEF, 2.5F, false, Float.NaN) == outline,
                "hidden opacity cannot invalidate outline-only styles");
        check(cache.get(false, 0x80ABCDEE, 2.5F, false, 0) != outline, "stroke edits invalidate immediately");
        DrawStyle current = cache.get(false, -1, 1, false, 0);
        check(cache.get(false, -1, 1.5F, false, 0) != current, "width edits invalidate immediately");
        current = cache.get(false, -1, 1.5F, false, 0);
        check(cache.get(false, -1, 1.5F, true, 0) != current, "fill toggles invalidate immediately");
        current = cache.get(false, -1, 1.5F, true, 0);
        check(cache.get(false, -1, 1.5F, true, 1) != current, "opacity edits invalidate immediately");
    }

    private static void assertStyle(DrawStyle actual, int stroke, float width, boolean filled, float opacity) {
        int alpha = Math.round(Math.max(0.0F, Math.min(1.0F, opacity)) * 255.0F);
        int fill = filled ? (alpha << 24) | (stroke & 0x00FFFFFF) : 0;
        check(actual.stroke() == stroke && actual.fill() == fill
                        && Float.floatToRawIntBits(actual.strokeWidth()) == Float.floatToRawIntBits(width),
                "cached style preserves exact stroke, fill, clamp/round and width bits");
    }

    private static void retainedStyles() {
        HitboxStyleCache cache = new HitboxStyleCache();
        List<BoxGizmo> submitted = new ArrayList<>();
        GizmoCollector collector = gizmo -> {
            submitted.add((BoxGizmo) gizmo);
            return GizmoCollector.NOOP_CONFIGURABLE;
        };
        Box box = new Box(-0.3, 64, -8.3, 0.3, 65.8, -7.7).offset(0.125, 0.25, -0.5);
        try (var scope = GizmoDrawing.using(collector)) {
            GizmoDrawing.box(box, cache.get(false, 0x80ABCDEF, 1.5F, true, 0.3F));
            GizmoDrawing.box(box, cache.get(true, 0xFFFF3030, 6, false, 1));
            GizmoDrawing.box(box, cache.get(false, 0xFF000000, 2, true, 1));
        }
        check(submitted.size() == 3, "style caching never coalesces or skips box submissions");
        for (BoxGizmo gizmo : submitted) {
            check(gizmo.aabb() == box && !gizmo.coloredCornerStroke(), "native gizmo retains unmodified box and corner mode");
        }
        assertStyle(submitted.get(0).style(), 0x80ABCDEF, 1.5F, true, 0.3F);
        assertStyle(submitted.get(1).style(), 0xFFFF3030, 6, false, 1);
        assertStyle(submitted.get(2).style(), 0xFF000000, 2, true, 1);
    }

    private static void submissionProof() {
        HitboxRenderStats.setEnabled(false);
        HitboxRenderStats.recordCustomStyle();
        HitboxRenderStats.recordMainBox(42, false);
        check(HitboxRenderStats.snapshot().mainBoxes() == 0, "proof is disabled by default/off switch");
        HitboxRenderStats.setEnabled(true);
        for (int count : new int[]{1, 10, 50, 130}) {
            HitboxRenderStats.reset();
            int[] expected = new int[count];
            for (int i = 0; i < count; i++) {
                expected[i] = 100 + i;
                HitboxRenderStats.recordCustomStyle();
                HitboxRenderStats.recordMainBox(expected[i], false);
            }
            var proof = HitboxRenderStats.snapshot();
            check(proof.mainBoxes() == count && proof.customStyles() == count && proof.highlightedBoxes() == 0,
                    "1/10/50 box proof counts every main submission, including array growth");
            check(Arrays.equals(proof.entityIds(), expected), "proof exposes all actual entity IDs");
            proof.entityIds()[0] = -1;
            check(HitboxRenderStats.snapshot().entityIds()[0] == expected[0], "snapshots cannot mutate recorded IDs");
        }
        HitboxRenderStats.reset();
        HitboxRenderStats.recordMainBox(5, false);
        HitboxRenderStats.recordMainBox(5, true);
        check(HitboxRenderStats.snapshot().mainBoxes() == 2 && HitboxRenderStats.snapshot().highlightedBoxes() == 1,
                "local-server highlighted duplicates are visible in the proof");
        HitboxRenderStats.reset();
        check(HitboxRenderStats.snapshot().mainBoxes() == 0 && HitboxRenderStats.snapshot().customStyles() == 0,
                "each proof frame starts empty");
        HitboxRenderStats.setEnabled(false);
    }

    private static void nativeGeometry() {
        HitboxStyleCache cache = new HitboxStyleCache();
        for (int count : new int[]{1, 10, 50}) for (boolean filled : new boolean[]{false, true}) {
            RecordingDrawer expected = new RecordingDrawer(), actual = new RecordingDrawer();
            for (int i = 0; i < count; i++) {
                Box box = new Box(i - 0.3, 64, -12.3, i + 0.3, 65.8, -11.7).offset(0.125, 0.25, -0.5);
                int stroke = i == 0 ? 0x80FF3030 : 0xFFFFFFFF;
                float width = i == 0 ? 6 : 1.5F;
                int fill = filled ? (Math.round(0.3F * 255) << 24) | (stroke & 0x00FFFFFF) : 0;
                new BoxGizmo(box, new DrawStyle(stroke, width, fill), false).draw(expected, 0.75F);
                new BoxGizmo(box, cache.get(i == 0, stroke, width, filled, 0.3F), false).draw(actual, 0.75F);
            }
            check(expected.events.equals(actual.events), "1/10/50 native boxes preserve exact vertices, edge/face order, widths and colors");
            check(actual.lines == count * 12, "every native hitbox retains all twelve outline edges");
            check(actual.quads == (filled ? count * 6 : 0), "filled native boxes retain all six faces");
        }
    }

    private static final class RecordingDrawer implements GizmoDrawer {
        private final List<Object> events = new ArrayList<>();
        private int lines, quads;

        @Override public void addPoint(Vec3d position, int color, float size) {
            events.add(List.of("point", position, color, size));
        }
        @Override public void addLine(Vec3d from, Vec3d to, int color, float width) {
            lines++;
            events.add(List.of("line", from, to, color, width));
        }
        @Override public void addQuad(Vec3d a, Vec3d b, Vec3d c, Vec3d d, int color) {
            quads++;
            events.add(List.of("quad", a, b, c, d, color));
        }
        @Override public void addPolygon(Vec3d[] vertices, int color) {
            events.add(List.of("polygon", List.copyOf(Arrays.asList(vertices)), color));
        }
        @Override public void addText(Vec3d position, String text, TextGizmo.Style style) {
            events.add(List.of("text", position, text, style));
        }
    }

    private static void injectionContract() throws Exception {
        ClassNode mixin = readClass("vorga/phazeclient/mixins/EntityHitboxDebugRendererMixin");
        ClassNode vanilla = readClass("net/minecraft/client/render/debug/EntityHitboxDebugRenderer");
        MethodNode draw = method(vanilla, "drawHitbox");
        MethodNode style = method(mixin, "phaze$styleHitbox");
        AnnotationNode redirect = annotation(style, "Redirect");
        AnnotationNode site = site(redirect);
        check(value(site, "target").equals("Lnet/minecraft/client/render/DrawStyle;stroked(I)Lnet/minecraft/client/render/DrawStyle;")
                        && value(site, "ordinal").equals(0), "redirect replaces only the primary vanilla style factory");
        String expectedDescriptor = "(I" + draw.desc.substring(1, draw.desc.indexOf(')')) + ")Lnet/minecraft/client/render/DrawStyle;";
        check(style.desc.equals(expectedDescriptor), "redirect captures enclosing entity/tickDelta/highlighted with valid descriptor");
        check(calls(draw, "net/minecraft/client/render/DrawStyle", "stroked") == 4,
                "mapped vanilla primary/mount/eye/dragon style call sites are present");
        check(calls(draw, "net/minecraft/world/debug/gizmo/GizmoDrawing", "box") == 4,
                "mapped vanilla primary/mount/eye/dragon box call sites are present");
        check(calls(style, "vorga/phazeclient/util/HitboxStyleCache", "get") == 1,
                "actual primary hook uses the tested style cache");
        check(calls(style, "net/minecraft/client/render/DrawStyle", "stroked") == 1,
                "disabled module retains original vanilla style factory");
        check(mixin.fields.stream().noneMatch(field -> field.desc.equals("Lnet/minecraft/entity/Entity;")),
                "no static/current entity reference survives between hitboxes");
        MethodNode proof = method(mixin, "phaze$countSubmittedHitbox");
        AnnotationNode proofSite = site(annotation(proof, "Redirect"));
        check(value(proofSite, "ordinal").equals(0), "proof hook wraps only the main box submission");
        check(value(proofSite, "target").toString().contains("GizmoDrawing;box("), "proof anchors actual box submission");
        check(proof.desc.equals("(Lnet/minecraft/util/math/Box;Lnet/minecraft/client/render/DrawStyle;"
                        + draw.desc.substring(1, draw.desc.indexOf(')'))
                        + ")Lnet/minecraft/world/debug/gizmo/VisibilityConfigurable;"),
                "proof redirect captures original box/style and enclosing entity arguments");
        int submitAt = -1, countAt = -1;
        for (int i = 0; i < proof.instructions.size(); i++) {
            if (proof.instructions.get(i) instanceof MethodInsnNode call) {
                if (call.owner.equals("net/minecraft/world/debug/gizmo/GizmoDrawing") && call.name.equals("box")) submitAt = i;
                if (call.name.equals("recordMainBox")) countAt = i;
            }
        }
        check(submitAt >= 0 && countAt > submitAt, "proof records only after native box submission completes");
        for (MethodNode handler : mixin.methods) {
            for (var instruction : handler.instructions) {
                if (instruction instanceof MethodInsnNode call) {
                    check(!call.name.equals("cancel") && !call.name.equals("ignoreOcclusion")
                                    && !call.owner.endsWith("WorldOverlayRenderer") && !call.owner.endsWith("GpuDraw"),
                            "hooks preserve vanilla flow, depth and renderer ownership");
                }
            }
            check(handler.desc.indexOf("CallbackInfo") < 0, "proof/selection hooks do not allocate per-entity CallbackInfo objects");
        }
        check(Type.getReturnType(draw.desc).equals(Type.VOID_TYPE), "vanilla drawHitbox target returns void");
    }

    private static long calls(MethodNode method, String owner, String name) {
        long count = 0;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) count++;
        }
        return count;
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream input = HitboxRenderingChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class: " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode owner, String name) {
        return owner.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static AnnotationNode annotation(MethodNode method, String simpleName) {
        List<AnnotationNode> annotations = new ArrayList<>();
        if (method.visibleAnnotations != null) annotations.addAll(method.visibleAnnotations);
        if (method.invisibleAnnotations != null) annotations.addAll(method.invisibleAnnotations);
        return annotations.stream().filter(annotation -> annotation.desc.endsWith("/" + simpleName + ";")).findFirst().orElseThrow();
    }

    private static Object value(AnnotationNode annotation, String key) {
        for (int i = 0; i < annotation.values.size(); i += 2) {
            if (annotation.values.get(i).equals(key)) return annotation.values.get(i + 1);
        }
        throw new AssertionError("Missing annotation value: " + key);
    }

    private static AnnotationNode site(AnnotationNode annotation) {
        Object at = value(annotation, "at");
        return (AnnotationNode) (at instanceof List<?> sites ? sites.get(0) : at);
    }

    private static void check(boolean success, String message) {
        checks++;
        if (!success) throw new AssertionError(message);
    }
}
