package vorga.phazeclient.mixins;

import net.minecraft.client.gui.render.SpecialGuiElementRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.TexturedQuadGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.EntityGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.cosmetics.CosmeticPlayerPreviewRenderer;
import vorga.phazeclient.implement.cosmetics.PreviewMarker;

@Mixin(SpecialGuiElementRenderer.class)
public abstract class SpecialGuiElementFadeMixin {
    @Unique private float phaze$previewAlpha = 1.0F;
    @Unique private CosmeticPlayerPreviewRenderer phaze$cosmeticPreview;
    @Shadow @Final protected VertexConsumerProvider.Immediate vertexConsumers;
    @Shadow protected abstract void render(SpecialGuiElementRenderState state, MatrixStack matrices);

    @Inject(method = "render(Lnet/minecraft/client/gui/render/state/special/SpecialGuiElementRenderState;Lnet/minecraft/client/gui/render/state/GuiRenderState;I)V",
            at = @At("HEAD"), cancellable = true)
    private void phaze$cachedCosmeticPreview(SpecialGuiElementRenderState state,
                                            GuiRenderState guiState, int guiScale, CallbackInfo ci) {
        if (!(state instanceof EntityGuiElementRenderState entity)
                || !(entity.renderState() instanceof PreviewMarker marker)
                || marker.phaze$previewSelection() == null || marker.phaze$previewFrame() == null) return;
        if (phaze$cosmeticPreview == null) phaze$cosmeticPreview = new CosmeticPlayerPreviewRenderer();
        phaze$cosmeticPreview.render(entity, guiState, guiScale, (current, matrices) -> {
            render(current, matrices);
            vertexConsumers.draw();
        });
        ci.cancel();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void phaze$closeCosmeticPreview(CallbackInfo ci) {
        if (phaze$cosmeticPreview != null) {
            phaze$cosmeticPreview.close();
            phaze$cosmeticPreview = null;
        }
    }

    @Inject(method = "renderElement", at = @At("HEAD"))
    private void phaze$capturePreviewAlpha(SpecialGuiElementRenderState state,
                                           GuiRenderState guiState, CallbackInfo ci) {
        if (state instanceof EntityGuiElementRenderState entity
                && entity.renderState() instanceof PreviewMarker marker) {
            phaze$previewAlpha = marker.phaze$previewAlpha();
        } else {
            phaze$previewAlpha = 1.0F;
        }
    }

    @ModifyArg(
            method = "renderElement",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/render/state/GuiRenderState;addSimpleElementToCurrentLayer(Lnet/minecraft/client/gui/render/state/TexturedQuadGuiElementRenderState;)V"),
            index = 0
    )
    private TexturedQuadGuiElementRenderState phaze$fadePreview(
            TexturedQuadGuiElementRenderState quad) {
        if (phaze$previewAlpha >= 0.999F) return quad;
        int a = Math.round(Math.max(0.0F, Math.min(1.0F, phaze$previewAlpha)) * 255.0F);
        int color = (a << 24) | (a << 16) | (a << 8) | a;
        return new TexturedQuadGuiElementRenderState(
                quad.pipeline(), quad.textureSetup(), quad.pose(),
                quad.x1(), quad.y1(), quad.x2(), quad.y2(),
                quad.u1(), quad.u2(), quad.v1(), quad.v2(),
                color, quad.scissorArea(), quad.bounds());
    }
}
