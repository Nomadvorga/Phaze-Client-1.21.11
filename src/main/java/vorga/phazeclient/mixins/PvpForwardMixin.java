package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.PvpMeleeHud;

@Mixin(KeyBinding.class)
public abstract class PvpForwardMixin {
    @Inject(method = "setPressed", at = @At("HEAD"))
    private void phaze$observeForward(boolean pressed, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.player != null && (Object) this == client.options.forwardKey
                && pressed != client.options.forwardKey.isPressed()) {
            PvpMeleeHud.getInstance().onForward(client, pressed);
        }
    }
}
