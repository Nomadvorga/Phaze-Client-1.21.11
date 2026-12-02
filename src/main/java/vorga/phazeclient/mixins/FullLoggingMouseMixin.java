package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.logging.FullLog;

@Mixin(Mouse.class)
public abstract class FullLoggingMouseMixin {
    @Inject(method = "onMouseButton(JLnet/minecraft/client/input/MouseInput;I)V", at = @At("HEAD"), require = 1)
    private void phaze$fullLogButton(long window, MouseInput input, int action, CallbackInfo ci) {
        if (FullLog.isEnabled() && MinecraftClient.getInstance().currentScreen == null) {
            FullLog.event("GAMEPLAY_MOUSE", "button=" + input.button() + " action=" + action + " modifiers=" + input.modifiers());
        }
    }

    @Inject(method = "onMouseScroll(JDD)V", at = @At("HEAD"), require = 1)
    private void phaze$fullLogScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (FullLog.isEnabled() && MinecraftClient.getInstance().currentScreen == null) {
            FullLog.event("GAMEPLAY_SCROLL", "horizontal=" + horizontal + " vertical=" + vertical);
        }
    }
}
