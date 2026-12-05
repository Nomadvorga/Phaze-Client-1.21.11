package vorga.phazeclient.mixins;

import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.render.RenderSetup$TextureSpec")
public interface RenderTextureSpecAccessor {
    @Accessor("location") Identifier phaze$getLocation();
}
