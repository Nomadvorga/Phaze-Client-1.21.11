package vorga.phazeclient.mixins;

import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(targets = "net.minecraft.client.gui.hud.SubtitlesHud$SubtitleEntry")
public interface SubtitleEntryAccessor {
    @Accessor("text") Text phaze$caption();
    @Accessor("sounds") List<SubtitleSoundAccessor> phaze$sounds();
}
