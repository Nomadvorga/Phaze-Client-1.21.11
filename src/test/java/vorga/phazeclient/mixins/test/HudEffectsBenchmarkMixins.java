package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.implement.hud.HudBenchmarkLayout;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.hud.CustomHudRenderer;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;

public final class HudEffectsBenchmarkMixins {
    private HudEffectsBenchmarkMixins() {}

    /** Keep background reconnect loops out of this isolated, offline singleplayer fixture. */
    @Mixin(value = vorga.phazeclient.base.util.MessengerService.class, remap = false)
    public abstract static class OfflineChat {
        @Inject(method = "start()V", at = @At("HEAD"), cancellable = true)
        private void phaze$skipReconnect(CallbackInfo ci) {
            if (Boolean.getBoolean("phaze.hudEffectsBench.enabled") && "".equals(System.getProperty("phaze.rules.api"))) ci.cancel();
        }
    }

    @Mixin(MinecraftClient.class)
    public abstract static class Frame {
        @Inject(method = "render(Z)V", at = @At("TAIL"))
        private void phaze$benchmarkFrame(boolean tick, CallbackInfo ci) {
            HudEffectsBenchmarkProbe.frame((MinecraftClient) (Object) this, tick);
        }
    }

    @Mixin(value = BatchedHudBuffer.class, remap = false)
    public abstract static class Batch {
        @Inject(method = "blit(Lnet/minecraft/client/gui/DrawContext;)V", at = @At("HEAD"))
        private void phaze$benchmarkBlitStart(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(3); }

        @Inject(method = "blit(Lnet/minecraft/client/gui/DrawContext;)V", at = @At("RETURN"))
        private void phaze$benchmarkBlitEnd(CallbackInfo ci) {
            HudEffectsBenchmarkProbe.endCpuSection(3);
            HudEffectsBenchmarkProbe.composed();
        }

        @Inject(method = "openCapture", at = @At("RETURN"))
        private void phaze$benchmarkBatch(CallbackInfoReturnable<HudCapture> cir) {
            HudEffectsBenchmarkProbe.opened(cir.getReturnValue(), true);
        }
    }

    @Mixin(net.minecraft.client.gui.render.GuiRenderer.class)
    public abstract static class GuiSubmissions {
        @Inject(method = "render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", at = @At("HEAD"))
        private void phaze$benchmarkGuiSubmission(CallbackInfo ci) {
            HudEffectsBenchmarkProbe.beginCpuSection(5);
            if (HudCapture.isActive()) {
                HudEffectsBenchmarkProbe.beginCpuSection(10);
                HudEffectsBenchmarkProbe.guiSubmission();
            }
        }

        @Inject(method = "render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", at = @At("RETURN"))
        private void phaze$benchmarkGuiEnd(CallbackInfo ci) {
            HudEffectsBenchmarkProbe.endCpuSection(10);
            HudEffectsBenchmarkProbe.endCpuSection(5);
        }
    }

    @Mixin(value = HudBuffer.class, remap = false)
    public abstract static class Child {
        @Inject(method = "openCapture", at = @At("RETURN"))
        private void phaze$benchmarkChild(CallbackInfoReturnable<HudCapture> cir) {
            HudEffectsBenchmarkProbe.opened(cir.getReturnValue(), false);
        }
    }

    @Mixin(value = HudCapture.class, remap = false)
    public abstract static class Commit {
        @Inject(method = "close(Z)V", at = @At("RETURN"))
        private void phaze$benchmarkCommit(boolean success, CallbackInfo ci) {
            HudEffectsBenchmarkProbe.closed((HudCapture) (Object) this);
        }
    }

    @Mixin(value = Blur.class, remap = false)
    public abstract static class WorldSnapshot {
        @ModifyVariable(method = "captureBaseFrameForBlur(Z)V", at = @At("HEAD"), argsOnly = true)
        private boolean phaze$liveFilterControl(boolean allowed) {
            return allowed && !HudEffectsBenchmarkProbe.forceLiveFilter();
        }

        private static final String KAWASE_RUN = "Lvorga/phazeclient/api/system/shape/implement/HudKawasePasses;run(Lnet/minecraft/client/gl/Framebuffer;Lnet/minecraft/client/gl/Framebuffer;FLjava/util/List;)V";

