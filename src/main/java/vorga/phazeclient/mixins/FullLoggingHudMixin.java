package vorga.phazeclient.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.logging.FullLog;
import vorga.phazeclient.api.system.logging.FullLogGui;

@Mixin(targets = "vorga.phazeclient.implement.features.modules.hud.RectHudModule", remap = false)
public abstract class FullLoggingHudMixin {
    @Shadow private float hudX;
    @Shadow private float hudY;
    @Shadow private float hudScale;

    @Inject(method = {"setHudX", "setHudY", "setHudScale", "setHudXRatio", "setHudYRatio",
            "setHudPosition", "setHudPositionRatio", "resetHudTransform"}, at = @At("RETURN"), require = 0)
    private void phaze$fullLogHudTransform(CallbackInfo ci) {
        if (FullLog.isEnabled()) FullLogGui.hud((Module) (Object) this, ci.getId(), hudX, hudY, hudScale);
    }
}
