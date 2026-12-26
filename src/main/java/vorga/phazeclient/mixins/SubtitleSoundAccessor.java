package vorga.phazeclient.mixins;

import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.hud.SubtitlesHud$SoundEntry")
public interface SubtitleSoundAccessor {
    @Accessor("location") Vec3d phaze$location();
    @Accessor("time") long phaze$time();
}
