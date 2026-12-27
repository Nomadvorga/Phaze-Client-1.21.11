package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import vorga.phazeclient.implement.features.modules.appearance.ThreeDSkinsHelper;

@Mixin(PlayerEntityRenderer.class)
public abstract class ThreeDSkinsFirstPersonMixin {
    @WrapMethod(method = "renderArm", require = 1)
    private void phaze$renderVoxelSleeve(MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                        Identifier skin, ModelPart arm, boolean sleeve, Operation<Void> original) {
        var model = ((PlayerEntityRenderer<?>)(Object)this).getModel();
        var overlay = sleeve ? ThreeDSkinsHelper.firstPersonMesh(skin, model, arm) : null;
        original.call(matrices, queue, light, skin, arm, sleeve && overlay == null);
        if (overlay != null) ThreeDSkinsHelper.submitFirstPerson(matrices, queue, light, skin, model, arm, overlay);
        var cosmetics = vorga.phazeclient.api.system.render.QueuedVertexConsumers.borrow();
        try {
            vorga.phazeclient.implement.cosmetics.CosmeticsRenderer.renderFirstPersonArm(
                    matrices, cosmetics, light, arm, arm == model.rightArm);
        } finally {
            cosmetics.flush(queue);
        }
    }
}
