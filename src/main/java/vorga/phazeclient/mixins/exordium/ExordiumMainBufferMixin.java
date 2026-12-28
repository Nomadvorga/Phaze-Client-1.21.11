package vorga.phazeclient.mixins.exordium;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;

/** Exordium 2.1.1 shares one GUI buffer. Its pacing decision must agree at preparation and submission. */
@Pseudo
@Mixin(targets = "dev.tr7zw.exordium.components.BufferInstance", remap = false)
public abstract class ExordiumMainBufferMixin {
    @Unique private boolean phaze$refreshMainBuffer;

    @ModifyExpressionValue(method = "skipGuiRendering()Z", require = 1, allow = 1, remap = false,
            at = @At(value = "INVOKE", target = "Ldev/tr7zw/exordium/util/PacingTracker;isCooldownOver()Z", remap = false))
    private boolean phaze$prepareFreshHud(boolean due) {
        // Only reached when Exordium itself is enabled. A stable HUD keeps the configured frame limit.
        phaze$refreshMainBuffer = BossBarHud.getInstance().shouldRefreshExordium(System.nanoTime()) && !due;
        return due || phaze$refreshMainBuffer;
    }

    @ModifyExpressionValue(method = "renderBuffer()Z", require = 1, allow = 1, remap = false,
            at = @At(value = "INVOKE", target = "Ldev/tr7zw/exordium/util/PacingTracker;isCooldownOver()Z", remap = false))
    private boolean phaze$captureFreshHud(boolean due) {
        boolean refresh = phaze$refreshMainBuffer;
        phaze$refreshMainBuffer = false;
        return due || refresh;
    }
}
