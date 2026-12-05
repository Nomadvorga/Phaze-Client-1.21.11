package vorga.phazeclient.mixins.exordium;

import net.minecraft.client.gui.DrawContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;

@Pseudo
@Mixin(targets = "dev.tr7zw.exordium.components.HudBuffer", remap = false)
public abstract class ExordiumHudBufferMixin {
    @Shadow private boolean hasCache;

    @Inject(method = "prepare", at = @At("HEAD"), remap = false)
    private void phaze$refreshBossBar(DrawContext context, CallbackInfoReturnable<Object> cir) {
        // A fresh live draw also avoids displaying the old cached color for one extra frame.
        if (ExordiumAnimationBridge.shouldRefreshHudBuffer(this)) hasCache = false;
    }

    @Inject(method = "drawCached", at = @At("HEAD"), cancellable = true, remap = false)
    private void phaze$suppressCachedBossBar(DrawContext context, CallbackInfo ci) {
        if (ExordiumAnimationBridge.deferBufferedComponent(this)) ci.cancel();
    }
}
