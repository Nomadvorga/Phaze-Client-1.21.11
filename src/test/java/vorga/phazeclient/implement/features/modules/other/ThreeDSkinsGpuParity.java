package vorga.phazeclient.implement.features.modules.other;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.render.fog.FogRenderer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerSkinType;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.util.AssetInfo;
import net.minecraft.util.Identifier;
import org.joml.Quaternionf;
import vorga.phazeclient.api.system.hud.HudPassState;
import vorga.phazeclient.api.system.render.QueuedVertexConsumers;
import vorga.phazeclient.testsupport.ClientGpu;

import java.util.LinkedHashMap;
import java.util.Map;

/** Separate GPU readback verification; never used by a performance sample. */
final class ThreeDSkinsGpuParity {
    private static final Identifier SKIN = Identifier.of("phaze", "tests/skins-gpu-parity");
    private static final int BACKGROUND = 0xFF193146;

    static void run() {
        MinecraftClient client = MinecraftClient.getInstance();
        ThreeDSkins module = ThreeDSkins.getInstance();
        boolean enabled = module.isState(), others = module.showOthers.isValue();
        boolean hat = module.hat3D.isValue(), jacket = module.jacket3D.isValue();
        boolean sleeves = module.sleeves3D.isValue(), pants = module.pants3D.isValue();
        SimpleFramebuffer target = ClientGpu.framebuffer("3D skins parity", 384, 384, true);
        long channels = 0;
        int scenarios = 0, maximumDifference = 0;
        try (FogRenderer fog = new FogRenderer(); HudPassState ignored = HudPassState.capture()) {
            module.setStateSilent(true);
            module.showOthers.setValue(true);
            module.hat3D.setValue(true);
            module.jacket3D.setValue(true);
            module.sleeves3D.setValue(true);
            module.pants3D.setValue(true);
            RenderSystem.disableScissorForRenderTypeDraws();
            RenderSystem.getModelViewStack().identity();
            client.gameRenderer.getDiffuseLighting().setShaderLights(DiffuseLighting.Type.ENTITY_IN_UI);
            RenderSystem.setShaderFog(fog.getFogBuffer(FogRenderer.FogType.NONE));
            ClientGpu.useOrtho(ClientGpu.orthoYDown(384, 384), true);
            RenderSystem.outputColorTextureOverride = target.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = target.getDepthAttachmentView();
            for (int pattern = 1; pattern <= 3; pattern++) {
                NativeImage image = new NativeImage(64, 64, true);
                for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
                    int alpha = ThreeDSkinsGeometryChecks.occupied(pattern, x, y) ? ((x + y) % 3 == 0 ? 127 : 255) : 0;
                    image.setColorArgb(x, y, alpha << 24 | ((x * 31 + y * 7) & 255) << 16
                            | ((y * 29 + 73) & 255) << 8 | ((x * 19 + 37) & 255));
                }
                ThreeDSkinsVoxelizer.capture(SKIN, image);
                client.getTextureManager().registerTexture(SKIN,
                        new NativeImageBackedTexture(() -> "3D Skins GPU fixture", image));
                for (boolean slim : new boolean[]{false, true}) {
                    PlayerEntityModel model = new PlayerEntityModel(TexturedModelData.of(
                            PlayerEntityModel.getTexturedModelData(Dilation.NONE, slim), 64, 64).createModel(), slim);
                    for (int pose = 0; pose < 4; pose++) for (int mode = 0; mode < 3; mode++) {
                        byte[] before = render(target, model, slim, pose, mode, false);
                        byte[] after = render(target, model, slim, pose, mode, true);
                        int painted = 0;
                        for (int pixel = 0; pixel < before.length; pixel += 4) {
                            if ((before[pixel] & 255) != 0x19 || (before[pixel + 1] & 255) != 0x31
                                    || (before[pixel + 2] & 255) != 0x46) painted++;
                        }
                        require(painted > 100, "GPU positive control missing: " + pattern + "/" + slim + "/" + pose + "/" + mode);
                        for (int i = 0; i < before.length; i++) {
                            int difference = Math.abs((before[i] & 255) - (after[i] & 255));
                            maximumDifference = Math.max(maximumDifference, difference);
                            require(difference <= 1, "3D skins GPU pixel mismatch at channel " + i);
                        }
                        channels += before.length;
                        scenarios++;
                    }
                }
            }
        } finally {
            client.getTextureManager().destroyTexture(SKIN);
            target.delete();
            module.hat3D.setValue(hat);
            module.jacket3D.setValue(jacket);
            module.sleeves3D.setValue(sleeves);
            module.pants3D.setValue(pants);
            module.showOthers.setValue(others);
            module.setStateSilent(enabled);
        }
        System.out.println("3D Skins GPU parity passed: " + scenarios + " scenarios; " + channels
                + " channels; max channel difference " + maximumDifference + "; every image has a positive control");
    }

    private static byte[] render(SimpleFramebuffer target, PlayerEntityModel model, boolean slim,
                                 int pose, int mode, boolean optimized) {
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                target.getColorAttachment(), BACKGROUND, target.getDepthAttachment(), 1);
        PlayerEntityRenderState state = state(slim, pose, mode);
        MatrixStack matrices = new MatrixStack();
        matrices.translate(192, 126, 0);
        matrices.scale(105, 105, 105);
        matrices.multiply(new Quaternionf().rotationXYZ(.18f, .55f + pose * .6f, -.07f));
        ThreeDSkinsReference.Queue queue = new ThreeDSkinsReference.Queue();
        ThreeDSkinsHelper.preRender(state);
        model.setAngles(state);
        if (optimized) {
            ThreeDSkinsHelper.submit(model, state, matrices, queue.api, 15728880, OverlayTexture.DEFAULT_UV);
        } else {
            QueuedVertexConsumers old = QueuedVertexConsumers.borrow();
            RenderLayer layer = mode == 1 ? RenderLayers.itemEntityTranslucentCull(SKIN)
                    : mode == 2 ? RenderLayers.outlineNoCull(SKIN) : RenderLayers.entityTranslucent(SKIN);
            int color = mode == 1 ? 0x26FFFFFF : mode == 2 ? 0xFF26A3E8 : 0xFFFFFFFF;
            VertexConsumer consumer = old.getBuffer(layer);
            var baked = ThreeDSkinsVoxelizer.get(SKIN);
            part(matrices, model.head, baked.hat, consumer, color, SkinLayerPose.HEAD, slim);
            part(matrices, model.body, baked.jacket, consumer, color, SkinLayerPose.BODY, slim);
            part(matrices, model.rightArm, slim ? baked.rightSleeveSlim : baked.rightSleeveWide, consumer, color, SkinLayerPose.ARM_RIGHT, slim);
            part(matrices, model.leftArm, slim ? baked.leftSleeveSlim : baked.leftSleeveWide, consumer, color, SkinLayerPose.ARM_LEFT, slim);
            part(matrices, model.rightLeg, baked.rightPants, consumer, color, SkinLayerPose.LEG, slim);
            part(matrices, model.leftLeg, baked.leftPants, consumer, color, SkinLayerPose.LEG, slim);
            old.flush(queue.api);
        }
        try (Buffers buffers = new Buffers()) {
            queue.replay(buffers);
            buffers.draw();
        }
        return ClientGpu.readRgba(target);
    }

    private static void part(MatrixStack matrices, ModelPart part, ThreeDSkinsMesh mesh, VertexConsumer consumer, int color, int kind, boolean slim) {
        if (!part.visible) return;
        matrices.push();
        part.applyTransform(matrices);
        SkinLayerPose.apply(matrices, kind, slim, false);
        ThreeDSkinsReference.render(mesh, matrices.peek(), consumer, 15728880, OverlayTexture.DEFAULT_UV, color);
        matrices.pop();
    }

    private static PlayerEntityRenderState state(boolean slim, int pose, int mode) {
        PlayerEntityRenderState state = new PlayerEntityRenderState();
        AssetInfo.TextureAsset asset = new AssetInfo.TextureAsset() {
            @Override public Identifier id() { return SKIN; }
            @Override public Identifier texturePath() { return SKIN; }
        };
        state.skinTextures = new SkinTextures(asset, null, null, slim ? PlayerSkinType.SLIM : PlayerSkinType.WIDE, false);
        state.pose = pose == 1 ? EntityPose.CROUCHING : pose == 2 ? EntityPose.SWIMMING : EntityPose.STANDING;
        state.baseScale = state.ageScale = 1;
        state.isInSneakingPose = pose == 1;
        state.isSwimming = pose == 2;
        state.isGliding = pose == 3;
        state.leaningPitch = pose == 2 ? 1 : 0;
        state.invisible = mode != 0;
        state.invisibleToPlayer = mode == 2;
        state.outlineColor = mode == 2 ? 0xFF26A3E8 : 0;
        state.hatVisible = state.jacketVisible = state.leftSleeveVisible = state.rightSleeveVisible = true;
        state.leftPantsLegVisible = state.rightPantsLegVisible = true;
        return state;
    }

    private static final class Buffers implements VertexConsumerProvider, AutoCloseable {
        private final Map<RenderLayer, BufferBuilder> builders = new LinkedHashMap<>();
        private final Map<RenderLayer, BufferAllocator> allocators = new LinkedHashMap<>();
        @Override public VertexConsumer getBuffer(RenderLayer layer) {
            return builders.computeIfAbsent(layer, key -> {
                BufferAllocator allocator = new BufferAllocator(1048576);
                allocators.put(key, allocator);
                return new BufferBuilder(allocator, key.getDrawMode(), key.getVertexFormat());
            });
        }
        void draw() {
            builders.forEach((layer, builder) -> {
                var built = builder.endNullable();
                if (built != null) layer.draw(built);
            });
        }
        @Override public void close() { allocators.values().forEach(BufferAllocator::close); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
