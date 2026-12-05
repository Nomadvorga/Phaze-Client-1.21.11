package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.model.Model;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.command.BatchingRenderCommandQueue;
import net.minecraft.client.render.command.ModelCommandRenderer;
import net.minecraft.client.render.command.OrderedRenderCommandQueueImpl;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.util.math.MatrixStack;

import java.util.ArrayList;
import java.util.List;

/** Replays public vanilla submission operations; never inspects reference implementation classes. */
final class SkinLayersRuntimeCapture extends OrderedRenderCommandQueueImpl {
    record Draw(String pipeline, List<float[]> vertices) {}
    final List<Draw> draws = new ArrayList<>();

    private List<Draw> finish() {
        try (var allocator = new net.minecraft.client.util.BufferAllocator(1024)) {
            var buffers = new net.minecraft.client.render.VertexConsumerProvider.Immediate(allocator, new java.util.LinkedHashMap<>()) {
                @Override public VertexConsumer getBuffer(RenderLayer layer) { return recorder(layer); }
            };
            var outlines = new net.minecraft.client.render.OutlineVertexConsumerProvider() {
                private int color;
                @Override public void setColor(int value) { color = value; }
                @Override public VertexConsumer getBuffer(RenderLayer layer) {
                    Recorder output = recorder(layer.isOutline() ? layer : layer.getAffectedOutline().orElseThrow());
                    output.fixedColor = color;
                    return output;
                }
            };
            for (var batch : getBatchingQueues().values()) {
                new net.minecraft.client.render.command.ModelCommandRenderer().render(batch, buffers, outlines, buffers);
                new net.minecraft.client.render.command.ModelPartCommandRenderer().render(batch, buffers, outlines, buffers);
                new net.minecraft.client.render.command.CustomCommandRenderer().render(batch, buffers);
            }
        }
        return draws;
    }

    @SuppressWarnings("unchecked")
    private static void heads(net.minecraft.client.MinecraftClient client,
                              net.minecraft.client.network.OtherClientPlayerEntity player,
                              net.minecraft.util.Identifier skin, java.util.Map<String, List<Draw>> results) {
        var itemRenderer = (net.minecraft.client.render.item.model.special.SpecialModelRenderer<net.minecraft.client.texture.PlayerSkinCache.Entry>)
                new net.minecraft.client.render.item.model.special.PlayerHeadModelRenderer.Unbaked().bake(
                        new net.minecraft.client.render.item.model.special.SpecialModelRenderer.BakeContext() {
                            @Override public net.minecraft.client.render.entity.model.LoadedEntityModels entityModelSet() { return client.getLoadedEntityModels(); }
                            @Override public net.minecraft.client.texture.SpriteHolder spriteHolder() { return null; }
                            @Override public net.minecraft.client.texture.PlayerSkinCache playerSkinRenderCache() { return client.getPlayerSkinCache(); }
                        });
        var stack = new net.minecraft.item.ItemStack(net.minecraft.item.Items.PLAYER_HEAD);
        var profile = net.minecraft.component.type.ProfileComponent.ofStatic(player.getGameProfile());
        stack.set(net.minecraft.component.DataComponentTypes.PROFILE, profile);
        for (var display : net.minecraft.item.ItemDisplayContext.values()) for (int outline : new int[]{0, 0xFF26A3E8}) {
            SkinLayersRuntimeCapture queue = new SkinLayersRuntimeCapture();
            var entry = itemRenderer.getData(stack);
            itemRenderer.render(entry, display, new MatrixStack(), queue, 15728880, 655360, false, outline);
            results.put("head-item-" + display + "-" + (outline != 0), queue.finish());
        }
        for (int distance : new int[]{0, 13, 14, 15, 28}) for (int yaw : new int[]{0, 45, 170})
        for (var facing : new net.minecraft.util.math.Direction[]{null, net.minecraft.util.math.Direction.NORTH,
                net.minecraft.util.math.Direction.SOUTH, net.minecraft.util.math.Direction.EAST, net.minecraft.util.math.Direction.WEST}) {
            var blockState = facing == null ? net.minecraft.block.Blocks.PLAYER_HEAD.getDefaultState()
                    : net.minecraft.block.Blocks.PLAYER_WALL_HEAD.getDefaultState().with(net.minecraft.block.WallSkullBlock.FACING, facing);
            var block = new net.minecraft.block.entity.SkullBlockEntity(client.player.getBlockPos().add(distance, 0, 0), blockState);
            block.setWorld(client.world);
            block.readComponents(stack);
            net.minecraft.client.render.block.entity.BlockEntityRenderer<net.minecraft.block.entity.SkullBlockEntity,
                    net.minecraft.client.render.block.entity.state.SkullBlockEntityRenderState> renderer = client.getBlockEntityRenderDispatcher().get(block);
            var state = renderer.createRenderState();
            renderer.updateRenderState(block, state, 1, client.player.getEntityPos(), null);
            state.yaw = yaw;
            state.lightmapCoordinates = 15728880;
            SkinLayersRuntimeCapture queue = new SkinLayersRuntimeCapture();
            client.getBlockEntityRenderDispatcher().render(state, new MatrixStack(), queue,
                    new net.minecraft.client.render.state.CameraRenderState());
            results.put("head-block-" + distance + "-" + yaw + "-" + facing, queue.finish());
            if (distance == 0 && yaw == 0 && facing == null) skullData("block", block);
        }
    }

