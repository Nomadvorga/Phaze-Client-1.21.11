package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.features.modules.hud.HudBackgroundMigration;
import vorga.phazeclient.implement.menu.MenuPalettes;
import vorga.phazeclient.implement.features.modules.world.WeatherChanger;
import vorga.phazeclient.implement.menu.MenuUiSettings;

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
            panoramaSpeedDefaults();
            staticChoices();
            multipleChoices();
            legacyNames();
            dynamicChoices();
            weather();
            themeRoundTrip(directory);
            guiScaleRoundTrip(directory);
            checks += SettingRoundTripCases.run();
        } finally {
            gameDir.set(loader, previous);
        }
        System.out.println("Select setting checks passed: " + checks);
    }

    private static void panoramaSpeedDefaults() {
        Theme theme = Theme.getInstance();
        MenuUiSettings menu = MenuUiSettings.getInstance();
        check(menu.getPanoramaSpeed() == 10.0D, "First launch uses ten percent panorama speed");
        JsonObject previous = new JsonObject();
        previous.add("modules", new JsonObject());
        previous.addProperty("menuPanoramaSpeed", menu.getPanoramaSpeed());
        previous.addProperty("menuPanoramaSpeedScaleVersion", MenuPreferences.PANORAMA_SPEED_SCALE_VERSION);
        previous.addProperty("menuGuiFpsLimit", menu.getGuiFpsLimit());
        previous.addProperty("menuGuiScale", menu.getGuiScale());
        previous.addProperty("menuPanoramaPreset", menu.getSelectedPanoramaPresetId());
        previous.addProperty("customMainMenuEnabled", menu.isCustomMainMenuEnabled());
        try {
            for (int version : List.of(0, 1, 2, 3)) {
                JsonObject data = new JsonObject();
                data.add("modules", new JsonObject());
                if (version > 0) data.addProperty("menuPanoramaSpeedScaleVersion", version);
                ConfigSnapshot.prepare(data, List.of(), menu, theme).run();
                check(menu.getPanoramaSpeed() == 10.0D,
                        "Missing panorama speed uses ten percent without legacy conversion v" + version);
                data.addProperty("menuPanoramaSpeed", 7.0D);
                ConfigSnapshot.prepare(data, List.of(), menu, theme).run();
                double expected = version < 2 ? 70.0D : version == 2 ? 14.0D : 7.0D;
                check(menu.getPanoramaSpeed() == expected, "Explicit panorama speed retains its migration v" + version);
            }
        } finally {
            ConfigSnapshot.prepare(previous, List.of(), menu, theme).run();
        }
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
        expectRegistered(() -> choice.value("Foreign"));
        expectRegistered(() -> choice.dynamicValues(() -> List.of("Foreign"), "Foreign"));
        check(choice.isSelected("Default") && !choice.hasDynamicValues(), "registered tokens stay bound to their labels");
    }

    private static void expectRegistered(Runnable action) {
        try {
            action.run();
            throw new AssertionError("changed choices after registration");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("registered"), "registration error is explicit");
        }
    }

    private static void multipleChoices() {
        Module module = new Module("multiple", ModuleCategory.OTHER);
        String[] options = {"A", "B"};
        MultiSelectSetting choice = new MultiSelectSetting("Options", "").value(options).selected("B");
        module.setup(choice);
        options[0] = "Foreign";
        String mixed = "Foreign,B,Будущее,A,Foreign";
        for (SettingSerializer format : SettingSerializer.values()) {
            Runnable apply = format.prepareFlat(module, value("Options", mixed));
            check(choice.getSelected().equals(List.of("B")), "prepare does not mutate multiple choices");
            apply.run();
            JsonObject copy = SettingSerializer.writeFlat(module);
            check(choice.getSelected().equals(List.of("B", "A")) && !choice.isSelected("Foreign"), "only known options run");
            check(copy.get("Options").getAsString().equals(mixed), "foreign options keep original order and spelling");
            choice.reset();
            SettingSerializer.CURRENT.preparePaste(module, copy).run();
            check(SettingSerializer.writeFlat(module).equals(copy), "clipboard retains unavailable options");
            choice.toggleOption("A");
            check(SettingSerializer.writeFlat(module).get("Options").getAsString().equals("Foreign,B,Будущее,Foreign"),
                    "partial removal preserves unavailable tokens in place");
            choice.toggleOption("A");
            check(choice.getSelected().equals(List.of("A", "B"))
                    && choice.getSerializedSelection().equals(List.of("Foreign", "A", "B", "Будущее", "Foreign")),
                    "partial addition preserves foreign order and known option order");
            choice.restoreSelection(List.of("B", "Future", "B"));
            choice.toggleOption("B");
            check(choice.getSelected().isEmpty() && choice.getSerializedSelection().equals(List.of("Future")),
                    "all occurrences of a deselected option are removed");
            choice.toggleOption("A");
            check(choice.getSerializedSelection().equals(List.of("Future", "A")), "adding to future-only selection");
            choice.setSelected(List.of("B", "Foreign", "B"));
            check(!choice.isModified() && choice.getSelected().equals(List.of("B"))
                    && SettingSerializer.writeFlat(module).get("Options").getAsString().equals("B"), "explicit replacement discards foreign tokens");
            format.prepare(module, value("Options", "Future,B")).run();
            check(choice.isModified() && choice.getSelected().equals(List.of("B")), "hidden foreign names can be reset");
            format.prepare(module, value("Options", "Future")).run();
            check(choice.getSelected().isEmpty() && SettingSerializer.writeFlat(module).get("Options").getAsString().equals("Future"),
                    "unknown-only list never activates defaults");
            choice.reset();
            check(!choice.isModified() && choice.getSelected().equals(List.of("B")), "reset removes all unavailable options");
        }
        expectRegistered(() -> choice.value("Foreign"));
        List<String> defaults = new ArrayList<>(List.of("A"));
        choice.setDefaultSelected(defaults);
        defaults.clear();
        choice.reset();
        check(choice.getSelected().equals(List.of("A")), "defaults are independent of supplied lists");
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
        int before = hud.backgroundColor.getColor();
        try {
            JsonObject preset = value("Background Preset", "Lunar Blue");
            SettingSerializer.LEGACY.prepare(hud, preset).run();
            check(hud.backgroundColor.getColor() == (0x80000000 | (MenuPalettes.BLUE.chipActive() & 0xFFFFFF)), "legacy HUD alias");
            SettingSerializer.CURRENT.prepare(hud, preset).run();
            check(hud.backgroundColor.getColor() == 0x6F000000, "unknown preset falls back to the default");
            preset.addProperty("Background Preset", "Solar Ember");
            preset.addProperty("Color Brightness", 0);
            preset.addProperty("Background Opacity", 20);
            SettingSerializer.CURRENT.prepare(hud, preset).run();
            check(hud.backgroundColor.getColor() == 0x33000000, "palette brightness and opacity are baked in");
            preset.addProperty("Background Preset", "Custom Color");
            preset.addProperty("Custom Background Color", 0x80123456);
            SettingSerializer.CURRENT.prepare(hud, preset).run();
            check(hud.backgroundColor.getColor() == 0x1A123456, "custom alpha is multiplied only once");
            preset.addProperty("Background Preset", "Gradient");
            preset.addProperty("Gradient Start Color", 0xFFAABBCC);
            preset.addProperty("Gradient End Color", 0xFF123456);
            preset.addProperty("Corner Rounding", 10);
            var converted = HudBackgroundMigration.migrate(hud, preset, false);
            check(converted.get("Background Color").getAsInt() == 0x33AABBCC && converted.size() == 2
                    && converted.get("Corner Rounding").getAsInt() == 10 && !preset.has("Background Color"),
                    "gradient start, alpha and rounding survive without mutating the original");
            check(HudBackgroundMigration.migrate(hud, converted, false) == converted, "migration is idempotent");
            preset.addProperty("Background Color", 0x00010203);
            check(HudBackgroundMigration.migrate(hud, preset, false) == preset, "explicit ARGB always wins");
        } finally {
            hud.backgroundColor.setColor(before);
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
        float previousBlur = theme.blurRadius.getSerializedValue();
        try {
            ConfigManager manager = new ConfigManager(directory.toFile(), () -> List.of(theme));
            for (int version : List.of(1, 2)) {
                String name = "theme" + version;
                Path file = manager.getConfigFile(name).toPath();
                JsonObject data = value("theme", "Lunar Blue");
                data.addProperty("settingsVersion", version);
                float radius = version == 1 ? -12.5f : 42.25f;
                data.addProperty("blurRadius", radius);
                data.add("modules", new JsonObject());
                Files.writeString(file, data.toString());
                check(manager.loadConfig(name) && theme.menuTheme.isSelected("Blue"), "safe runtime theme v" + version);
                check(theme.blurRadius.getValue() == (version == 1 ? 0f : 32f) && Float.isFinite(theme.getMenuBlurRadius()),
                        "runtime blur remains within the slider range v" + version);
                manager.saveCurrentConfig();
                JsonObject saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                String expected = version == 1 ? "Blue" : "Lunar Blue";
                check(saved.get("theme").getAsString().equals(expected) && saved.getAsJsonObject("modules")
                        .getAsJsonObject(theme.getName()).getAsJsonObject("settings").get("Theme").getAsString().equals(expected),
                        "top-level and module theme agree after disk save v" + version);
                check(saved.get("blurRadius").getAsFloat() == radius && saved.getAsJsonObject("modules")
                        .getAsJsonObject(theme.getName()).getAsJsonObject("settings").get("Blur Radius").getAsFloat() == radius,
                        "both blur fields preserve the foreign number v" + version);
                theme.blurRadius.reset();
                manager.loadCurrentConfig();
                check(theme.blurRadius.getSerializedValue() == radius, "saved blur survives a second load v" + version);
                theme.blurRadius.setValue(theme.blurRadius.getValue());
                manager.saveCurrentConfig();
                check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("blurRadius").getAsFloat()
                        == theme.blurRadius.getValue(), "explicit boundary selection replaces the saved value v" + version);
            }
        } finally {
            theme.menuTheme.restoreSelection(before);
            theme.blurRadius.restoreValue(previousBlur);
        }
    }

    private static void guiScaleRoundTrip(Path directory) throws Exception {
        Theme theme = Theme.getInstance();
        MenuUiSettings menu = MenuUiSettings.getInstance();
        JsonObject previous = SettingSerializer.writeFlat(theme);
        try {
            ConfigManager manager = new ConfigManager(directory.toFile(), () -> List.of(theme));
            for (float raw : List.of(2.75f, .45f)) {
                String name = raw > 1 ? "large-scale" : "small-scale";
                Path file = manager.getConfigFile(name).toPath();
                JsonObject data = new JsonObject();
                SettingSerializer.markCurrent(data);
                data.addProperty("menuPanoramaSpeedScaleVersion", MenuPreferences.PANORAMA_SPEED_SCALE_VERSION);
                JsonObject modules = new JsonObject();
                data.add("modules", modules);
                if (raw > 1) {
                    data.addProperty("menuGuiScale", raw);
                } else {
                    JsonObject settings = new JsonObject();
                    settings.addProperty("GUI Scale", raw);
                    JsonObject module = new JsonObject();
                    module.add("settings", settings);
                    modules.add(theme.getName(), module);
                }
                Files.writeString(file, data.toString());
                float effective = raw > 1 ? MenuUiSettings.MAX_GUI_SCALE : MenuUiSettings.MIN_GUI_SCALE;
                check(manager.loadConfig(name) && theme.guiScale.getValue() == effective && menu.getGuiScale() == effective,
                        "menu and slider use the same bounded scale for " + raw);
                manager.saveCurrentConfig();
                checkScale(file, theme, raw);
                manager.loadCurrentConfig();
                check(theme.guiScale.getSerializedValue() == raw && menu.getGuiScale() == effective,
                        "synchronizing both scale copies retains " + raw);
                theme.guiScale.setValue(effective);
                manager.saveCurrentConfig();
                checkScale(file, theme, effective);
            }
            theme.beginGuiScaleAdjustment();
            theme.guiScale.setValue(1.2f);
            check(menu.getGuiScale() == MenuUiSettings.MIN_GUI_SCALE, "drag defers live menu scale");
            theme.endGuiScaleAdjustment();
            check(menu.getGuiScale() == 1.2f, "slider release commits the scale");
            theme.guiScale.reset();
            check(menu.getGuiScale() == MenuPreferences.DEFAULT_GUI_SCALE && !theme.guiScale.isModified(), "scale reset");
        } finally {
            theme.endGuiScaleAdjustment();
            SettingSerializer.CURRENT.prepareFlat(theme, previous).run();
        }
    }

    private static void checkScale(Path file, Theme theme, float expected) throws Exception {
        JsonObject saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        check(saved.get("menuGuiScale").getAsFloat() == expected && saved.getAsJsonObject("modules")
                .getAsJsonObject(theme.getName()).getAsJsonObject("settings").get("GUI Scale").getAsFloat() == expected,
                "both saved scale fields agree on " + expected);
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
