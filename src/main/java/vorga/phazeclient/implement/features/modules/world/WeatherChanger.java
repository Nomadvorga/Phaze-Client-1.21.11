package vorga.phazeclient.implement.features.modules.world;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

public final class WeatherChanger extends Module {
    private static final WeatherChanger INSTANCE = new WeatherChanger();

    public static WeatherChanger getInstance() {
        return INSTANCE;
    }

    public final SelectSetting weatherType = new SelectSetting("Weather Type", "Select the type of weather")
            .value("Clear", "Rain", "Thunder", "Snow")
            .selected("Clear");
    public final ValueSetting rainDensity = new ValueSetting("Rain Density", "Set the density of rain (0-100%)");
    public final ValueSetting thunderStrength = new ValueSetting("Thunder Strength", "Set the strength of thunder (0-100%)");
    public final ValueSetting snowDensity = new ValueSetting("Snow Density", "Set the density of snow (0-100%)");

    private WeatherChanger() {
        super("weather_changer", "Weather Changer", ModuleCategory.OTHER, true, false);
        rainDensity.range(0, 100).setValue(100).visible(() -> weatherType.isSelected("Rain"));
        thunderStrength.range(0, 100).setValue(100).visible(() -> weatherType.isSelected("Thunder"));
        snowDensity.range(0, 100).setValue(100).visible(() -> weatherType.isSelected("Snow"));
        weatherType.setFullWidth(true);
        rainDensity.setFullWidth(true);
        thunderStrength.setFullWidth(true);
        snowDensity.setFullWidth(true);
        setup(weatherType, rainDensity, thunderStrength, snowDensity);
    }

    public boolean isWeatherOverrideActive() {
        return isEnabled();
    }

    public static float visualRain(float original) {
        return INSTANCE.isWeatherOverrideActive() ? INSTANCE.getRainGradient() : original;
    }

    public static float visualThunder(float original) {
        return INSTANCE.isWeatherOverrideActive() ? INSTANCE.getThunderGradient() : original;
    }

    public float getRainGradient() {
        if (!isEnabled()) return 0.0f;
        return switch (weatherType.getSelected()) {
            case "Rain" -> rainDensity.getValue() / 100.0f;
            case "Snow" -> snowDensity.getValue() / 100.0f;
            case "Thunder" -> 1.0f;
            default -> 0.0f;
        };
    }

    public float getThunderGradient() {
        return isEnabled() && weatherType.isSelected("Thunder") ? thunderStrength.getValue() / 100.0f : 0.0f;
    }

    @Override
    public String getDescription() {
        return "Change the weather in the world (client-side, works on any server)";
    }

    @Override
    public String getIcon() {
        return "weather_changer.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    @Override
    public boolean showIconInSettings() {
        return false;
    }
}
