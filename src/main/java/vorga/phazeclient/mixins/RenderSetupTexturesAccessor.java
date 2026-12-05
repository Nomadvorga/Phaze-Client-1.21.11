package vorga.phazeclient.mixins;

import net.minecraft.client.render.RenderSetup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.Map;

@Mixin(RenderSetup.class)
public interface RenderSetupTexturesAccessor {
    @Accessor("textures") Map<String, ?> phaze$getTextures();
}
