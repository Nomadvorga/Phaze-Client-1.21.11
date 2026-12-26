package vorga.phazeclient.mixins;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.StatusEffectsDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.PotionHud;

@Mixin(StatusEffectsDisplay.class)
abstract class PotionInventoryMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void phaze$inventoryEffects(DrawContext context, int mouseX, int mouseY, CallbackInfo ci) {
        PotionHud module = PotionHud.getInstance();
        if (module.isEnabled() && !module.showInInventory.isValue()) ci.cancel();
    }
}
