package vorga.phazeclient.implement.hud;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix3x2f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

public final class PaperDollRenderChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        skipsDiscardedWorldShadows();
        updatesIdleAndMovingStatesWithoutSharing();
        preservesPlayerFeatures();
        preservesFullFrameAndSubmissionOwnership();
        boundsLocalTargetsWithoutMovingThePlayer();
        cameraOrientationUsesItsExistingQuaternion();
        livePathUsesTheOptimizedExtraction();
        System.out.println("PaperDoll render checks passed: " + checks);
    }

    private static void skipsDiscardedWorldShadows() throws Exception {
        CountingRenderer renderer = renderer();
        renderer.getAndUpdateRenderState(null, 0.25F);
        check(renderer.created == 1 && renderer.updated == 1 && renderer.shadows == 1,
                "the vanilla entry point includes a separate world-shadow update");
        renderer.created = renderer.updated = renderer.shadows = 0;
        for (int count : new int[]{1, 2, 8}) {
            for (int i = 0; i < count; i++) {
                EntityRenderState state = PaperDollRenderer.extractRenderState(renderer, null, 0.25F);
                check(state.light == LightmapTextureManager.MAX_LIGHT_COORDINATE && !state.hasOutline(),
                        "standalone, rider and full groups retain full-bright UI lighting and no glow outline");
                check(state.shadowPieces.isEmpty() && state.displayName == null
                                && state.leashDatas == null && state.positionOffset == null,
                        "world-only data from renderer update hooks is still removed");
            }
        }
        check(renderer.created == 11 && renderer.updated == 11 && renderer.shadows == 0,
                "one factory/update per part and zero discarded world-shadow updates");
        check(renderer.delta == 0.25F, "the exact interpolation delta reaches the renderer hook");
    }

    private static void updatesIdleAndMovingStatesWithoutSharing() throws Exception {
        CountingRenderer renderer = renderer();
        List<EntityRenderState> pending = new ArrayList<>();
        for (int frame = 0; frame < 40; frame++) {
            renderer.age = frame + 0.375F;
            EntityRenderState state = PaperDollRenderer.extractRenderState(renderer, null, 0.375F);
            check(state.age == renderer.age, "every submission sees the current idle/moving animation time");
            check(pending.stream().noneMatch(previous -> previous == state),
                    "deferred submissions and group members never share a mutable entity state");
            pending.add(state);
        }
        for (int frame = 0; frame < pending.size(); frame++) {
            check(pending.get(frame).age == frame + 0.375F, "later extractions cannot overwrite pending poses");
        }
        check(renderer.created == 40 && renderer.updated == 40 && renderer.shadows == 0,
                "idle and moving frames use the same bounded extraction budget");
        renderer.failure = new IllegalStateException("fixture extraction failure");
        try {
            PaperDollRenderer.extractRenderState(renderer, null, 1);
            throw new AssertionError("renderer update failure was swallowed");
        } catch (IllegalStateException expected) {
            check(expected == renderer.failure, "renderer failures propagate to the existing pose-restoration finally");
        }
    }

    private static void preservesPlayerFeatures() throws Exception {
        CountingRenderer renderer = renderer();
        renderer.player = true;
        renderer.chest = new ItemStack(Items.DIAMOND_CHESTPLATE);
        TaggedPlayerState state = (TaggedPlayerState) PaperDollRenderer.extractRenderState(renderer, null, 0.5F);
        check(state.cosmeticData == renderer && state.revision == 1,
                "the renderer factory's custom subtype and cosmetic/skin extension payload survive");
        check(state.skinTextures != null && state.hatVisible && state.capeVisible && state.jacketVisible,
                "skin and cosmetic visibility are retained");
        check(state.isGliding && state.hasVehicle && state.isInSneakingPose && state.usingRiptide,
                "flight, riding, sneak and riptide pose flags are retained");
        check(state.leftWingPitch == 0.7F && state.leftWingYaw == 0.4F && state.leftWingRoll == 0.2F,
                "wing pose geometry is unchanged");
        check(state.equippedChestStack == renderer.chest && state.equippedChestStack.isOf(Items.DIAMOND_CHESTPLATE)
                        && state.rightHandItemState != null && state.leftHandItemState != null,
                "native armor stack identity and held-item states remain available");
        check(state.field_53536 == 0 && state.field_53537 == 0 && state.field_53538 == 0
                        && !state.applyFlyingRotation && state.flyingRotation == 0,
                "the same extracted cape/flying fields are normalized without modifying live entities");
    }

    private static void preservesFullFrameAndSubmissionOwnership() {
        List<PaperDollGuiElementState.Part> parts = new ArrayList<>();
        parts.add(new PaperDollGuiElementState.Part(new EntityRenderState(), 0, 0, 0));
        Quaternionf rotation = new Quaternionf().rotationZ((float) Math.PI);
        Quaternionf angle = new Quaternionf().rotationX(0.2F);
        Vector3f translation = new Vector3f(-10, -7, 0);
        Matrix3x2f pose = new Matrix3x2f().translate(13, 9).scale(0.8F);
        ScreenRect clip = new ScreenRect(20, 20, 600, 300);
        PaperDollGuiElementState state = new PaperDollGuiElementState(parts, rotation, angle, translation,
                0, 0, 800, 450, 25, pose, clip);
        check(state.x1() == 0 && state.y1() == 0 && state.x2() == 800 && state.y2() == 450,
                "the full-frame fallback remains independent of panel size and cosmetic width");
        check(state.bounds().equals(clip.intersection(new ScreenRect(0, 0, 800, 450).transform(pose))),
                "native bounds still combine the original GUI transform and parent clip");
        parts.clear(); rotation.identity(); angle.identity(); translation.zero(); pose.identity();
        check(state.parts().size() == 1 && state.translation().equals(new Vector3f(-10, -7, 0)),
                "submitted group and translation own their copies");
        check(!state.rotation().equals(rotation) && !state.cameraAngle().equals(angle) && !state.pose().equals(pose),
                "later GUI transforms cannot mutate a pending native submission");
    }

    private static void boundsLocalTargetsWithoutMovingThePlayer() {
        PlayerEntityRenderState player = new PlayerEntityRenderState();
        player.pose = EntityPose.STANDING;
        player.baseScale = player.ageScale = 1;
        var parts = List.of(new PaperDollGuiElementState.Part(player, 0, 0, 0));
        Matrix3x2f identity = new Matrix3x2f();
        for (float scale : new float[]{.5F, 1, 3, 6}) {
            float size = PaperDoll.BASE_DOLL_SIZE * scale;
            int side = PaperDollRenderer.targetSide(player, size);
            check(side >= 4 * size + 4 && side < 4 * size + 20 && side % 16 == 0,
                    "normal player coverage is bounded and rounded up to a stable texture size");
            float padding = PaperDollRenderer.paddingUnits(side, size) * scale;
            check(2 * padding + PaperDoll.panelWidth(scale) >= side + 3
                            && 2 * padding + PaperDoll.BASE_HEIGHT * scale >= side + 3,
                    "the HUD blit covers both axes of the centered native target plus rounding");
            for (int width : new int[]{321, 1280}) {
                int height = width * 9 / 16;
                for (float x : new float[]{0, width * .5F + .375F, width}) {
                    for (float y : new float[]{0, height * .5F + .125F, height}) {
                        var state = PaperDollGuiElementState.place(parts, .3F, x, y, size, width, height, side, identity, null);
                        check(state.x1() >= 0 && state.x2() <= width && state.y1() >= 0 && state.y2() <= height
                                        && state.x2() - state.x1() == Math.min(width, side)
                                        && state.y2() - state.y1() == Math.min(height, side),
                                "moving across an edge never reallocates or exceeds the viewport");
                        float px = (state.x1() + state.x2()) * .5F + state.translation().x * state.scale();
                        float py = (state.y1() + state.y2()) * .5F + state.translation().y * state.scale();
                        check(Math.abs(px - x) < .0001F && Math.abs(py - y) < .0001F && state.scale() == size,
                                "native projection keeps the original subpixel feet position and pixel density");
                    }
                }
            }
        }
        int empty = PaperDollRenderer.targetSide(player, 25);
        player.pose = EntityPose.CROUCHING;
        check(PaperDollRenderer.targetSide(player, 25) == empty, "sneak keeps the standing texture");
        // The identity item transform offsets its vertices by (-.5, -.5, -.5).
        player.rightHandItemState.newLayer().setVertices(() -> new Vector3f[]{new Vector3f(3.5F, .5F, .5F)});
        check(PaperDollRenderer.targetSide(player, 25) >= 250, "outlying held-item vertices enlarge the target");
        player.rightHandItemState.clear();
        player.isGliding = true;
        check(PaperDollRenderer.targetSide(player, 25) == PaperDollRenderer.FULL_FRAME, "flight uses full coverage");
        player.isGliding = false;
        player.hasVehicle = true;
        check(PaperDollRenderer.targetSide(player, 25) == PaperDollRenderer.FULL_FRAME, "riders use full coverage");
        check(PaperDollRenderer.targetSide(new TaggedPlayerState(), 25) == PaperDollRenderer.FULL_FRAME
                        && PaperDollRenderer.targetSide(new EntityRenderState(), 25) == PaperDollRenderer.FULL_FRAME
                        && Float.isInfinite(PaperDollRenderer.paddingUnits(PaperDollRenderer.FULL_FRAME, 25)),
                "unknown renderers keep unrestricted HUD coverage");
        var clip = new ScreenRect(0, 0, 10, 10);
        var clipped = PaperDollGuiElementState.place(parts, 0, 400, 300, 25, 800, 600, empty, identity, clip);
        check(clipped.bounds() == null, "fully clipped submissions can skip native rendering");
        var full = PaperDollGuiElementState.place(parts, 0, 400, 300, 25, 800, 600,
                PaperDollRenderer.FULL_FRAME, identity, clip);
        check(full.bounds().equals(clip) && full.x1() == 0 && full.x2() == 800 && full.y1() == 0 && full.y2() == 600,
                "unbounded submissions use the original viewport and parent scissor");
    }

    private static void cameraOrientationUsesItsExistingQuaternion() {
        for (float tilt : new float[]{-2, -0.5F, 0, 0.5F, 2}) {
            Quaternionf angle = new Quaternionf().rotationX(tilt);
            Quaternionf original = new Quaternionf(angle);
            Quaternionf expected = angle.conjugate(new Quaternionf()).rotateY((float) Math.PI);
            CameraRenderState camera = new CameraRenderState();
            Quaternionf owned = camera.orientation;
            angle.conjugate(camera.orientation).rotateY((float) Math.PI);
            check(camera.orientation == owned && camera.orientation.equals(expected, 0.000001F),
                    "camera conjugation has identical output without a replacement quaternion");
            check(angle.equals(original), "camera setup never changes the submitted viewing angle");
        }
    }

    private static void livePathUsesTheOptimizedExtraction() throws Exception {
        ClassNode renderer = read(PaperDollRenderer.class);
        MethodNode draw = method(renderer, "draw");
        check(calls(draw, "extractRenderState") == 1 && calls(draw, "getAndUpdateRenderState") == 0,
                "the actual part loop uses extraction without world shadows");
        MethodNode extract = method(renderer, "extractRenderState");
        check(calls(extract, "createRenderState") == 1 && calls(extract, "updateRenderState") == 1
                        && calls(extract, "updateShadow") == 0 && calls(extract, "getAndUpdateRenderState") == 0,
                "production extraction keeps native factory/update hooks and excludes shadow scanning");
        check(calls(draw, "restore") == 2, "normal and exceptional paths retain entity restoration");
        check(calls(draw, "createNewRootLayer") == 1 && calls(draw, "addSpecialElement") == 1,
                "the native top-layer compositor is retained");
        check(calls(draw, "getScaledWidth") == 1 && calls(draw, "getScaledHeight") == 1,
                "the scaled window still caps capture dimensions");
        check(calls(draw, "targetSide") == 1 && calls(draw, "place") == 1,
                "production submissions use the bounded target and its local origin");
        check(calls(draw, "flush") == 1, "no additional per-frame GUI flush was introduced");
        ClassNode gui = read(PaperDollGuiElementRenderer.class);
        MethodNode render = gui.methods.stream().filter(value -> value.name.equals("render")
                && value.desc.contains("MatrixStack;")).findFirst().orElseThrow();
        check(calls(render, "conjugate") == 1 && calls(render, "rotateY") == 1,
                "the native renderer uses the verified camera transform");
        check(calls(render, "getQueue") == 1 && calls(render, "iterator") == 0,
                "native group rendering shares one queue and allocates no per-group iterator");
        check(java.util.Arrays.stream(render.instructions.toArray()).noneMatch(instruction ->
                        instruction instanceof MethodInsnNode call && call.name.equals("<init>")
                                && call.owner.equals("org/joml/Quaternionf")),
                "camera setup allocates no redundant quaternion");
    }

    private static CountingRenderer renderer() throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field field = unsafeType.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (CountingRenderer) unsafeType.getMethod("allocateInstance", Class.class)
                .invoke(field.get(null), CountingRenderer.class);
    }

    private static final class TaggedPlayerState extends PlayerEntityRenderState {
        private Object cosmeticData;
        private int revision;
    }

    private static final class CountingRenderer extends EntityRenderer<Entity, EntityRenderState> {
        private int created, updated, shadows;
        private float age, delta;
        private boolean player;
        private ItemStack chest;
        private IllegalStateException failure;

        private CountingRenderer() { super(null); }

        @Override public EntityRenderState createRenderState() {
            created++;
            return player ? new TaggedPlayerState() : new EntityRenderState();
        }

        @Override public void updateRenderState(Entity entity, EntityRenderState state, float tickDelta) {
            updated++;
            delta = tickDelta;
            if (failure != null) throw failure;
            state.age = age;
            state.light = 0;
            state.outlineColor = 0xFFFFFF;
            state.displayName = Text.literal("world label");
            state.leashDatas = new ArrayList<>();
            state.positionOffset = new Vec3d(1, 2, 3);
            state.shadowPieces.add(null);
            if (state instanceof TaggedPlayerState tagged) {
                tagged.cosmeticData = this;
                tagged.revision = updated;
                tagged.equippedChestStack = chest;
                tagged.isGliding = tagged.hasVehicle = tagged.isInSneakingPose = tagged.usingRiptide = true;
                tagged.leftWingPitch = 0.7F; tagged.leftWingYaw = 0.4F; tagged.leftWingRoll = 0.2F;
                tagged.field_53536 = 1; tagged.field_53537 = 2; tagged.field_53538 = 3;
                tagged.applyFlyingRotation = true; tagged.flyingRotation = 0.8F;
            }
        }

        @Override protected void updateShadow(Entity entity, EntityRenderState state) { shadows++; }
    }

    private static ClassNode read(Class<?> type) throws Exception {
        ClassNode node = new ClassNode();
        try (InputStream input = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            if (input == null) throw new AssertionError("Missing bytecode: " + type.getName());
            new ClassReader(input).accept(node, 0);
        }
        return node;
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(value -> value.name.equals(name)).findFirst().orElseThrow();
    }

    private static int calls(MethodNode method, String name) {
        int count = 0;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.name.equals(name)) count++;
        }
        return count;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
