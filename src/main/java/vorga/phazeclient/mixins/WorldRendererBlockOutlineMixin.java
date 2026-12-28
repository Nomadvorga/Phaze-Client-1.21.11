package vorga.phazeclient.mixins;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexRendering;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.state.OutlineRenderState;
import net.minecraft.client.render.state.WorldRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.render.Render3DUtil;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.implement.features.modules.world.BlockOverlay;

@Mixin(WorldRenderer.class)
public abstract class WorldRendererBlockOutlineMixin {
    // Both helpers read camera-relative positions. The late pass provides the world view matrix.
    @Unique private final MatrixStack phaze$blockOverlayMatrices = new MatrixStack();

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

        int outlineColor = module.outlineColor.getColor();
        if ((outlineColor >>> 24) != 0) {
            Render3DUtil.drawShapeOutline(phaze$blockOverlayMatrices, shape, x, y, z, outlineColor, lineWidth, true);
        }
    }

    @Inject(method = "renderTargetBlockOutline", at = @At("HEAD"), require = 0)
    private void phaze$drawFill(VertexConsumerProvider.Immediate vertexConsumers,
                                MatrixStack matrices,
                                boolean translucent,
                                WorldRenderState worldRenderState,
                                CallbackInfo ci) {
        // Follow the same extracted target and pass as vanilla, including a suppressed outline.
        OutlineRenderState outline = worldRenderState.outlineRenderState;
        if (outline == null || outline.isTranslucent() != translucent || !WorldOverlayRenderer.isRecording()) return;
        BlockOverlay module = BlockOverlay.getInstance();
        if (module == null || !module.isEnabled() || !"Filled".equalsIgnoreCase(module.style.getSelected())) return;
        int fillColor = module.fillColor.getColor();
        VoxelShape shape = outline.shape();
        if ((fillColor >>> 24) == 0 || shape.isEmpty()) return;
        BlockPos pos = outline.pos();
        Vec3d cameraPos = worldRenderState.cameraRenderState.pos;
        double x = pos.getX() - cameraPos.x;
        double y = pos.getY() - cameraPos.y;
        double z = pos.getZ() - cameraPos.z;
        MatrixStack overlayMatrices = phaze$blockOverlayMatrices;

        shape.forEachBox((minX, minY, minZ, maxX, maxY, maxZ) ->
                Render3DUtil.drawBoxFill(overlayMatrices,
                        (float) (x + minX), (float) (y + minY), (float) (z + minZ),
                        (float) (x + maxX), (float) (y + maxY), (float) (z + maxZ),
                        fillColor, 1.0F)
        );
    }
}
