package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.MarkersHud;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;
import vorga.phazeclient.implement.features.modules.overlay.BetterF3Renderer;
import vorga.phazeclient.implement.hud.CustomHudRenderer;
import vorga.phazeclient.implement.hud.vanilla.HotbarTweaks;
import vorga.phazeclient.implement.messenger.MessengerToasts;

@Mixin(InGameHud.class)
public class InGameHudMixin {
    @Shadow @Final private MinecraftClient client;

    @Inject(method = "render", at = @At("HEAD"), require = 1)
    private void beginHudFrame(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        CustomHudRenderer.beginFrame(this.client, context);
        HotbarTweaks.advanceSlide();
        ScoreboardHud.getInstance().setSidebarWidth(0);
    }

    @Inject(method = "render", at = @At("TAIL"), require = 1)
    private void renderCustomHudFallback(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        MarkersHud.getInstance().renderPins(context, client);
        CustomHudRenderer.renderFrame(context);
        BetterF3Renderer.outsideDebug(context, client);
        MessengerToasts.render(context);
    }
}
