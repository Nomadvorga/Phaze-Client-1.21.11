package vorga.phazeclient.mixins;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.SubtitlesHud;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.AudioSubtitlesHud;

import java.util.List;

@Mixin(SubtitlesHud.class)
abstract class AudioSubtitlesMixin {
    @Shadow @Final private List<SubtitleEntryAccessor> audibleEntries;

    // Keep vanilla listener registration, distance filtering and lifetime management intact.
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;createNewRootLayer()V"), cancellable = true)
    private void phaze$drawWithHud(DrawContext context, CallbackInfo ci) {
        AudioSubtitlesHud panel = AudioSubtitlesHud.getInstance();
        if (panel.isEnabled()) {
            panel.setAudibleEntries(audibleEntries);
            ci.cancel();
        }
    }
}
