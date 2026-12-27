package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.overlay.Saturation;

@Mixin(InGameHud.class)
public class SaturationHudMixin {
    @Shadow @Final private MinecraftClient client;

    @Unique private boolean phaze$bubblesLifted = false;
    @Unique private static final int PHAZE_BUBBLE_LIFT_PX = 10;

    @Inject(method = "renderStatusBars", at = @At("TAIL"))
    private void phaze$onSaturationRenderStatusBars(DrawContext context, CallbackInfo ci) {
        Saturation module = Saturation.getInstance();
        if (module.isEnabled() && client.player != null) {
            module.drawBars(context, client.player, client.inGameHud.getTicks());
        }
    }

    @Inject(method = "renderAirBubbles", at = @At("HEAD"))
    private void phaze$liftAirBubblesHead(DrawContext context, PlayerEntity player,
                                          int heartCount, int maxAirBubbles, int top,
                                          CallbackInfo ci) {
        if (Saturation.getInstance().needsSecondRow(player)) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(0.0F, -PHAZE_BUBBLE_LIFT_PX);
            phaze$bubblesLifted = true;
        }
    }

    @Inject(method = "renderAirBubbles", at = @At("RETURN"))
    private void phaze$liftAirBubblesReturn(DrawContext context, PlayerEntity player,
                                            int heartCount, int maxAirBubbles, int top,
                                            CallbackInfo ci) {
        if (phaze$bubblesLifted) {
            context.getMatrices().popMatrix();
            phaze$bubblesLifted = false;
        }
    }
}
