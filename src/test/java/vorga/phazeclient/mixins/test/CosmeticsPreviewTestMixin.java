package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.special.EntityGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.cosmetics.CosmeticsPreviewCacheClientTest;
import vorga.phazeclient.implement.cosmetics.PreviewMarker;

/** Dedicated cosmetics run only: samples real client-loop frames, including ticks and presentation. */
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
