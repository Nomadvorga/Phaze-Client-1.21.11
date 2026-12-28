package vorga.phazeclient.core;

import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.api.system.localization.LocalizationManager;
import vorga.phazeclient.implement.config.SettingSerializer;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingComponents;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;

public final class BuiltinModulesChecks {
    public static void main(String[] args) throws Exception {
        // Fabric is not launched in HeadlessMinecraftChecks. Isolate modules that look up gameDir.
        var loader = FabricLoader.getInstance();
        var gameDir = loader.getClass().getDeclaredField("gameDir");
        gameDir.setAccessible(true);
        Object previous = gameDir.get(loader);
        gameDir.set(loader, Files.createTempDirectory(Path.of("build"), "builtin-checks-").toAbsolutePath());
        try {
            SharedConstants.createGameVersion();
            Bootstrap.initialize();
            ModuleProvider registry = new ModuleProvider();
            BuiltinModules.registerAll(registry);
            BuiltinModules.registerAll(registry);
            var names = new HashSet<String>();
            var schema = new TreeSet<String>();
            for (Module module : registry.getModules()) {
                if (module != registry.get(module.getClass()) || module != registry.get(module.getIdentifier())
                        || !names.add(module.getName())) throw new AssertionError(module.getIdentifier());
                var document = SettingSerializer.writeFlat(module);
                SettingSerializer.CURRENT.prepareFlat(module, document);
                collectKeys(schema, module.getName(), module.settings(), document);
                verifyControls(module.settings());
                verifyLanguages(module, document);
                for (var setting : module.settings()) verifyDefault(module, setting);
            }
            if (names.size() != 108) throw new AssertionError("Unexpected module count " + names.size());
            verifyKeys(schema);
            resetAfterFirstEdit();
            selectionChanges();
            System.out.println("Builtin registry, localization, setting defaults and serialization passed for " + names.size() + " modules");
        } finally {
            gameDir.set(loader, previous);
        }
    }

    private static void collectKeys(TreeSet<String> schema, String parent, List<Setting> settings, JsonObject document) {
        for (Setting setting : settings) {
            if (!setting.isSaveToConfig() || setting instanceof ButtonSetting) continue;
            String key = setting.getConfigId();
            // JSON Pointer escaping keeps a literal '/' distinct from a group boundary.
            String path = parent + "/" + key.replace("~", "~0").replace("/", "~1");
            Class<?> type = setting.getClass();
            // Palette and animation settings have anonymous UI overrides. Persist the wire type.
            while (type.getSuperclass() != Setting.class) type = type.getSuperclass();
            if (!document.has(key) || !schema.add(path + "\t" + type.getSimpleName())) {
                throw new AssertionError("Missing or duplicate persisted setting " + path);
            }
            if (setting instanceof GroupSetting group) {
                collectKeys(schema, path, group.getSubSettings(), document.getAsJsonObject(key));
            }
        }
    }

    private static void verifyKeys(TreeSet<String> schema) throws Exception {
        Path actual = Path.of("build", "builtin-settings.tsv");
        Files.write(actual, schema);
        var expected = new TreeSet<>(Files.readAllLines(Path.of("src/test/resources/builtin-settings.tsv")));
        if (!expected.equals(schema)) {
            var removed = new TreeSet<>(expected);
            removed.removeAll(schema);
            var added = new TreeSet<>(schema);
            added.removeAll(expected);
            throw new AssertionError("Persisted setting schema changed. Keep configId on label changes. "
                    + "Review migrations before updating the fixture from " + actual + ". Removed: " + removed + ", added: " + added);
        }
        System.out.println("Verified persisted setting paths and types: " + schema.size());
    }

    private static void verifyControls(List<Setting> settings) {
        var controls = new ArrayList<AbstractSettingComponent>();
        SettingComponents.addAll(settings, controls);
        if (controls.size() != settings.size()) throw new AssertionError("Missing or duplicate controls");
        for (int i = 0; i < controls.size(); i++) {
            var setting = settings.get(i);
            if (controls.get(i).getSetting() != setting) throw new AssertionError("Control order: " + setting.getConfigId());
            if (setting instanceof GroupSetting group) verifyControls(group.getSubSettings());
        }
    }

    private static void verifyLanguages(Module module, JsonObject profile) {
        var catalog = LocalizationManager.getInstance();
        String previous = catalog.getActive();
        try {
            for (String locale : List.of(LocalizationManager.RUSSIAN, LocalizationManager.ENGLISH)) {
                catalog.setActive(locale);
                String description = module.getDescriptionTranslationKey();
                if (!catalog.hasKey(description) || !catalog.get(description).equals(module.getDisplayDescription())) {
                    throw new AssertionError("Missing or unused module description " + description + " in " + locale);
                }
                verifyTranslations(catalog, module.getIdentifier(), module.settings());
                if (!profile.equals(SettingSerializer.writeFlat(module))) {
                    throw new AssertionError("Locale changed serialized settings in " + module.getIdentifier());
                }
            }
        } finally {
            catalog.setActive(previous);
        }
    }

