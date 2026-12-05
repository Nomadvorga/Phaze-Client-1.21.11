package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.entity.player.PlayerSkinType;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.client.model.ModelPart;

/**
 * 3D Skins renderer that operates in pure additive/subtractive mode:
 * 1. preRender: Hides the vanilla 2D second layers on the model so vanilla does not draw them.
 * 2. postRender: Renders clean extruded 3D voxels attached directly to the model's limb transforms.
 *
 * ModelPart.cuboids and the native entity pipelines remain under renderer ownership.
 */
public final class ThreeDSkinsHelper {

    private static boolean activeForCurrentEntity = false;
    private static ThreeDSkinsVoxelizer.BakedSkinLayers currentBaked = null;
    private static PlayerEntityRenderState currentState;
    private static boolean currentIsSlim = false;
    private static boolean drawHat, drawJacket, drawLeftSleeve, drawRightSleeve, drawLeftPants, drawRightPants;
    private static final MatrixStack IDENTITY = new MatrixStack();
    private static boolean headRenderActive;

    private ThreeDSkinsHelper() {}

    public static boolean setHeadRenderActive(boolean active) {
        boolean previous = headRenderActive;
        headRenderActive = active;
        return previous;
    }

    public static ThreeDSkinsMesh headMesh(RenderLayer layer) {
        ThreeDSkins module = ThreeDSkins.getInstance();
        if (!headRenderActive || !module.isEnabled() || !module.hat3D.isValue()) return null;
        var setup = ((vorga.phazeclient.mixins.RenderLayerSetupAccessor) layer).phaze$getRenderSetup();
        Object spec = ((vorga.phazeclient.mixins.RenderSetupTexturesAccessor)(Object)setup).phaze$getTextures().get("Sampler0");
        if (!(spec instanceof vorga.phazeclient.mixins.RenderTextureSpecAccessor texture)) return null;
        var baked = ThreeDSkinsVoxelizer.get(texture.phaze$getLocation());
        return baked == null || !baked.hasAny() ? null : baked.hat;
    }

    public static void submitHead(MatrixStack matrices, OrderedRenderCommandQueue queue, RenderLayer layer,
                                  int light, int overlay, int outlineColor, float yaw, ThreeDSkinsMesh mesh) {
        matrices.push();
        MatrixStack.Entry entry;
        try {
            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
            SkinLayerPose.apply(matrices, SkinLayerPose.SKULL, false, false);
            entry = matrices.peek().copy();
        } finally { matrices.pop(); }
        queue.submitCustom(IDENTITY, layer, (ignored, consumer) -> mesh.render(entry, consumer, light, overlay, -1));
        if (outlineColor != 0) {
            RenderLayer outline = layer.isOutline() ? layer : layer.getAffectedOutline().orElse(null);
            if (outline != null) queue.submitCustom(IDENTITY, outline,
                    (ignored, consumer) -> mesh.render(entry, consumer, light, overlay, outlineColor));
        }
    }

    public static ThreeDSkinsMesh firstPersonMesh(Identifier skin, PlayerEntityModel model, ModelPart arm) {
        ThreeDSkins module = ThreeDSkins.getInstance();
        if (!module.isEnabled() || !module.sleeves3D.isValue()) return null;
        var baked = ThreeDSkinsVoxelizer.get(skin);
        if (baked == null || !baked.hasAny()) return null;
        boolean slim = ((vorga.phazeclient.mixins.PlayerEntityModelArmsAccessor) model).phaze$hasThinArms();
        return arm == model.rightArm ? (slim ? baked.rightSleeveSlim : baked.rightSleeveWide)
                : (slim ? baked.leftSleeveSlim : baked.leftSleeveWide);
    }

    public static void submitFirstPerson(MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                         Identifier skin, PlayerEntityModel model, ModelPart arm, ThreeDSkinsMesh mesh) {
        boolean slim = ((vorga.phazeclient.mixins.PlayerEntityModelArmsAccessor) model).phaze$hasThinArms();
        matrices.push();
        MatrixStack.Entry entry;
        try {
            arm.applyTransform(matrices);
            SkinLayerPose.apply(matrices, arm == model.rightArm ? SkinLayerPose.ARM_RIGHT : SkinLayerPose.ARM_LEFT, slim, true);
            entry = matrices.peek().copy();
        } finally { matrices.pop(); }
        queue.submitCustom(IDENTITY, RenderLayers.entityTranslucent(skin), (ignored, consumer) ->
                mesh.render(entry, consumer, light, net.minecraft.client.render.OverlayTexture.DEFAULT_UV, -1));
    }

