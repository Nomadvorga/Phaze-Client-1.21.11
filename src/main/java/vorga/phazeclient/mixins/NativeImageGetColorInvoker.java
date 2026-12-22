package vorga.phazeclient.mixins;

import net.minecraft.client.texture.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(NativeImage.class)
public interface NativeImageGetColorInvoker {

    @Invoker("getColor")
    int phaze$invokeGetColor(int x, int y);
}