        @Inject(method = "prepareHudBlurGroups", at = @At(value = "INVOKE", target = KAWASE_RUN))
        private void phaze$benchmarkFilter(CallbackInfo ci) {
            HudEffectsBenchmarkProbe.kawaseRun();
        }

        @Inject(method = "applyOptimizedHudKawaseBlur", at = @At(value = "INVOKE", target = KAWASE_RUN))
        private void phaze$benchmarkIndividualFilter(CallbackInfoReturnable<?> cir) {
            HudEffectsBenchmarkProbe.kawaseRun();
        }

        @Inject(method = "captureBaseFrameForBlur(Z)V", at = @At("HEAD"))
        private void phaze$benchmarkBlurStart(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(4); }

        @Inject(method = "captureBaseFrameForBlur(Z)V", at = @At("RETURN"))
        private void phaze$benchmarkBlurEnd(CallbackInfo ci) { HudEffectsBenchmarkProbe.endCpuSection(4); }

        @Inject(method = "captureHudInput", at = @At("HEAD"))
        private void phaze$benchmarkInputStart(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(6); }

        @Inject(method = "captureHudInput", at = @At("RETURN"))
        private void phaze$benchmarkWorldSnapshot(CallbackInfo ci) {
            HudEffectsBenchmarkProbe.endCpuSection(6);
            HudEffectsBenchmarkProbe.blurSnapshot();
        }
    }

    @Mixin(targets = "vorga.phazeclient.api.system.shape.implement.HudKawasePasses", remap = false)
    public abstract static class Filter {
        @Inject(method = "run", at = @At("HEAD"))
        private void phaze$start(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(7); }
        @Inject(method = "run", at = @At("RETURN"))
        private void phaze$end(CallbackInfo ci) { HudEffectsBenchmarkProbe.endCpuSection(7); }
    }

    @Mixin(value = vorga.phazeclient.implement.hud.HudLabel.class, remap = false)
    public abstract static class Text {
        @Inject(method = "layout", at = @At("HEAD"))
        private void phaze$start(CallbackInfoReturnable<?> ci) { HudEffectsBenchmarkProbe.beginCpuSection(8); }
        @Inject(method = "layout", at = @At("RETURN"))
        private void phaze$end(CallbackInfoReturnable<?> ci) { HudEffectsBenchmarkProbe.endCpuSection(8); }
    }

    @Mixin(targets = "vorga.phazeclient.api.system.hud.HudBlurBackground$State", remap = false)
    public abstract static class Geometry {
        @Inject(method = "setupVertices", at = @At("HEAD"))
        private void phaze$start(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(9); }
        @Inject(method = "setupVertices", at = @At("RETURN"))
        private void phaze$end(CallbackInfo ci) { HudEffectsBenchmarkProbe.endCpuSection(9); }
    }

    @Mixin(value = CustomHudRenderer.class, remap = false)
    public abstract static class Layout {
        @Inject(method = "beginFrame", at = @At("HEAD"))
        private static void phaze$benchmarkBeginStart(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(0); }

        @Inject(method = "beginFrame", at = @At("RETURN"))
        private static void phaze$benchmarkBeginEnd(CallbackInfo ci) { HudEffectsBenchmarkProbe.endCpuSection(0); }

        @Inject(method = "renderFrame", at = @At("HEAD"))
        private static void phaze$benchmarkRenderStart(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(1); }

        @Inject(method = "renderFrame", at = @At("RETURN"))
        private static void phaze$benchmarkRenderEnd(CallbackInfo ci) { HudEffectsBenchmarkProbe.endCpuSection(1); }

        @Inject(method = "renderHudInternal", at = @At("HEAD"))
        private static void phaze$benchmarkInternalStart(CallbackInfo ci) { HudEffectsBenchmarkProbe.beginCpuSection(2); }

        @Inject(method = "renderHudInternal", at = @At("RETURN"))
        private static void phaze$benchmarkInternalEnd(CallbackInfo ci) { HudEffectsBenchmarkProbe.endCpuSection(2); }

        @Inject(method = "layout", at = @At("RETURN"))
        private static void phaze$benchmarkLayout(CallbackInfoReturnable<?> cir) {
            if (HudEffectsBenchmarkProbe.recordingDiagnostics()) HudBenchmarkLayout.observe(cir.getReturnValue());
        }
    }
}
