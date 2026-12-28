package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.NametagHud;

@Mixin(GameRenderer.class)
public abstract class GameRendererNametagMixin {
    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void phaze$beginNametagBlurFrame(RenderTickCounter tickCounter, CallbackInfo ci) {
        NametagHud nametag = NametagHud.getInstance();
        MinecraftClient client = MinecraftClient.getInstance();
        boolean hidden = client != null && client.options != null && nametag != null
                && nametag.hideInF1.isValue() && client.options.hudHidden;
        boolean blurEnabled = nametag != null
                && nametag.isEnabled()
                && nametag.background.isValue()
                && nametag.backgroundBlurRadius.getValue() > 0.0F
                && !hidden;
        Blur.INSTANCE.beginWorldSpaceFrame(blurEnabled ? nametag.backgroundBlurRadius.getValue() : 0);
    }
}
