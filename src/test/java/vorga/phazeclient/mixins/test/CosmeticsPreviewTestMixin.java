package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.special.EntityGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.cosmetics.CosmeticsPreviewCacheClientTest;
import vorga.phazeclient.implement.cosmetics.PreviewMarker;
import vorga.phazeclient.implement.menu.MenuFrameCache;

@Mixin(MinecraftClient.class)
public abstract class CosmeticsPreviewTestMixin {
    @Inject(method = "render(Z)V", at = @At("HEAD"))
    private void phaze$cosmeticsFrame(boolean tick, CallbackInfo ci) {
        var sampler = CosmeticsPreviewCacheClientTest.sampler;
        if (sampler != null) sampler.frameStart(System.nanoTime());
    }
}

@Mixin(GuiRenderer.class)
abstract class CosmeticsPreviewGuiTestMixin {
    @Inject(method = "prepareSpecialElement", at = @At("HEAD"))
    private void phaze$countPreviewPreparations(SpecialGuiElementRenderState state, int scale, CallbackInfo ci) {
        if (state instanceof EntityGuiElementRenderState entity
                && entity.renderState() instanceof PreviewMarker marker && marker.phaze$previewFrame() != null) {
            CosmeticsPreviewCacheClientTest.specialPreparations++;
        }
    }
}

/** Only the test client has this clock. Game ticks, animations and GPU work still use the real paths. */
@Mixin(value = MenuFrameCache.class, remap = false)
abstract class CosmeticsMenuClockTestMixin {
    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Ljava/lang/System;nanoTime()J"),
            require = 1, allow = 1)
    private long phaze$menuTime() {
        return CosmeticsPreviewCacheClientTest.menuTime();
    }
}
