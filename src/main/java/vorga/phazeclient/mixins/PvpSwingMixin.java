package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.implement.features.modules.hud.PvpMeleeHud;

@Mixin(MinecraftClient.class)
public abstract class PvpSwingMixin {
    // Ignore early returns, such as clicks discarded during the vanilla miss cooldown.
    @Inject(method = "doAttack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;swingHand(Lnet/minecraft/util/Hand;)V"))
    private void phaze$observeSwing(CallbackInfoReturnable<Boolean> cir) {
        PvpMeleeHud.getInstance().onSwing((MinecraftClient) (Object) this);
    }
}
