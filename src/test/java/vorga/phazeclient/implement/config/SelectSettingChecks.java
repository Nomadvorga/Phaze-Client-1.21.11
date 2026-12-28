package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.features.modules.world.WeatherChanger;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class SelectSettingChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory(Path.of("build"), "select-settings-").toAbsolutePath();
        Object loader = FabricLoader.getInstance();
        Field gameDir = loader.getClass().getDeclaredField("gameDir");
        gameDir.setAccessible(true);
        Object previous = gameDir.get(loader);
        gameDir.set(loader, directory);
        try {
            staticChoices();
            legacyNames();
            dynamicChoices();
            weather();
            themeRoundTrip(directory);
        } finally {
            gameDir.set(loader, previous);
        }
        System.out.println("Select setting checks passed: " + checks);
    }

    private static void staticChoices() {
        Module module = new Module("unrelated", ModuleCategory.OTHER);
        List<String> events = new ArrayList<>();
        String[] options = {"Blue", "Default", "Black"};
        SelectSetting choice = new SelectSetting("Color Preset", "").value(options).selected("Default").onChange(events::add);
        module.setup(choice);
        options[1] = "Changed";
        choice.setSelected("Black");
        JsonObject input = value("Color Preset", "Lunar Blue");
        Runnable apply = SettingSerializer.LEGACY.prepare(module, input);
        check(choice.isSelected("Black") && events.equals(List.of("Black")), "prepare has no side effects");
        apply.run();
        apply.run();
        check(choice.isSelected("Default") && choice.getList().contains("Default"), "fallback is the declared default");
        check(events.equals(List.of("Black", "Default")), "one callback per effective transition");
        check(SettingSerializer.writeFlat(module).get("Color Preset").getAsString().equals("Lunar Blue"), "unrelated name retained");
        choice.setSelected("Default");
        check(!choice.isModified() && events.size() == 2, "explicit fallback replaces the unknown value without a second effect");
        choice.setSelected("Another Blue");
        choice.setSelected(null);
        check(choice.isSelected("Default") && !choice.isModified(), "direct selection cannot install undeclared names");
    }

    private static void legacyNames() {
        Module module = new Module("predictions", ModuleCategory.OTHER);
        SelectSetting choice = new SelectSetting("Entity Color Preset", "").value("Default", "Blue").selected("Default");
        SelectSetting nested = new SelectSetting("Entity Color Preset", "").value("Default", "Blue").selected("Default");
        module.setup(choice, new GroupSetting("Group", "").settings(nested));
        JsonObject data = value(choice.getConfigId(), "Lunar Blue");
        data.add("Group", data.deepCopy());
        SettingSerializer.LEGACY.prepare(module, data).run();
        check(choice.isSelected("Blue") && nested.isSelected("Default"), "legacy alias only migrates the root setting");
        check(SettingSerializer.writeFlat(module).get(choice.getConfigId()).getAsString().equals("Blue"), "alias is saved canonically");
        SettingSerializer.CURRENT.prepare(module, data).run();
        check(choice.isSelected("Default") && choice.getSerializedSelection().equals("Lunar Blue"), "v2 retains unrecognized names");
        SettingSerializer.LEGACY.prepare(module, value(choice.getConfigId(), "Future Blue")).run();
        check(choice.isSelected("Default") && choice.getSerializedSelection().equals("Future Blue"), "suffix alone cannot migrate");

        Module animator = new Module("chunk_animator", ModuleCategory.OTHER);
        SelectSetting animation = new SelectSetting("Animation Type", "").value("Top", "Bottom").selected("Bottom");
        animator.setup(animation);
        JsonObject fade = value("Animation Type", "Fade");
        SettingSerializer.LEGACY.prepare(animator, fade).run();
        check(animation.getSerializedSelection().equals("Bottom"), "removed Fade mode is canonicalized only in old profiles");
        SettingSerializer.CURRENT.prepare(animator, fade).run();
        check(animation.isSelected("Bottom") && animation.getSerializedSelection().equals("Fade"), "current unsupported Fade retained");

        Module helper = new Module("ft_helper", ModuleCategory.OTHER);
        SelectSetting circle = new SelectSetting("circle_color_preset", "").value("Black", "Blue");
        SelectSetting box = new SelectSetting("box_color_preset", "").value("Black", "Blue");
        helper.setup(circle, box);
        JsonObject legacy = value("Color Preset", "Lunar Blue");
        legacy.addProperty("box_color_preset", "Black");
        SettingSerializer.LEGACY.prepare(helper, legacy).run();
        check(circle.isSelected("Blue") && box.isSelected("Black"), "FT key migration precedes palette alias and explicit IDs win");

        FpsHud hud = FpsHud.getInstance();
        String before = hud.backgroundPreset.getSerializedSelection();
        try {
            JsonObject preset = value("Background Preset", "Lunar Blue");
            SettingSerializer.LEGACY.prepare(hud, preset).run();
            check(hud.backgroundPreset.isSelected("Blue"), "HUD alias is applied before validation");
            SettingSerializer.CURRENT.prepare(hud, preset).run();
            check(hud.backgroundPreset.isSelected("Vanilla"), "v2 HUD falls back to Vanilla");
        } finally {
            hud.backgroundPreset.restoreSelection(before);
        }
    }

    private static void dynamicChoices() {
        Module module = new Module("themes", ModuleCategory.OTHER);
        List<String> available = new ArrayList<>(List.of("Blue", "Default"));
        SelectSetting choice = new SelectSetting("Theme", "").dynamicValues(() -> available, "Default");
        module.setup(choice);
        SettingSerializer.LEGACY.prepare(module, value("Theme", "Lunar Blue")).run();
        check(choice.isSelected("Default"), "dynamic names are not palette aliases");
        available.clear();
        check(choice.getListLocalized().equals(List.of("Default")), "an empty provider is safe to cycle");
        JsonObject saved = SettingSerializer.writeFlat(module);
        choice.reset();
        SettingSerializer.CURRENT.prepare(module, saved).run();
        available.add("Lunar Blue");
        available.add("Default");
        check(choice.getSelectedLocalized().equals("Lunar Blue"), "selection returns after an empty-list save and reload");
        available.removeFirst();
        choice.reset();
        available.add("Lunar Blue");
        check(choice.isSelected("Default") && !choice.isModified(), "reset clears the pending selection");
    }

    private static void weather() {
        WeatherChanger weather = WeatherChanger.getInstance();
        JsonObject previous = SettingSerializer.writeFlat(weather);
        try {
            weather.restoreStateSilent(true);
            weather.rainDensity.setValue(25);
            weather.snowDensity.setValue(50);
            weather.thunderStrength.setValue(75);
            weather.weatherType.setSelected("Rain");
            check(weather.getRainGradient() == .25f && weather.getThunderGradient() == 0, "rain density");
            weather.weatherType.setSelected("Snow");
            check(weather.getRainGradient() == .5f && weather.getThunderGradient() == 0, "snow density");
            weather.weatherType.setSelected("Thunder");
            check(weather.getRainGradient() == 1 && weather.getThunderGradient() == .75f, "thunder strength");
            SettingSerializer.CURRENT.prepare(weather, value("Weather Type", "Hail")).run();
            check(weather.weatherType.isSelected("Clear") && WeatherChanger.visualRain(1) == 0
                    && WeatherChanger.visualThunder(1) == 0, "unknown weather never activates maximum rain");
            check(SettingSerializer.writeFlat(weather).get("Weather Type").getAsString().equals("Hail"), "unknown weather retained");
            weather.weatherType.setSelected("Rain");
            check(weather.getRainGradient() == .25f && weather.weatherType.getSerializedSelection().equals("Rain"), "valid choice wins");
            weather.restoreStateSilent(false);
            check(WeatherChanger.visualRain(.4f) == .4f && WeatherChanger.visualThunder(.1f) == .1f, "disabled weather passes through");
        } finally {
            SettingSerializer.CURRENT.prepareFlat(weather, previous).run();
        }
    }

    private static void themeRoundTrip(Path directory) throws Exception {
        Theme theme = Theme.getInstance();
        String before = theme.menuTheme.getSerializedSelection();
        try {
            ConfigManager manager = new ConfigManager(directory.toFile(), () -> List.of(theme));
            for (int version : List.of(1, 2)) {
                String name = "theme" + version;
                Path file = manager.getConfigFile(name).toPath();
                JsonObject data = value("theme", "Lunar Blue");
                data.addProperty("settingsVersion", version);
                data.add("modules", new JsonObject());
                Files.writeString(file, data.toString());
                check(manager.loadConfig(name) && theme.menuTheme.isSelected("Blue"), "safe runtime theme v" + version);
                manager.saveCurrentConfig();
                JsonObject saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                String expected = version == 1 ? "Blue" : "Lunar Blue";
                check(saved.get("theme").getAsString().equals(expected) && saved.getAsJsonObject("modules")
                        .getAsJsonObject(theme.getName()).getAsJsonObject("settings").get("Theme").getAsString().equals(expected),
                        "top-level and module theme agree after disk save v" + version);
            }
        } finally {
            theme.menuTheme.restoreSelection(before);
        }
    }

    private static JsonObject value(String key, String name) {
        JsonObject result = new JsonObject();
        result.addProperty(key, name);
        return result;
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
}
