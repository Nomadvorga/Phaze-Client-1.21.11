package vorga.phazeclient.mixins;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.TitlesHud;

@Mixin(InGameHud.class)
abstract class TitlesHudMixin implements TitlesHud.Source {
    @Shadow private Text title;
    @Shadow private Text subtitle;
    @Shadow private int titleRemainTicks;
    @Shadow private int titleFadeInTicks;
    @Shadow private int titleStayTicks;
    @Shadow private int titleFadeOutTicks;

    @Override public TitlesHud.Frame phaze$currentTitle() {
        if (title == null || titleRemainTicks <= 0) return null;
        return new TitlesHud.Frame(title, subtitle, titleRemainTicks, titleFadeInTicks, titleStayTicks, titleFadeOutTicks);
    }

    @Inject(method = "renderTitleAndSubtitle", at = @At("HEAD"), cancellable = true)
    private void phaze$moveTitle(DrawContext ctx, RenderTickCounter counter, CallbackInfo ci) {
        if (TitlesHud.getInstance().isEnabled()) ci.cancel();
    }
}
