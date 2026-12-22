package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.gui.render.state.TexturedQuadGuiElementRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import vorga.phazeclient.implement.cosmetics.CosmeticItemIcon;

@Mixin(GuiRenderer.class)
public abstract class GuiRendererItemColorMixin {
    @ModifyArg(method = "prepareItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/state/GuiRenderState;addSimpleElementToCurrentLayer(Lnet/minecraft/client/gui/render/state/TexturedQuadGuiElementRenderState;)V"), require = 1)
    private TexturedQuadGuiElementRenderState phaze$colorCosmeticItem(TexturedQuadGuiElementRenderState quad,
            @Local(argsOnly = true) ItemGuiElementRenderState item) {
        return item.state() instanceof CosmeticItemIcon icon ? icon.quad(quad) : quad;
    }
}
