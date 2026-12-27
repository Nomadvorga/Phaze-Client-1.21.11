package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.model.special.PlayerHeadModelRenderer;
import net.minecraft.client.texture.PlayerSkinCache;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import vorga.phazeclient.implement.features.modules.appearance.ThreeDSkinsHelper;

@Mixin(PlayerHeadModelRenderer.class)
public abstract class ThreeDSkinsHeadItemMixin {
    @WrapMethod(method = "render(Lnet/minecraft/client/texture/PlayerSkinCache$Entry;Lnet/minecraft/item/ItemDisplayContext;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;IIZI)V", require = 1)
    private void phaze$headContext(PlayerSkinCache.Entry skin, ItemDisplayContext display, MatrixStack matrices,
                                   OrderedRenderCommandQueue queue, int light, int overlay, boolean glint,
                                   int outline, Operation<Void> original) {
        boolean previous = ThreeDSkinsHelper.setHeadRenderActive(skin != null);
        try { original.call(skin, display, matrices, queue, light, overlay, glint, outline); }
        finally { ThreeDSkinsHelper.setHeadRenderActive(previous); }
    }
}
