package vorga.phazeclient.mixins;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.implement.hud.HudLabel;

@Mixin(DrawContext.class)
public abstract class DrawContextBatchMixin {
    // Both String and Text delegate here. An unqualified overload may only match the String entry point.
    @Inject(method = "drawText(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/OrderedText;IIIZ)V",
            at = @At("HEAD"), require = 1)
    private void phaze$beforeOrderedLabel(CallbackInfo ci) {
        phaze$enqueueDraw();
    }

    // Optional optimization. Keep the vanilla call, layer, batching hooks and foreign labels intact.
    @ModifyArg(method = "drawText(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/OrderedText;IIIZ)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/state/GuiRenderState;addText(Lnet/minecraft/client/gui/render/state/TextGuiElementRenderState;)V"),
            index = 0, require = 0)
    private TextGuiElementRenderState phaze$reuseHudLabel(TextGuiElementRenderState state) {
        return state.orderedText instanceof HudLabel label ? label.layout(state) : state;
    }

    // Mixin selects only the first overload by default. Preserve those entry points regardless of class file order.
    @Inject(method = {
            "fill(IIIII)V", "fillGradient",
            "drawGuiTexture(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/util/Identifier;IIII)V",
            "drawTexture(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/util/Identifier;IIFFIIIII)V",
            "drawItem(Lnet/minecraft/item/ItemStack;II)V", "addEntity", "addPlayerSkin"},
            at = @At("HEAD"), require = 1)
    private void phaze$beforeDeferredDraw(CallbackInfo ci) {
        phaze$enqueueDraw();
    }

    @org.spongepowered.asm.mixin.Unique
    private void phaze$enqueueDraw() {
        vorga.phazeclient.api.system.shape.batched.GuiDrawStats.bufferDraws++;
        BatchedRectangle.flushIfBatching();
        GuiBatch.queued((DrawContext) (Object) this);
    }

    @Inject(method = {"enableScissor", "disableScissor"}, at = @At("HEAD"), require = 1)
    private void phaze$beforeScissor(CallbackInfo ci) {
        if (vorga.phazeclient.base.util.render.ScissorManager.isSyncingVanilla()) return;
        GuiBatch.use((DrawContext) (Object) this);
        GuiBatch.flush();
    }
}
