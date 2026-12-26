package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.hud.vanilla.HotbarTweaks;

@Mixin(InGameHud.class)
public class HotbarHudMixin {
    @Inject(
            method = "renderHotbarItem(Lnet/minecraft/client/gui/DrawContext;IILnet/minecraft/client/render/RenderTickCounter;Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/item/ItemStack;I)V",
            at = @At("TAIL")
    )
    private void phaze$drawCooldownNumber(
            DrawContext context, int x, int y, RenderTickCounter tickCounter,
            PlayerEntity player, ItemStack stack, int seed, CallbackInfo ci
    ) {
        HotbarTweaks.drawCooldownNumber(
                context, x, y, tickCounter.getTickProgress(false), player, stack);
    }

    @WrapOperation(
            method = "renderHotbar",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/DrawContext;drawGuiTexture(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/util/Identifier;IIII)V",
                    ordinal = 1), require = 1
    )
    private void phaze$slideSelection(DrawContext context, RenderPipeline pipeline, Identifier texture,
                                      int x, int y, int width, int height, Operation<Void> original) {
        HotbarTweaks.renderSelection(
                context, pipeline, texture, x, y, width, height,
                nx -> original.call(context, pipeline, texture, nx, y, width, height));
    }

    @Inject(method = "renderHotbar", at = @At("TAIL"))
    private void phaze$drawHotbarUtilityHighlights(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        HotbarTweaks.drawUtilityHighlights(context);
    }
}
