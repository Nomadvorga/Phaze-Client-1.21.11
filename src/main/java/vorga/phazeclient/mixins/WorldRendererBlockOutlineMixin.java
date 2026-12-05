package vorga.phazeclient.mixins;

import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexRendering;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.state.WorldRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.render.Render3DUtil;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.implement.features.modules.other.BlockOverlay;

@Mixin(WorldRenderer.class)
public abstract class WorldRendererBlockOutlineMixin {

    @Redirect(
            method = "drawBlockOutline",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/VertexRendering;drawOutline(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumer;Lnet/minecraft/util/shape/VoxelShape;DDDIF)V"),
            require = 0
    )
    private void phaze$bufferOutline(MatrixStack matrices, VertexConsumer vertices,
                                     VoxelShape shape, double x, double y, double z,
                                     int color, float lineWidth) {
        BlockOverlay module = BlockOverlay.getInstance();
        if (module == null || !module.isEnabled() || !WorldOverlayRenderer.isRecording()) {
            VertexRendering.drawOutline(matrices, vertices, shape, x, y, z, color, lineWidth);
            return;
        }

        MatrixStack overlayMatrices = new MatrixStack();
        Render3DUtil.drawShapeOutline(overlayMatrices, shape, x, y, z,
                module.outlineColor.getColor(), lineWidth, true);
    }

    @Inject(method = "renderTargetBlockOutline", at = @At("HEAD"), require = 0)
    private void phaze$drawFill(VertexConsumerProvider.Immediate vertexConsumers,
                                MatrixStack matrices,
                                boolean translucent,
                                WorldRenderState worldRenderState,
                                CallbackInfo ci) {
        BlockOverlay module = BlockOverlay.getInstance();
        if (module == null || !module.isEnabled()) return;
        if (!"Filled".equalsIgnoreCase(module.style.getSelected())) return;
        if (!translucent) return;
        if (!WorldOverlayRenderer.isRecording()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null || mc.gameRenderer == null) return;
        if (!(mc.crosshairTarget instanceof BlockHitResult bhr)
                || bhr.getType() != HitResult.Type.BLOCK) {
            return;
        }

        Camera camera = mc.gameRenderer.getCamera();
        if (camera == null) return;

        BlockPos pos = bhr.getBlockPos();
        BlockState state = mc.world.getBlockState(pos);
        if (state.isAir()) return;

        VoxelShape shape = state.getOutlineShape(mc.world, pos, ShapeContext.of(camera.getFocusedEntity()));
        if (shape.isEmpty()) return;

        Vec3d cameraPos = camera.getCameraPos();
        int fillColor = module.fillColor.getColor();
        float fillAlphaScale = ((fillColor >>> 24) & 0xFF) / 255.0F;
        int opaqueRgb = 0xFF000000 | (fillColor & 0x00FFFFFF);
        MatrixStack overlayMatrices = new MatrixStack();

        shape.forEachBox((minX, minY, minZ, maxX, maxY, maxZ) ->
                Render3DUtil.drawBoxFill(overlayMatrices,
                        (float) (pos.getX() + minX - cameraPos.x),
                        (float) (pos.getY() + minY - cameraPos.y),
                        (float) (pos.getZ() + minZ - cameraPos.z),
                        (float) (pos.getX() + maxX - cameraPos.x),
                        (float) (pos.getY() + maxY - cameraPos.y),
                        (float) (pos.getZ() + maxZ - cameraPos.z),
                        opaqueRgb, fillAlphaScale)
        );
    }
}
