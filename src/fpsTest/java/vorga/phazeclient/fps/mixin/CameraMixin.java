package vorga.phazeclient.fps.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.fps.FpsTestClient;

@Mixin(Mouse.class)
abstract class CameraMixin {
    // Mouse.tick still clears the deltas, updates the pointer and dispatches screen input.
    @Inject(method = "updateMouse(D)V", at = @At("HEAD"), cancellable = true)
    private void phazeFps$fixedView(double delta, CallbackInfo ci) {
        if (FpsTestClient.fixedView(MinecraftClient.getInstance())) ci.cancel();
    }
}
