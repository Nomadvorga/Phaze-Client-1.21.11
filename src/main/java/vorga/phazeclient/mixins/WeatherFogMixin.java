package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.render.fog.AtmosphericFogModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import vorga.phazeclient.implement.features.modules.other.WeatherChanger;

@Mixin(AtmosphericFogModifier.class)
public abstract class WeatherFogMixin {
    @ModifyExpressionValue(method = {"getFogColor", "method_76304"}, require = 2,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/world/ClientWorld;getRainGradient(F)F"))
    private float phaze$visualRain(float original) {
        return WeatherChanger.visualRain(original);
    }

    @ModifyExpressionValue(method = "getFogColor", require = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/world/ClientWorld;getThunderGradient(F)F"))
    private float phaze$visualThunder(float original) {
        return WeatherChanger.visualThunder(original);
    }
}
