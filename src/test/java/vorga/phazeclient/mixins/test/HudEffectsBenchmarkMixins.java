package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.hud.CustomHudRenderer;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;

/** Register only in the dedicated benchmark test mod. Never include in a production mixin config. */
public final class HudEffectsBenchmarkMixins {
    private HudEffectsBenchmarkMixins() {}

    @Mixin(MinecraftClient.class)
    public abstract static class Frame {
        @Inject(method = "render(Z)V", at = @At("TAIL"))
        private void phaze$benchmarkFrame(boolean tick, CallbackInfo ci) {
            HudEffectsBenchmarkProbe.frame((MinecraftClient) (Object) this, tick);
        }
    }

    @Mixin(value = BatchedHudBuffer.class, remap = false)
    public abstract static class Batch {
        @Inject(method = "openCapture", at = @At("RETURN"))
        private void phaze$benchmarkBatch(CallbackInfoReturnable<HudCapture> cir) {
            if (cir.getReturnValue() != null) HudEffectsBenchmarkProbe.batchCapture();
        }
    }

    @Mixin(value = HudBuffer.class, remap = false)
    public abstract static class Child {
        @Inject(method = "openCapture", at = @At("RETURN"))
        private void phaze$benchmarkChild(CallbackInfoReturnable<HudCapture> cir) {
            if (cir.getReturnValue() != null) HudEffectsBenchmarkProbe.childCapture();
        }
    }

    @Mixin(value = Blur.class, remap = false)
    public abstract static class WorldSnapshot {
        @Inject(method = "captureHudInput", at = @At("RETURN"))
        private void phaze$benchmarkWorldSnapshot(CallbackInfo ci) {
            HudEffectsBenchmarkProbe.blurSnapshot();
        }
    }

    @Mixin(value = CustomHudRenderer.class, remap = false)
    public abstract static class Layout {
        @Inject(method = "rememberHudSnapBounds", at = @At("RETURN"))
        private static void phaze$benchmarkLayout(int index, Module owner, float x, float y, float width, float height,
                                                 CallbackInfo ci) {
            HudEffectsBenchmarkProbe.layout(index, owner, x, y, width, height);
        }
    }
}