    private static void skullData(String name, Object object) {
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("skinlayers3d")) return;
        try {
            Class<?> data = Class.forName("dev.tr7zw.skinlayers.api.SkullData");
            System.out.println("Reference public SkullData " + name + "=" + data.isInstance(object)
                    + (data.isInstance(object) ? "; mesh=" + (data.getMethod("getMesh").invoke(object) != null) : ""));
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    static java.util.Map<String, List<Draw>> scenarios(net.minecraft.client.MinecraftClient client,
            net.minecraft.client.network.OtherClientPlayerEntity player, net.minecraft.util.Identifier skin) {
        var renderer = client.getEntityRenderDispatcher().getPlayerRenderer(player);
        vorga.phazeclient.testsupport.SkinLayersFixtureSkin.current = player.getSkin();
        vorga.phazeclient.testsupport.SkinLayersFixtureSkin.profileId = player.getGameProfile().id();
        player.setPosition(client.player.getX(), client.player.getY(), client.player.getZ());
        java.util.Map<String, List<Draw>> results = new java.util.LinkedHashMap<>();
        heads(client, player, skin, results);
        for (boolean left : new boolean[]{false, true}) for (boolean sleeve : new boolean[]{false, true}) {
            SkinLayersRuntimeCapture queue = new SkinLayersRuntimeCapture();
            if (left) renderer.renderLeftArm(new MatrixStack(), queue, 15728880, skin, sleeve);
            else renderer.renderRightArm(new MatrixStack(), queue, 15728880, skin, sleeve);
            results.put("arm-" + left + "-" + sleeve, queue.finish());
        }
        for (int angle : new int[]{0, 45, 170}) for (net.minecraft.util.math.Direction facing : new net.minecraft.util.math.Direction[]{
                null, net.minecraft.util.math.Direction.NORTH, net.minecraft.util.math.Direction.SOUTH,
                net.minecraft.util.math.Direction.EAST, net.minecraft.util.math.Direction.WEST}) {
            SkinLayersRuntimeCapture queue = new SkinLayersRuntimeCapture();
            var model = net.minecraft.client.render.block.entity.SkullBlockEntityRenderer.getModels(
                    client.getLoadedEntityModels(), net.minecraft.block.SkullBlock.Type.PLAYER);
            net.minecraft.client.render.block.entity.SkullBlockEntityRenderer.render(facing, angle, 0, new MatrixStack(), queue,
                    15728880, model, net.minecraft.client.render.block.entity.SkullBlockEntityRenderer.getCutoutRenderLayer(
                            net.minecraft.block.SkullBlock.Type.PLAYER, skin), 0, null);
            results.put("head-" + angle + "-" + facing, queue.finish());
        }
        for (int variant = 0; variant < 12; variant++) {
            player.setPosition(client.player.getX(), client.player.getY(), client.player.getZ());
            var state = renderer.createRenderState();
            renderer.updateRenderState(player, state, 1);
            stable(state);
            state.squaredDistanceToCamera = 0;
            state.hatVisible = state.jacketVisible = state.leftSleeveVisible = state.rightSleeveVisible = true;
            state.leftPantsLegVisible = state.rightPantsLegVisible = true;
            if (variant < 6) {
                switch (variant) {
                    case 0 -> state.hatVisible = false;
                    case 1 -> state.jacketVisible = false;
                    case 2 -> state.leftSleeveVisible = false;
                    case 3 -> state.rightSleeveVisible = false;
                    case 4 -> state.leftPantsLegVisible = false;
                    case 5 -> state.rightPantsLegVisible = false;
                }
            } else if (variant == 6) state.spectator = true;
            else if (variant == 7) state.invisible = true;
            else if (variant == 8) { state.invisible = true; state.invisibleToPlayer = true; }
            else if (variant == 9) state.outlineColor = 0xFF26A3E8;
            else if (variant == 10) { state.invisible = true; state.outlineColor = 0xFF26A3E8; }
            else { state.invisible = true; state.invisibleToPlayer = true; state.outlineColor = 0xFF26A3E8; }
            SkinLayersRuntimeCapture queue = new SkinLayersRuntimeCapture();
            renderer.render(state, new MatrixStack(), queue, new net.minecraft.client.render.state.CameraRenderState());
            results.put("visibility-" + variant, queue.finish());
        }
        for (double distance : new double[]{0, 13.9, 14, 14.1, 28}) for (int pose = 0; pose < (distance == 0 ? 10 : 1); pose++) {
            player.setPosition(client.player.getX() + distance, client.player.getY(), client.player.getZ());
            var state = renderer.createRenderState();
            renderer.updateRenderState(player, state, 1);
            stable(state);
            state.squaredDistanceToCamera = distance * distance;
            state.hatVisible = state.jacketVisible = state.leftSleeveVisible = state.rightSleeveVisible = true;
            state.leftPantsLegVisible = state.rightPantsLegVisible = true;
            state.isInSneakingPose = pose == 1;
            state.isSwimming = pose == 2; state.leaningPitch = pose == 2 ? 1 : 0;
            state.isGliding = pose == 3;
            state.hasVehicle = pose == 4;
            if (pose == 5) state.sleepingDirection = net.minecraft.util.math.Direction.EAST;
            if (pose == 6) { state.relativeHeadYaw = 37; state.pitch = -23; state.bodyYaw = 18; }
            if (pose == 7) { state.handSwingProgress = .6f; state.limbSwingAmplitude = .8f; state.limbSwingAnimationProgress = 2.3f; }
            if (pose == 8) state.hurt = true;
            if (pose == 9) { state.light = 0x00400030; state.age = 17; }
            state.pose = pose == 1 ? net.minecraft.entity.EntityPose.CROUCHING
                    : pose == 2 ? net.minecraft.entity.EntityPose.SWIMMING : net.minecraft.entity.EntityPose.STANDING;
            SkinLayersRuntimeCapture queue = new SkinLayersRuntimeCapture();
            renderer.render(state, new MatrixStack(), queue, new net.minecraft.client.render.state.CameraRenderState());
            results.put("player-" + distance + "-" + pose, queue.finish());
        }
        vorga.phazeclient.testsupport.SkinLayersFixtureSkin.current = null;
        return results;
    }

    private static void stable(net.minecraft.client.render.entity.state.PlayerEntityRenderState state) {
        state.age = 0;
        state.bodyYaw = 0; state.relativeHeadYaw = 0; state.pitch = 0;
        state.limbSwingAmplitude = 0; state.limbSwingAnimationProgress = 0;
        state.playerName = null;
    }

    private Recorder recorder(RenderLayer layer) {
        Recorder recorder = new Recorder();
        draws.add(new Draw(layer.getRenderPipeline().getLocation().toString(), recorder.vertices));
        return recorder;
    }

    private static final class Recorder implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();
        float x, y, z, u, v;
        int r = 255, g = 255, b = 255, a = 255, overlayU, overlayV, lightU, lightV;
        Integer fixedColor;
        @Override public VertexConsumer vertex(float x, float y, float z) { this.x=x; this.y=y; this.z=z; return this; }
        @Override public VertexConsumer texture(float u, float v) { this.u=u; this.v=v; return this; }
        @Override public VertexConsumer normal(float x, float y, float z) {
            vertices.add(new float[]{this.x,this.y,this.z,u,v,x,y,z,r,g,b,a,overlayU,overlayV,lightU,lightV}); return this;
        }
        @Override public VertexConsumer color(int r, int g, int b, int a) {
            if (fixedColor != null) return color(fixedColor);
            this.r=r; this.g=g; this.b=b; this.a=a; return this;
        }
        @Override public VertexConsumer color(int argb) {
            if (fixedColor != null) argb = fixedColor;
            r=argb >> 16 & 255; g=argb >> 8 & 255; b=argb & 255; a=argb >>> 24; return this;
        }
        @Override public VertexConsumer light(int u, int v) { lightU=u; lightV=v; return this; }
        @Override public VertexConsumer overlay(int u, int v) { overlayU=u; overlayV=v; return this; }
        @Override public VertexConsumer lineWidth(float width) { return this; }
    }
}
