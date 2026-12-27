package vorga.phazeclient.fps.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.fps.FpsTestClient;

@Mixin(MinecraftClient.class)
abstract class FrameMixin {
    @Inject(method = "render(Z)V", at = @At("TAIL"))
    private void phazeFps$presented(boolean tick, CallbackInfo ci) {
        if (tick) FpsTestClient.frame();
    }
}
