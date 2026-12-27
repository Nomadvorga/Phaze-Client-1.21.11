package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.render.WeatherRendering;
import net.minecraft.world.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import vorga.phazeclient.implement.features.modules.graphics.NoRender;
import vorga.phazeclient.implement.features.modules.world.WeatherChanger;

@Mixin(WeatherRendering.class)
public abstract class WeatherVisualsMixin {
    @ModifyExpressionValue(method = "buildPrecipitationPieces",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getRainGradient(F)F"), require = 1)
    private float phaze$columnIntensity(float original) {
        return NoRender.getInstance().shouldHidePrecipitation() ? 0.0F : WeatherChanger.visualRain(original);
    }

    @ModifyExpressionValue(method = "addParticlesAndSound", require = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/world/ClientWorld;getRainGradient(F)F"))
    private float phaze$splashIntensity(float original) {
        return WeatherChanger.visualRain(original);
    }

    @ModifyExpressionValue(method = "getPrecipitationAt", require = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/biome/Biome;getPrecipitation(Lnet/minecraft/util/math/BlockPos;I)Lnet/minecraft/world/biome/Biome$Precipitation;"))
    private Biome.Precipitation phaze$precipitation(Biome.Precipitation original) {
        WeatherChanger weather = WeatherChanger.getInstance();
        if (!weather.isWeatherOverrideActive()) return original;
        return switch (weather.weatherType.getSelected()) {
            case "Snow" -> Biome.Precipitation.SNOW;
            case "Rain", "Thunder" -> Biome.Precipitation.RAIN;
            case "Clear" -> Biome.Precipitation.NONE;
            default -> original;
        };
    }
}