    /**
     * Must run before the model is submitted: the queued model draw calls setAngles(state) later,
     * and that copies the layer visibility from the render state onto the model parts.
     */
    public static void preRender(PlayerEntityRenderState state) {
        activeForCurrentEntity = false;
        currentBaked = null;
        currentState = null;

        if (state == null || state.invisible && state.invisibleToPlayer && !state.hasOutline()) return;

        ThreeDSkins module = ThreeDSkins.getInstance();
        if (module == null || !module.isEnabled()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        boolean isLocal = player != null && state.id == player.getId();
        if (!isLocal && !module.showOthers.isValue()) return;

        double maxDist = module.maxDistance.getValue();
        if (state.squaredDistanceToCamera > maxDist * maxDist) return;

        Identifier skinId = state.skinTextures != null ? state.skinTextures.body().texturePath() : null;
        if (skinId == null) return;

        ThreeDSkinsVoxelizer.BakedSkinLayers baked = ThreeDSkinsVoxelizer.get(skinId);
        if (baked == null || !baked.hasAny()) return;

        currentBaked = baked;
        currentIsSlim = state.skinTextures != null && state.skinTextures.model() == PlayerSkinType.SLIM;

        // Replace vanilla flat 2D layers with 3D voxels, keeping the player's skin-part choices.
        ThreeDSkinsMesh leftSleeve = currentIsSlim ? baked.leftSleeveSlim : baked.leftSleeveWide;
        ThreeDSkinsMesh rightSleeve = currentIsSlim ? baked.rightSleeveSlim : baked.rightSleeveWide;
        drawHat = state.hatVisible && module.hat3D.isValue() && !baked.hat.isEmpty();
        // Vanilla spectators have a head only, regardless of their body skin toggles.
        drawJacket = !state.spectator && state.jacketVisible && module.jacket3D.isValue() && !baked.jacket.isEmpty();
        drawLeftSleeve = !state.spectator && state.leftSleeveVisible && module.sleeves3D.isValue() && leftSleeve != null && !leftSleeve.isEmpty();
        drawRightSleeve = !state.spectator && state.rightSleeveVisible && module.sleeves3D.isValue() && rightSleeve != null && !rightSleeve.isEmpty();
        drawLeftPants = !state.spectator && state.leftPantsLegVisible && module.pants3D.isValue() && !baked.leftPants.isEmpty();
        drawRightPants = !state.spectator && state.rightPantsLegVisible && module.pants3D.isValue() && !baked.rightPants.isEmpty();
        if (drawHat) state.hatVisible = false;
        if (drawJacket) state.jacketVisible = false;
        if (drawLeftSleeve) state.leftSleeveVisible = false;
        if (drawRightSleeve) state.rightSleeveVisible = false;
        if (drawLeftPants) state.leftPantsLegVisible = false;
        if (drawRightPants) state.rightPantsLegVisible = false;
        activeForCurrentEntity = drawHat || drawJacket || drawLeftSleeve || drawRightSleeve || drawLeftPants || drawRightPants;
        currentState = state;
    }

    /** Production deferred path: capture six small poses, never an entity-sized vertex array. */
    public static void submit(PlayerEntityModel model, PlayerEntityRenderState state, MatrixStack matrices,
                              OrderedRenderCommandQueue queue, int light, int overlay) {
        postRender(model, state, matrices, null, queue, light, overlay);
    }

    public static void postRender(
            PlayerEntityModel model,
            PlayerEntityRenderState state,
            MatrixStack matrices,
            VertexConsumerProvider vertexConsumers,
            int light,
            int overlay
    ) {
        postRender(model, state, matrices, vertexConsumers, null, light, overlay);
    }

    private static void postRender(PlayerEntityModel model, PlayerEntityRenderState state, MatrixStack matrices,
                                   VertexConsumerProvider vertexConsumers, OrderedRenderCommandQueue queue,
                                   int light, int overlay) {
        if (!activeForCurrentEntity || currentBaked == null || currentState != state || model == null || state == null) {
            activeForCurrentEntity = false;
            currentBaked = null;
            currentState = null;
            return;
        }

        Identifier skinId = state.skinTextures != null ? state.skinTextures.body().texturePath() : null;
        if (skinId == null) {
            activeForCurrentEntity = false;
            currentBaked = null;
            currentState = null;
            return;
        }

        try {
            // Features only pose the shared model when the entity has features to draw.
            model.setAngles(state);

            boolean translucent = state.invisible && !state.invisibleToPlayer;
            RenderLayer layer = translucent ? RenderLayers.itemEntityTranslucentCull(skinId)
                    : state.invisible ? (state.hasOutline() ? RenderLayers.outlineNoCull(skinId) : null)
                    : RenderLayers.entityTranslucent(skinId);
            if (layer == null) return;
            int color = translucent ? 0x26FFFFFF : 0xFFFFFFFF;
            SkinPose pose = capturePose(model, matrices);
            if (pose.count == 0) return;
            draw(pose, layer, vertexConsumers, queue, light, overlay, color);

            // submitCustom does not use vanilla's OutlineVertexConsumerProvider.
            // Submit the extra outline explicitly for visible/ghost glowing players.
            if (state.hasOutline()) {
                RenderLayer outline = layer.isOutline() ? layer : layer.getAffectedOutline().orElse(null);
                if (outline != null) draw(pose, outline, vertexConsumers, queue,
                         light, overlay, 0xFF000000 | state.outlineColor);
            }
        } finally {
            activeForCurrentEntity = false;
            currentBaked = null;
            currentState = null;
        }
    }

    private static void draw(SkinPose pose, RenderLayer layer, VertexConsumerProvider consumers,
                             OrderedRenderCommandQueue queue, int light, int overlay, int color) {
        if (queue != null) {
            queue.submitCustom(IDENTITY, layer, (ignored, consumer) -> pose.render(consumer, light, overlay, color));
        } else {
            pose.render(consumers.getBuffer(layer), light, overlay, color);
        }
    }

    private static SkinPose capturePose(PlayerEntityModel model, MatrixStack matrices) {
        SkinPose pose = new SkinPose();
        if (drawHat) pose.add(matrices, model.head, currentBaked.hat, SkinLayerPose.HEAD);
        if (drawJacket) pose.add(matrices, model.body, currentBaked.jacket, SkinLayerPose.BODY);
        if (drawRightSleeve) pose.add(matrices, model.rightArm,
                currentIsSlim ? currentBaked.rightSleeveSlim : currentBaked.rightSleeveWide, SkinLayerPose.ARM_RIGHT);
        if (drawLeftSleeve) pose.add(matrices, model.leftArm,
                currentIsSlim ? currentBaked.leftSleeveSlim : currentBaked.leftSleeveWide, SkinLayerPose.ARM_LEFT);
        if (drawRightPants) pose.add(matrices, model.rightLeg, currentBaked.rightPants, SkinLayerPose.LEG);
        if (drawLeftPants) pose.add(matrices, model.leftLeg, currentBaked.leftPants, SkinLayerPose.LEG);
        return pose;
    }

    /** Owned by the queue; no mutable model/state/cache entries are read during replay. */
    private static final class SkinPose {
        private final ThreeDSkinsMesh[] meshes = new ThreeDSkinsMesh[6];
        private final MatrixStack.Entry[] entries = new MatrixStack.Entry[6];
        private int count;

        private void add(MatrixStack matrices, ModelPart part, ThreeDSkinsMesh mesh, int kind) {
            if (!part.visible) return;
            matrices.push();
            try {
                part.applyTransform(matrices);
                SkinLayerPose.apply(matrices, kind, currentIsSlim, false);
                meshes[count] = mesh;
                entries[count++] = matrices.peek().copy();
            } finally {
                matrices.pop();
            }
        }

        private void render(VertexConsumer consumer, int light, int overlay, int color) {
            for (int i = 0; i < count; i++) meshes[i].render(entries[i], consumer, light, overlay, color);
        }
    }
}