    private static void verifyTranslations(LocalizationManager catalog, String parent, List<Setting> settings) {
        for (Setting setting : settings) {
            String path = parent + "/" + setting.getConfigId();
            String caption = setting.presentation().getCaptionKey();
            if (caption != null && (!catalog.hasKey(caption)
                    || !catalog.get(caption).equals(setting.presentation().localizedCaption()))) {
                throw new AssertionError("Missing or unused secondary caption for " + path + " in " + catalog.getActive());
            }
            String name = setting.getNameTranslationKey();
            if (name == null || !catalog.hasKey(name) || !catalog.get(name).equals(setting.getName()) || setting.getName().isBlank()) {
                throw new AssertionError("Missing or unused label for " + path + " in " + catalog.getActive());
            }
            if (!setting.getRawDescription().isEmpty()) {
                String hint = setting.getDescriptionTranslationKey();
                // Discord narrows the list of supported template variables at runtime.
                if (hint == null || !catalog.hasKey(hint) || setting.getDescription().isBlank()
                        || !setting.presentation().localizedDescription().equals(setting.getDescription())
                        || (!(setting instanceof DiscordTemplateSetting) && !catalog.get(hint).equals(setting.getDescription()))) {
                    throw new AssertionError("Missing or unused description for " + path + " in " + catalog.getActive());
                }
            }
            if (setting instanceof SelectSetting select && !select.hasDynamicValues()) {
                verifyOptions(catalog, path, setting, select.getList(), select.getListLocalized());
            } else if (setting instanceof MultiSelectSetting multi) {
                verifyOptions(catalog, path, setting, multi.getList(), multi.getListLocalized());
            }
            if (setting instanceof GroupSetting group) verifyTranslations(catalog, path, group.getSubSettings());
        }
    }

    private static void verifyOptions(LocalizationManager catalog, String path, Setting setting,
                                      List<String> values, List<String> captions) {
        if (captions.size() != values.size()) throw new AssertionError("Missing option in " + path);
        for (int i = 0; i < values.size(); i++) {
            String token = values.get(i);
            String key = setting.getOptionTranslationKey(token);
            // Keep format samples, symbols, exact outgoing messages and language names literal.
            if (key == null && !(Character.isDigit(token.charAt(0))
                    || List.of("X", "Y", "Z", "C", "GPU", "FPS", "gg", "GG", "Русский").contains(token))) {
                throw new AssertionError("Missing option label: " + path + "/" + token);
            }
            String caption = key == null ? token : catalog.get(key);
            if ((key != null && !catalog.hasKey(key)) || caption.isBlank() || !caption.equals(captions.get(i))) {
                throw new AssertionError("Invalid option label: " + path + "/" + token + " in " + catalog.getActive());
            }
        }
    }

    private static void verifyDefault(Module module, Setting setting) {
        if (!setting.isSaveToConfig()) return;
        boolean missing = switch (setting) {
            case BindSetting bind -> bind.getDefaultKey() == null;
            case BooleanSetting flag -> flag.getDefaultValue() == null;
            case GroupSetting group -> {
                for (var child : group.getSubSettings()) verifyDefault(module, child);
                yield group.getDefaultValue() == null;
            }
            case ValueSetting slider -> slider.getDefaultValue() == null;
            case SelectSetting choice -> choice.getDefaultSelected() == null;
            case MultiSelectSetting choices -> choices.getDefaultSelected() == null;
            case TextSetting text -> text.getDefaultText() == null;
            case ColorSetting color -> color.getDefaultColor() == null;
            default -> false;
        };
        if (missing) throw new AssertionError("Missing default in " + module.getIdentifier() + "/" + setting.getConfigId());
    }

    private static void selectionChanges() {
        var choices = new MultiSelectSetting("Options", "").value("A", "B");
        var palette = new MultiColorSetting("Palette", "").colors("First", "Second");
        palette.setSelectedColorIndex(1);
        new Module("fixture", ModuleCategory.OTHER).setup(choices, palette);
        int original = palette.getColor1().getColor();
        var changes = new ArrayList<Setting>();
        Setting.setGlobalChangeListener(changes::add);
        try {
            var selected = new ArrayList<>(List.of("B"));
            choices.setSelected(selected);
            selected.clear();
            choices.setSelected(List.of("B"));
            palette.setSelectedColorIndex(0);
            if (!changes.equals(List.of(choices, palette)) || !choices.isSelected("B") || !choices.isModified()
                    || !palette.isModified()) throw new AssertionError("One dirty notification per selection change");
            palette.getColor1().setColor(0x12345678);
            choices.reset();
            palette.reset();
            if (choices.isModified() || palette.isModified() || !choices.getSelected().isEmpty()
                    || palette.getSelectedColorIndex() != 1 || palette.getColor1().getColor() != original) {
                throw new AssertionError("Selection and color defaults must be restored");
            }
        } finally {
            Setting.setGlobalChangeListener(null);
        }
    }

    private static void resetAfterFirstEdit() {
        var key = new BindSetting("Key", "");
        int unbound = key.getKey();
        var explicit = new BindSetting("Explicit", "").setKey(341);
        var border = new BooleanSetting("Border", "");
        var group = new GroupSetting("Group", "").settings(key, explicit, border);
        new Module("fixture", ModuleCategory.OTHER).setup(group);
        try {
            group.settings(new BooleanSetting("Too late", ""));
            throw new AssertionError("Registered group accepted an unbound child");
        } catch (IllegalStateException expected) {
            if (group.getSubSettings().size() != 3) throw new AssertionError("Partial registration");
        }
        key.setKey(65);
        explicit.setKey(66);
        group.setValue(true);
        border.setValue(true);
        if (!group.isModified()) throw new AssertionError("First edits must be detected");
        group.reset();
        if (group.isModified() || group.isValue() || border.isValue() || key.getKey() != unbound || explicit.getKey() != 341) {
            throw new AssertionError("First profile leaked into defaults");
        }
    }
}
