package vorga.phazeclient.mixins;

import net.minecraft.client.render.entity.TntEntityRenderer;
import net.minecraft.client.render.entity.state.TntEntityRenderState;
import net.minecraft.entity.TntEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.render.IrisCompat;
import vorga.phazeclient.implement.features.modules.overlay.TntCountdown;

@Mixin(TntEntityRenderer.class)
public abstract class TntEntityRendererMixin {

    @Inject(
            method = "updateRenderState(Lnet/minecraft/entity/TntEntity;Lnet/minecraft/client/render/entity/state/TntEntityRenderState;F)V",
            at = @At("TAIL"),
            require = 1
    )
    private void phaze$captureTntCountdown(TntEntity entity, TntEntityRenderState state, float tickProgress, CallbackInfo ci) {
        if (IrisCompat.isShadowPass()) return;
        TntCountdown.captureTimer(state);
    }
}
