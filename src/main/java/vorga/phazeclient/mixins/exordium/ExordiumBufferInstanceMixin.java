package vorga.phazeclient.mixins.exordium;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;

@Pseudo
@Mixin(targets = "dev.tr7zw.exordium.components.BufferInstance", remap = false)
public abstract class ExordiumBufferInstanceMixin {
    // Exordium 1.x passes the current GUI context and returns a boolean; 2.1.x changed
    // this API to a no-argument capture method. Callback-only handlers match either form.
    @Inject(method = "renderBuffer", at = @At("HEAD"), require = 0, remap = false)
    private void phaze$beforeRenderBuffer(CallbackInfoReturnable<Boolean> cir) {
        ExordiumAnimationBridge.beforeBufferRender(this, null);
    }

    @Inject(method = "renderBuffer", at = @At("RETURN"), require = 0, remap = false)
    private void phaze$afterRenderBuffer(CallbackInfoReturnable<Boolean> cir) {
        ExordiumAnimationBridge.afterBufferRender(this);
    }

    @Inject(method = "postRender", at = @At("RETURN"), require = 0, remap = false)
    private void phaze$afterPostRender(CallbackInfo ci) {
        ExordiumAnimationBridge.afterBufferPostRender(this);
    }
}
