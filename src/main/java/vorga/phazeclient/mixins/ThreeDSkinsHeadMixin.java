package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import net.minecraft.client.model.Model;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.block.entity.SkullBlockEntityModel;
import net.minecraft.client.render.block.entity.SkullBlockEntityRenderer;
import net.minecraft.client.render.command.ModelCommandRenderer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.model.SkullEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import vorga.phazeclient.implement.features.modules.appearance.ThreeDSkinsHelper;

@Mixin(SkullBlockEntityRenderer.class)
public abstract class ThreeDSkinsHeadMixin {
    @Unique private static SkullEntityModel phaze$baseHead;

    @WrapMethod(method = "render(Lnet/minecraft/client/render/block/entity/state/SkullBlockEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/render/state/CameraRenderState;)V", require = 1)
    private void phaze$headContext(net.minecraft.client.render.block.entity.state.SkullBlockEntityRenderState state,
                                   MatrixStack matrices, OrderedRenderCommandQueue queue,
                                   net.minecraft.client.render.state.CameraRenderState camera, Operation<Void> original) {
        var player = net.minecraft.client.MinecraftClient.getInstance().player;
        double distance = vorga.phazeclient.implement.features.modules.appearance.ThreeDSkins.getInstance().maxDistance.getValue();
        boolean previous = ThreeDSkinsHelper.setHeadRenderActive(state.skullType == net.minecraft.block.SkullBlock.Type.PLAYER
                && (player == null || state.pos == null || state.pos.getSquaredDistance(player.getBlockPos()) < distance * distance));
        try { original.call(state, matrices, queue, camera); }
        finally { ThreeDSkinsHelper.setHeadRenderActive(previous); }
    }

    @WrapOperation(method = "render(Lnet/minecraft/util/math/Direction;FFLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;ILnet/minecraft/client/render/block/entity/SkullBlockEntityModel;Lnet/minecraft/client/render/RenderLayer;ILnet/minecraft/client/render/command/ModelCommandRenderer$CrumblingOverlayCommand;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/RenderLayer;IIILnet/minecraft/client/render/command/ModelCommandRenderer$CrumblingOverlayCommand;)V"), require = 1)
    private static void phaze$voxelHead(OrderedRenderCommandQueue queue, Model<?> model, Object state,
                                        MatrixStack matrices, RenderLayer layer, int light, int overlay, int outlineColor,
                                       ModelCommandRenderer.CrumblingOverlayCommand crumbling, Operation<Void> original) {
        var mesh = crumbling == null && model instanceof SkullEntityModel
                && model.getRootPart().hasChild("head") && model.getRootPart().getChild("head").hasChild("hat")
                ? ThreeDSkinsHelper.headMesh(layer) : null;
        if (mesh == null) {
            original.call(queue, model, state, matrices, layer, light, overlay, outlineColor, crumbling);
            return;
        }
        if (phaze$baseHead == null) {
            var root = SkullEntityModel.getHeadTexturedModelData().createModel();
            root.getChild("head").getChild("hat").visible = false;
            phaze$baseHead = new SkullEntityModel(root);
        }
        original.call(queue, phaze$baseHead, state, matrices, layer, light, overlay, outlineColor, crumbling);
        SkullBlockEntityModel.SkullModelState headState = (SkullBlockEntityModel.SkullModelState) state;
        ThreeDSkinsHelper.submitHead(matrices, queue, layer, light, overlay, outlineColor, headState.yaw, mesh);
    }
}
