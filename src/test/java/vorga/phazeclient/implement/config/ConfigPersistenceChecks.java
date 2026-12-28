package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.core.ShutdownSteps;
import vorga.phazeclient.implement.features.modules.feedback.LowHealthWarning;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.implement.features.modules.hud.TrapTimer;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.cosmetics.CosmeticsState.CosmeticType;
import vorga.phazeclient.implement.features.modules.integration.DiscordRpc;
import vorga.phazeclient.implement.features.modules.chat.Translator;
import vorga.phazeclient.implement.features.modules.graphics.ColorCorrection;
import vorga.phazeclient.implement.features.modules.integration.FTHelper;
import vorga.phazeclient.implement.features.modules.integration.HolyWorldHelper;
import vorga.phazeclient.implement.features.modules.input.AutoRespawn;
import vorga.phazeclient.implement.features.modules.world.ChunkBorders;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class ConfigPersistenceChecks {
    private static int checks;
    private static final String CONFIG_MANAGER = "vorga/phazeclient/implement/config/ConfigManager";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("build"), "config-persistence-checks-");
        Object loader = FabricLoader.getInstance();
        Field gameDirectory = loader.getClass().getDeclaredField("gameDir");
        gameDirectory.setAccessible(true);
        Object previousDirectory = gameDirectory.get(loader);
        gameDirectory.set(loader, root.toAbsolutePath());
        try {
            shapeAndImportedMarker(root.resolve("shape"));
            profileExtensions(root.resolve("extensions"));
            extensionRecovery(root.resolve("extension-recovery"));
            extensionSharing(root.resolve("extension-sharing"));
            migratedProfileFields(root.resolve("migrated-fields"));
            legacyNameSettings(root.resolve("legacy-names"));
            distinctIdsAndLiteralText(root.resolve("distinct"));
            exactProfileValues(root.resolve("numbers"));
            safeProfileOperations(root.resolve("operations"));
            clipboardLifecycle(root.resolve("clipboard"));
            backgroundOperations(root.resolve("background"));
            chatHistoryDuringSwitch(root.resolve("history"));
            discordTemplates(root.resolve("discord-templates"));
            portableSettings(root.resolve("portable"));
            colorCorrection(root.resolve("color-correction"));
            hudLayoutRestart(root.resolve("hud-layout"));
            hudScaleRestart(root.resolve("hud-scale"));
            loadAndImportIsolation(root.resolve("load"));
            debounceAndImmediateSave(root.resolve("debounce"));
            queuedAutoSave(root.resolve("queued"));
            metadataCache(root.resolve("metadata"));
            concurrentSaves(root.resolve("concurrent"));
            dirtyNotificationDuringSave(root.resolve("dirty"));
            backgroundLifecycle(root.resolve("background-lifecycle"));
            backgroundRecovery(root.resolve("background-recovery"));
            recoveryRetry(root.resolve("recovery-retry"));
            shutdownDuringRecovery(root.resolve("recovery-exit"));
            overlappingShutdown(root.resolve("overlapping-shutdown"));
            obsoleteCatalogReads(root.resolve("catalog-exit"));
            exitDuringProfileDrain();
            shutdownBarrier(root.resolve("shutdown"));
            failureRetry(root.resolve("retry"));
            backupRecovery(root.resolve("backup"));
            markerRollback(root.resolve("marker-rollback"));
            markerAfterProfileChanges(root.resolve("marker-changes"));
            stagedBackup(root.resolve("staged-backup"));
            concurrentCopyRollback(root.resolve("copy-rollback"));
            interruptedStages(root.resolve("interrupted-stages"));
            portableEnvelope(root.resolve("portable-envelope"));
            portableSize(root.resolve("portable-size"));
            interruptedSave(root.resolve("interrupted"));
            invalidProfileEnvelope(root.resolve("invalid-envelope"));
            newerProfileVersion(root.resolve("newer"));
            legacyProfileVersion(root.resolve("legacy-version"));
            profileNames(root.resolve("names"));
            lifecycleWiring();
        } finally {
            Setting.setGlobalChangeListener(null);
            Module.setGlobalStateChangeListener(null);
            gameDirectory.set(loader, previousDirectory);
        }
        System.out.println("Config persistence checks passed: " + checks + " (fixtures: " + root + ")");
    }

    private static void shapeAndImportedMarker(Path root) throws Exception {
        Fixture fixture = new Fixture();
        Theme settingsModule = Theme.getInstance();
        BooleanSetting wings = (BooleanSetting) settingsModule.get("Hide Wings");
        wings.setValue(true);
        settingsModule.hideAllOtherCosmetics.setValue(true);
        for (CosmeticType type : CosmeticType.values()) {
            check(settingsModule.hidesOtherCosmetic(type), "Master switch hides " + type);
        }
        check(!wings.isVisible(), "Master switch collapses individual controls");
        settingsModule.customLoadingScreen.setValue(false);
        ConfigManager manager = new ConfigManager(root.toFile(),
                () -> List.of(fixture.module, settingsModule, BossBarHud.getInstance(), ArmorHud.getInstance()));
        Path target = manager.getConfigFile("default").toPath();
        manager.saveCurrentConfig();
        JsonObject saved = read(target);
        check(saved.equals(decode(manager.exportCurrentToString())), "save and export share the exact JSON tree");
        check(saved.keySet().equals(Set.of("settingsVersion", "modules", "theme", "blurRadius", "menuPanoramaSpeed",
                "menuGuiFpsLimit", "menuGuiScale", "menuPanoramaPreset", "customMainMenuEnabled",
                "menuPanoramaSpeedScaleVersion")), "headless top-level shape retains every menu/theme field");
        JsonObject module = saved.getAsJsonObject("modules").getAsJsonObject("config_test");
        check(module.keySet().equals(Set.of("enabled", "key", "settings")), "module state/key/settings shape unchanged");
        JsonObject settings = module.getAsJsonObject("settings");
        check(settings.keySet().equals(Set.of("Boolean", "Value", "Text", "Bind", "Color", "Select",
                "MultiSelect", "MultiColor", "Group", "Item", "EmptyItem")), "every persisted setting type is retained; sections are omitted");
        check(saved.get("settingsVersion").getAsInt() == 2 && settings.get("Text").getAsString().equals("hello /world"), "text is stored literally in version 2");
        check(settings.get("MultiSelect").getAsString().equals("A,C"), "multi-select encoding retained");
        check(settings.getAsJsonObject("MultiColor").getAsJsonArray("colors").size() == 2
                && settings.getAsJsonObject("MultiColor").get("selectedColorIndex").getAsInt() == 1,
                "all palette colors and selected index retained");
        check(settings.getAsJsonObject("Group").getAsJsonObject("Nested").get("Child").getAsBoolean(),
                "nested groups serialize recursively");
        JsonObject savedSettingsModule = saved.getAsJsonObject("modules").getAsJsonObject("themes");
        check(!savedSettingsModule.getAsJsonObject("settings").get("Custom Loading Screen").getAsBoolean(),
                "Settings persists under the stable themes module ID");
        settingsModule.customLoadingScreen.setValue(true);
        wings.setValue(false);
        manager.loadCurrentConfig();
        settingsModule.hideAllOtherCosmetics.setValue(false);
        check(wings.isVisible(), "Individual controls reappear");
        for (CosmeticType type : CosmeticType.values()) {
            check(settingsModule.hidesOtherCosmetic(type) == (type == CosmeticType.WING), "Restored visibility for " + type);
        }
        check(!settingsModule.customLoadingScreen.isValue(), "custom loading setting restores from a config");
        JsonObject oldShape = read(target);
        JsonObject legacy = oldShape.getAsJsonObject("modules").getAsJsonObject("themes").getAsJsonObject("settings");
        legacy.remove("Hide All Other Cosmetics");
        legacy.addProperty("Render Other Player Cosmetics", false);
        oldShape.getAsJsonObject("modules").getAsJsonObject("themes")
                .getAsJsonObject("settings").remove("Custom Loading Screen");
        Files.writeString(target, oldShape.toString());
        settingsModule.customLoadingScreen.setValue(false);
        manager.loadCurrentConfig();
        check(settingsModule.customLoadingScreen.isValue(),
                "legacy themes configs without a loading-screen value use the enabled default");
        check(settingsModule.hideAllOtherCosmetics.isValue(), "Legacy disabled rendering migrates to hide all");
        settingsModule.hideAllOtherCosmetics.reset();
        wings.reset();
        check(settings.getAsJsonObject("Item").keySet().equals(Set.of("active", "enabled", "highlightColor",
                "itemId", "displayName", "matchName")) && !settings.get("EmptyItem").getAsBoolean(),
                "active and inactive item-picker formats retained");
        Set<String> hudFields = Set.of("hud_x_ratio", "hud_y_ratio", "hud_x", "hud_y", "hud_ref_w", "hud_ref_h", "hud_scale");
        for (Module hud : List.of(BossBarHud.getInstance(), ArmorHud.getInstance())) {
            check(saved.getAsJsonObject("modules").getAsJsonObject(hud.getName()).keySet().containsAll(hudFields),
                    "all HUD transform/reference fields retained for " + hud.getName());
        }
        check(saved.getAsJsonObject("modules").getAsJsonObject(BossBarHud.getInstance().getName()).has("hud_auto_position"),
                "Boss Bar automatic positioning is persisted");
        saved.addProperty("imported", true);
        Files.writeString(target, saved.toString());
        manager.loadCurrentConfig();
        manager.saveCurrentConfig();
        check(read(target).get("imported").getAsBoolean(), "autosave preserves destination's imported marker");
        check(!decode(manager.exportCurrentToString()).has("imported"), "portable snapshot does not inherit file-local imported marker");
        manager.saveConfig("local-copy");
        check(!read(manager.getConfigFile("local-copy").toPath()).has("imported"), "saving a fresh local copy does not inherit imported marker");
    }

    private static JsonObject withExtensions(JsonObject original, String owner) {
        JsonObject profile = original.deepCopy();
        JsonObject extra = JsonParser.parseString("""
                {"optional":null,"values":[1,false,{"note":"opaque"}]}
                """).getAsJsonObject();
        extra.addProperty("owner", owner);
        profile.add("extension", extra);
        JsonObject modules = profile.getAsJsonObject("modules");
        JsonObject unknown = new JsonObject();
        unknown.addProperty("enabled", true);
        unknown.addProperty("key", 45);
        unknown.add("settings", extra.deepCopy());
        modules.add("unregistered", unknown);
        JsonObject module = modules.getAsJsonObject("config_test");
        module.addProperty("customFlag", owner);
        JsonObject settings = module.getAsJsonObject("settings");
        settings.add("Unrecognized", extra.deepCopy());
        settings.getAsJsonObject("Group").getAsJsonObject("Nested").addProperty("Private", owner);
        settings.getAsJsonObject("Item").addProperty("extra", owner);
        settings.getAsJsonObject("MultiColor").addProperty("extra", owner);
        return profile;
    }

    private static void profileExtensions(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module), Runnable::run);
        manager.saveCurrentConfig();
        Path first = manager.getConfigFile("default").toPath();
        Path second = manager.getConfigFile("second").toPath();
        JsonObject clean = read(first);
        JsonObject initial = withExtensions(clean, "private-one");
        initial.addProperty("imported", true);
        Files.writeString(first, initial.toString());
        check(manager.loadConfig("default"), "supported documents with opaque fields still load");
        fixture.text.setText("first edit");
        manager.saveCurrentConfig();
        JsonObject firstEdit = initial.deepCopy();
        firstEdit.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .addProperty("Text", "first edit");
        check(read(first).equals(firstEdit) && read(JsonFiles.backup(first)).equals(initial),
                "first save updates known values and retains unknown modules, nested fields, arrays and explicit nulls");
        fixture.text.setText("second edit");
        manager.enableAutoSave();
        manager.requestAutoSave();
        manager.flushIfDirty();
        clean.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .addProperty("Text", "second edit");
        JsonObject latest = withExtensions(clean, "private-one");
        latest.addProperty("imported", true);
        check(read(first).equals(latest) && read(JsonFiles.backup(first)).equals(firstEdit),
                "second rotation through the autosave writer preserves extensions in both generations");
        check(decode(manager.exportCurrentToString()).equals(clean),
                "active share contains all portable settings and no opaque fields or imported marker");
        manager.saveConfig("second");
        check(read(second).equals(clean), "save as a new profile cannot inherit the source's private fields");
        JsonObject other = withExtensions(clean, "private-two");
        Files.writeString(second, other.toString());
        manager.saveConfig("second");
        check(read(second).equals(other) && read(first).equals(latest),
                "overwriting an existing destination retains only that destination's extensions");
        fixture.text.setText("switched away");
        check(manager.loadConfigAsync("second").join() && fixture.text.getText().equals("second edit")
                        && textOf(read(first)).equals("switched away") && read(first).get("extension").equals(latest.get("extension")),
                "switching preserves local extensions in the outgoing file without applying them to the target");
        ((ItemPickerSetting) fixture.module.get("Item")).reset();
        fixture.text.setText("other live edit");
        clean.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .addProperty("Text", "switched away");
        check(decode(manager.exportConfigToStringAsync("default").join()).equals(clean),
                "inactive share retains its own item and text, omits private extensions and never substitutes live values");
        String created = manager.createNewConfig();
        check(created != null && !read(manager.getConfigFile(created).toPath()).has("extension")
                        && read(second).get("extension").equals(other.get("extension"))
                        && !read(second).toString().contains("private-one"),
                "copy activation cannot transfer either profile's opaque data to the new file");
    }

    private static void extensionRecovery(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module), Runnable::run);
        manager.saveCurrentConfig();
        Path primary = manager.getConfigFile("default").toPath();
        Path backup = JsonFiles.backup(primary);
        JsonObject clean = read(primary);
        JsonObject good = withExtensions(clean, "backup-only");
        JsonObject invalid = withExtensions(clean, "invalid-primary");
        invalid.addProperty("blurRadius", "bad slider");
        invalid.addProperty("unrelated", "invalid-primary");
        Files.writeString(backup, good.toString());
        Files.writeString(primary, invalid.toString());
        check(manager.loadConfig("default"), "semantic failure in a structurally valid primary falls back to backup");
        fixture.text.setText("final edit");
        manager.beginShutdown();
        manager.saveOnShutdown();
        clean.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .addProperty("Text", "final edit");
        check(read(primary).equals(withExtensions(clean, "backup-only")) && read(backup).equals(good),
                "shutdown publishes only recovered extensions, preserving the verified backup and excluding the bad primary");
    }

    private static void extensionSharing(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        JsonObject clean = read(manager.getConfigFile("default").toPath());
        JsonObject local = withExtensions(clean, "private-data");
        local.getAsJsonObject("modules").add("translator", JsonParser.parseString("""
                {"enabled":true,"key":92,"settings":{"Apify Token":"private-token","Future Account":"private-id"}}
                """));
        local.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .getAsJsonObject("MultiColor").getAsJsonArray("colors").add("private-tail");
        Path path = manager.getConfigFile("external").toPath();
        Files.writeString(path, local.toString());
        fixture.text.setText("unrelated live value");
        String share = manager.exportConfigToString("external");
        check(decode(share).equals(clean) && read(path).equals(local) && fixture.text.getText().equals("unrelated live value"),
                "sharing a never-loaded file omits opaque data and unregistered account fields without editing either profile");
        check(manager.loadConfig("external"), "additional palette slots do not prevent opening the local file");
        ((MultiColorSetting) fixture.module.get("MultiColor")).getColor1().setColor(0xFF112233);
        manager.saveCurrentConfig();
        var colors = read(path).getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .getAsJsonObject("MultiColor").getAsJsonArray("colors");
        check(colors.size() == 3 && colors.get(0).getAsInt() == 0xFF112233 && colors.get(2).getAsString().equals("private-tail")
                        && !decode(manager.exportCurrentToString()).toString().contains("private-"),
                "editing a known color retains unknown palette slots locally and omits them from sharing");
        check("shared".equals(manager.importFromString(share, "shared"))
                        && !read(manager.getConfigFile("shared").toPath()).toString().contains("private-")
                        && textOf(clean).equals(fixture.text.getText()),
                "the shared profile receives the chosen portable values without private fields");
    }

    private static void migratedProfileFields(Path root) throws Exception {
        LowHealthWarning warning = LowHealthWarning.getInstance();
        JsonObject original = SettingSerializer.writeFlat(warning);
        try {
            ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(warning));
            Path path = manager.getConfigFile("default").toPath();
            Files.writeString(path, """
                    {"settingsVersion":1,"modules":{"low_health_warning":{"settings":{
                      "Intensity":0.5,"Color":-1,"Other":42}},"other":{"settings":{"Intensity":0.25}}}}
                    """);
            manager.loadCurrentConfig();
            int migrated = warning.color.getColor();
            manager.saveCurrentConfig();
            JsonObject saved = read(path).getAsJsonObject("modules");
            JsonObject known = saved.getAsJsonObject("low_health_warning").getAsJsonObject("settings");
            check(!known.has("Intensity") && known.get("Other").getAsInt() == 42
                            && saved.getAsJsonObject("other").getAsJsonObject("settings").get("Intensity").getAsDouble() == 0.25,
                    "only the migrated key of its registered owner is retired, even in a version-one profile");
            manager.loadCurrentConfig();
            check(migrated == 0x80FFFFFF && warning.color.getColor() == migrated,
                    "retaining extensions cannot apply legacy opacity twice");
        } finally {
            SettingSerializer.CURRENT.prepareFlat(warning, original).run();
        }
    }

    private static void legacyNameSettings(Path root) throws Exception {
        OfflineModule module = new OfflineModule();
        // The real control must stay owned by its singleton throughout this test.
        TextSetting builtin = FTHelper.getInstance().snezhokZamorozkaName;
        TextSetting text = new TextSetting(builtin.getConfigId(), builtin.getRawName(), builtin.getRawDescription())
                .setText(builtin.getDefaultText()).setLegacyDefault(builtin.getLegacyDefault());
        for (Module helper : List.of(FTHelper.getInstance(), HolyWorldHelper.getInstance())) {
            var names = helper.settings().stream().filter(TextSetting.class::isInstance).map(TextSetting.class::cast).toList();
            check(names.size() == (helper instanceof FTHelper ? 8 : 4) && names.stream().allMatch(name ->
                    name.isNameOverride() && Character.isUpperCase(name.getDefaultText().codePointAt(0))),
                    helper.getName() + " marks each capitalized name override");
        }
        ItemPickerSetting picker = new ItemPickerSetting("Freeze Snowball", "", 0xADD8E5);
        Field defaultId = ItemPickerSetting.class.getDeclaredField("defaultItemId");
        Field defaultMatch = ItemPickerSetting.class.getDeclaredField("defaultMatchName");
        defaultId.setAccessible(true);
        defaultMatch.setAccessible(true);
        defaultId.set(picker, "minecraft:snowball");
        defaultMatch.set(picker, "снежок заморозка");
        picker.setLegacyMatchName("снежок заморозки");
        picker.setSerializedState(true, "minecraft:snowball", "", "снежок заморозки");
        module.setup(text, picker);
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(module));
        manager.saveCurrentConfig();

        Path config = manager.getConfigFile("default").toPath();
        JsonObject saved = read(config);
        saved.remove("settingsVersion");
        JsonObject values = saved.getAsJsonObject("modules").getAsJsonObject(module.getName()).getAsJsonObject("settings");
        values.addProperty(text.getRawName(), "снежок%%заморозки");
        JsonObject item = values.getAsJsonObject(picker.getRawName());
        item.addProperty("matchName", "снежок заморозки");
        item.addProperty("enabled", false);
        item.addProperty("highlightColor", 0x123456);
        Files.writeString(config, saved.toString());

        manager.loadCurrentConfig();
        check(text.getText().equals("Снежок заморозка"), "legacy FT text default migrates when loading a config");
        check(picker.getMatchName().equals("снежок заморозка") && !picker.isEnabled()
                        && picker.getHighlightColor() == 0x123456,
                "legacy FT item-picker match migrates when loading a config");
        text.setText("temporary");
        picker.setSerializedState(true, "minecraft:stone", "", "temporary");
        SettingSerializer.forDocument(new JsonObject()).prepareFlat(module, values).run();
        check(text.getText().equals("Снежок заморозка"), "legacy FT text default migrates when loading a menu profile");
        check(picker.getMatchName().equals("снежок заморозка"), "legacy FT item-picker match migrates when loading a menu profile");
        String literal = "снежок заморозки";
        values.addProperty(text.getRawName(), literal);
        SettingSerializer.CURRENT.prepareFlat(module, values).run();
        check(literal.equals(text.getText()) && literal.equals(picker.getMatchName()),
                "current text and picker names matching a legacy default survive verbatim");
        values.addProperty(text.getRawName(), "Любое%%имя");
        item.addProperty("matchName", "Любое имя");
        SettingSerializer.forDocument(new JsonObject()).prepareFlat(module, values).run();
        check(text.getText().equals("Любое имя") && picker.getMatchName().equals("Любое имя"),
                "migration preserves user-customized FT names");
        picker.setSerializedState(true, "minecraft:stone", "", "снежок заморозки", true, 0);
        check(picker.getMatchName().equals("снежок заморозки"), "legacy name on another item is preserved");
        text.reset();
        picker.reset();
    }

    private static void distinctIdsAndLiteralText(Path root) throws Exception {
        AutoRespawn respawn = AutoRespawn.getInstance();
        ChunkBorders borders = ChunkBorders.getInstance();
        FTHelper helper = FTHelper.getInstance();
        String raw = "C++ / 100%% Hello++World";
        respawn.commandToggle.setValue(true);
        respawn.commandText.setText(raw);
        borders.gridThickness.setValue(2);
        borders.innerThickness.setValue(3);
        borders.outerThickness.setValue(4);
        helper.circleUseThemeColor.setValue(false);
        helper.boxUseThemeColor.setValue(true);
        List<Module> modules = List.of(respawn, borders, helper);
        ConfigManager manager = new ConfigManager(root.toFile(), () -> modules);
        manager.saveCurrentConfig();
        JsonObject saved = read(manager.getConfigFile("default").toPath());
        JsonObject all = saved.getAsJsonObject("modules");
        JsonObject command = all.getAsJsonObject(respawn.getName()).getAsJsonObject("settings");
        check(command.get("command_enabled").getAsBoolean() && raw.equals(command.get("command_text").getAsString()),
                "Command flag and text have distinct IDs and literal plus signs, percent signs and slashes");
        JsonObject ft = all.getAsJsonObject(helper.getName()).getAsJsonObject("settings");
        check(!ft.get("circle_theme_color").getAsBoolean() && ft.get("box_theme_color").getAsBoolean()
                        && ft.has("circle_color_preset") && ft.has("box_color_preset"),
                "FT circle and box theme settings use four independent IDs");
        for (Module module : modules) module.settings().forEach(Setting::reset);
        for (Module module : modules) {
            SettingSerializer.forDocument(saved).prepare(module,
                    all.getAsJsonObject(module.getName()).getAsJsonObject("settings")).run();
        }
        check(respawn.commandToggle.isValue() && respawn.commandText.getText().equals(raw), "literal command round trip");
        check(borders.gridThickness.getValue() == 2 && borders.innerThickness.getValue() == 3
                && borders.outerThickness.getValue() == 4, "all three line widths survive independently");
        JsonObject legacy = new JsonObject();
        legacy.addProperty("Command", "++home%%base");
        legacy.addProperty("Line Thickness", 3);
        respawn.commandToggle.reset();
        SettingSerializer.LEGACY.prepare(respawn, legacy).run();
        SettingSerializer.LEGACY.prepare(borders, legacy).run();
        check(!respawn.commandToggle.isValue() && respawn.commandText.getText().equals("/home base"),
                "a surviving legacy command string cannot accidentally enable command execution");
        check(borders.gridThickness.getValue() == 3 && borders.innerThickness.getValue() == 3
                        && borders.outerThickness.getValue() == 3, "legacy line width applies to all previously linked fields");
        legacy.addProperty("Command", true);
        SettingSerializer.LEGACY.prepare(respawn, legacy).run();
        check(respawn.commandToggle.isValue() && respawn.commandText.getText().equals("/home base"),
                "legacy boolean affects only the toggle");
        legacy.addProperty("Theme Color", false);
        legacy.addProperty("Color Preset", "Black");
        legacy.addProperty("circle_theme_color", true);
        legacy.addProperty("box_color_preset", "Blue");
        JsonObject original = legacy.deepCopy();
        SettingSerializer.LEGACY.prepare(helper, legacy).run();
        check(helper.circleUseThemeColor.isValue() && !helper.boxUseThemeColor.isValue()
                        && helper.circleColorPreset.isSelected("Black") && helper.boxColorPreset.isSelected("Blue"),
                "legacy FT keys populate missing fields while explicit per-shape IDs win");
        check(original.equals(legacy), "migration leaves the input reusable");
        legacy.addProperty("Theme Color", "true");
        SettingSerializer.LEGACY.prepare(helper, legacy).run();
        check(!helper.boxUseThemeColor.isValue(), "legacy FT aliases accept only actual boolean primitives");
        for (Module module : modules) module.settings().forEach(Setting::reset);

        OfflineModule source = new OfflineModule();
        TextSetting before = new TextSetting("same_id", "Original label", "").setText(raw);
        source.setup(new GroupSetting("Group", "Old group", "").settings(before));
        OfflineModule destination = new OfflineModule();
        TextSetting after = new TextSetting("same_id", "Different label", "").setText("initial");
        destination.setup(new GroupSetting("Group", "New group", "").settings(after));
        JsonObject clipboard = SettingSerializer.writeFlat(source);
        SettingSerializer.CURRENT.prepareFlat(destination, clipboard).run();
        check(raw.equals(after.getText()), "a nested flat setting survives label changes and a clipboard round trip");
        check(destination.get("Group") == destination.get("New group") && destination.get("Group") != null,
                "lookup by immutable ID coexists with the historical label lookup");
        JsonObject labelOnly = new JsonObject();
        JsonObject nested = new JsonObject();
        nested.addProperty("Different label", "unrelated field");
        labelOnly.add("Group", nested);
        SettingSerializer.LEGACY.prepare(destination, labelOnly).run();
        check(raw.equals(after.getText()), "a renamed UI label never becomes a migration rule by accident");

        Module renamed = new Module("auto_respawn", ModuleCategory.OTHER);
        var renamedCommand = new TextSetting("command_text", "Changed caption", "").setText("initial");
        renamed.setup(renamedCommand);
        legacy.addProperty("Command", "++spawn%%hub");
        SettingSerializer.CURRENT.prepare(renamed, legacy).run();
        check(renamedCommand.getText().equals("initial"), "legacy collisions are ignored in current files");
        SettingSerializer.LEGACY.prepare(renamed, legacy).run();
        check(renamedCommand.getText().equals("/spawn hub"), "old Command is independent of the current UI label");
        OfflineModule unrelated = new OfflineModule();
        var unrelatedControl = new TextSetting("command_text", "Command", "").setText("initial");
        unrelated.setup(unrelatedControl);
        SettingSerializer.LEGACY.prepare(unrelated, legacy).run();
        check(unrelatedControl.getText().equals("initial"), "aliases cannot leak to another module sharing the label and ID");

        Module animations = new Module("animations", ModuleCategory.OTHER);
        var movement = new BooleanSetting("Message Animation", "Enabled", "");
        var speed = new ValueSetting("Message Animation Speed", "Speed", "").setValue(2F);
        animations.setup(movement, speed);
        JsonObject oldNames = new JsonObject();
        oldNames.addProperty("Chat Smooth Scroll", true);
        oldNames.addProperty("Chat Scroll Speed", 9);
        for (SettingSerializer format : SettingSerializer.values()) {
            format.prepare(animations, oldNames).run();
            check(movement.isValue() && speed.getValue() == 9F, "historical chat aliases in " + format);
            movement.reset();
            speed.reset();
        }

        OfflineModule duplicate = new OfflineModule();
        var repeated = new TextSetting("Collision", "");
        var flag = new BooleanSetting("Collision", "");
        try {
            duplicate.setup(flag, repeated);
            throw new AssertionError("duplicate IDs must fail registration");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("Collision") && duplicate.settings().isEmpty()
                    && flag.getModuleContext() == null && repeated.getModuleContext() == null,
                    "a duplicate is rejected before any registration or default capture");
        }
        repeated.setSaveToConfig(false);
        duplicate.setup(flag, repeated);
        repeated.setSaveToConfig(true);
        try {
            SettingSerializer.writeFlat(duplicate);
            throw new AssertionError("duplicate IDs must fail serialization");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("Collision"), "a conflicting key is reported instead of overwriting data");
        }
    }

    private static void exactProfileValues(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.enableAutoSave();
        manager.saveCurrentConfig();
        Path primary = manager.getConfigFile("default").toPath();
        Path other = manager.getConfigFile("other").toPath();
        String original = Files.readString(primary);
        fixture.text.setText("still editing");
        manager.markDirty();
        long dirty = dirtyAt(manager);
        for (String input : List.of("settingsVersion=2.7", "settingsVersion=4294967298", "settingsVersion=[2]",
                "menuGuiFpsLimit=60.1", "screen_w=2147483648", "menuPanoramaSpeed=[1]", "menuGuiScale=[1]",
                "modules.config_test.key=-2147483649", "modules.config_test.enabled=[true]",
                "modules.config_test.settings.Bind=4294967361", "modules.config_test.settings.Value=[4]",
                "modules.config_test.settings.Text=[123]", "modules.config_test.settings.Color=4294967296",
                "modules.config_test.settings.Item.highlightColor=0.5", "modules.config_test.settings.MultiColor.selectedColorIndex=2")) {
            String[] parts = input.split("=", 2);
            String[] path = parts[0].split("\\.");
            JsonObject modified = read(primary);
            JsonObject parent = modified;
            for (int i = 0; i < path.length - 1; i++) parent = parent.getAsJsonObject(path[i]);
            parent.add(path[path.length - 1], JsonParser.parseString(parts[1]));
            Files.writeString(other, modified.toString());
            check(!manager.loadConfig("other") && manager.exportConfigToString("other") == null
                            && fixture.text.getText().equals("still editing") && dirtyAt(manager) == dirty
                            && manager.getCurrentConfigName().equals("default") && Files.readString(primary).equals(original),
                    "malformed input must be rejected before saving or applying live edits: " + input);
        }
        JsonObject flat = SettingSerializer.writeFlat(fixture.module);
        flat.addProperty("Text", "do not apply");
        flat.addProperty("bind", 65.5);
        try {
            SettingSerializer.CURRENT.prepareFlat(fixture.module, flat).run();
            throw new AssertionError("fractional clipboard bind accepted");
        } catch (IllegalArgumentException expected) {
            check(fixture.text.getText().equals("still editing"), "flat changes are validated together");
        }
        flat.addProperty("bind", "65.0");
        flat.addProperty("Color", 4294967295L);
        SettingSerializer.CURRENT.prepareFlat(fixture.module, flat).run();
        check(fixture.module.getKey() == 65 && ((ColorSetting) fixture.module.get("Color")).getColor() == -1,
                "integral numeric strings and unsigned ARGB are portable");
        JsonObject hud = new JsonObject();
        hud.addProperty("hud_ref_w", 1920.1);
        hud.addProperty("hud_ref_h", 1080);
        try {
            HudConfig.prepare(ArmorHud.getInstance(), hud, -1, -1);
            throw new AssertionError("fractional HUD reference width accepted");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("integer"), "HUD dimensions use the same rules");
        }
    }

    private static void safeProfileOperations(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.enableAutoSave();
        manager.saveCurrentConfig();
        Path primary = manager.getConfigFile("default").toPath();
        Path selected = manager.getConfigFile("pvp").toPath();
        fixture.text.setText("inactive");
        manager.saveConfig("pvp");
        JsonObject other = read(selected);
        other.addProperty("imported", true);
        Files.writeString(selected, other.toString());
        fixture.text.setText("unsaved");
        manager.markDirty();
        check(manager.loadConfig("default") && fixture.text.getText().equals("unsaved") && dirtyAt(manager) != 0,
                "re-selecting the active card while autosave is pending keeps the user's edits");
        check(!manager.renameConfig("default", "invalid?name") && !manager.loadConfig("invalid*name"),
                "invalid profile names are rejected before filesystem access");
        JsonObject exported = decode(manager.exportConfigToString("pvp"));
        check(!exported.has("imported") && read(selected).get("imported").getAsBoolean(),
                "sharing an inactive profile strips only the portable marker");
        check(textOf(exported).equals("inactive") && textOf(decode(manager.exportConfigToString("default"))).equals("unsaved"),
                "each card exports its own contents, including unsaved active edits");
        check(manager.exportConfigToString("missing") == null && !manager.loadConfig("missing"),
                "a missing profile neither exports the current config nor changes the selection");
        Path portableBackup = JsonFiles.backup(selected);
        Files.writeString(portableBackup, other.toString());
        Files.writeString(selected, "{");
        check(textOf(decode(manager.exportConfigToString("pvp"))).equals("inactive")
                        && Files.readString(selected).equals("{") && read(portableBackup).equals(other),
                "sharing falls back to a valid backup without publishing it or changing either generation");
        Files.writeString(selected, other.toString());
        JsonObject futureBackup = other.deepCopy();
        futureBackup.addProperty("settingsVersion", Integer.MAX_VALUE);
        Files.writeString(portableBackup, futureBackup.toString());
        check(manager.exportConfigToString("pvp") == null && read(selected).equals(other),
                "sharing cannot silently publish an old copy when a newer client owns the backup");
        Files.delete(portableBackup);
        JsonObject malformed = other.deepCopy();
        malformed.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings")
                .addProperty("Value", "bad slider");
        Files.writeString(selected, malformed.toString());
        check(!manager.loadConfig("pvp") && manager.exportConfigToString("pvp") == null
                        && fixture.text.getText().equals("unsaved") && dirtyAt(manager) != 0
                        && manager.getCurrentConfigName().equals("default") && textOf(read(primary)).equals("hello /world"),
                "invalid incoming settings abort before flushing defaults or resetting live data");
        Files.writeString(selected, other.toString());
        Path blocked = Files.createDirectory(primary.resolveSibling("default.Phaze.tmp"));
        String portable = manager.exportConfigToString("pvp");
        check(!manager.loadConfig("pvp") && manager.importFromString(portable, "failed") == null
                        && !manager.configExists("failed") && manager.createNewConfig() == null
                        && !manager.configExists("new-config1") && fixture.text.getText().equals("unsaved")
                        && manager.getCurrentConfigName().equals("default") && dirtyAt(manager) != 0,
                "failed outgoing write blocks switching, creating and importing without losing pending edits");
        Files.delete(blocked);
        manager.flushNow();
        Path marker = root.resolve("Phaze/files/current_config.json");
        Path markerBlock = Files.createDirectory(marker.resolveSibling("current_config.json.tmp"));
        check(!manager.renameConfig("default", "newname") && !manager.configExists("newname")
                        && Files.isRegularFile(primary) && Files.isRegularFile(JsonFiles.backup(primary)),
                "failed metadata publication rolls back both files of an active rename");
        check(!manager.loadConfig("pvp") && manager.importFromString(portable, "cancelled") == null
                        && !manager.configExists("cancelled") && fixture.text.getText().equals("unsaved")
                        && manager.getCurrentConfigName().equals("default"), "failed metadata cannot leave a half-imported profile");
        Files.delete(markerBlock);
        check(!manager.renameConfig("default", "pvp") && !manager.renameConfig("missing", "other"),
                "rename cannot overwrite another file or report success for a missing source");
        check(manager.renameConfig("default", "renamed") && manager.getCurrentConfigName().equals("renamed")
                && read(marker).get("current_config").getAsString().equals("renamed")
                && Files.isRegularFile(JsonFiles.backup(manager.getConfigFile("renamed").toPath()))
                && Files.notExists(JsonFiles.backup(primary)), "active rename moves backup and persists new selection");
        fixture.text.setText("after rename");
        manager.flushNow();
        check(Files.notExists(primary) && textOf(read(manager.getConfigFile("renamed").toPath())).equals("after rename"),
                "autosave never recreates an old profile name");
        Files.writeString(marker, "{bad");
        ConfigManager afterRename = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        check(afterRename.getCurrentConfigName().equals("renamed"), "marker backup follows the renamed profile");
        Files.writeString(JsonFiles.backup(selected), other.toString());
        Files.writeString(selected, malformed.toString());
        check(manager.loadConfig("pvp") && fixture.text.getText().equals("inactive"),
                "a semantically invalid primary can recover its valid backup");
        manager.saveCurrentConfig();
        check(read(JsonFiles.backup(selected)).equals(other), "a failed validation cannot poison the backup on the next save");
        Files.writeString(JsonFiles.backup(selected), "{damaged-backup");
        Files.writeString(selected, "{bad");
        Path reserved = manager.getConfigFile("recovered-1").toPath();
        Files.writeString(JsonFiles.backup(reserved), "{reserved");
        ConfigManager restarted = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        restarted.loadCurrentConfig();
        restarted.enableAutoSave();
        String recovery = restarted.getRecoveryProfile();
        check("recovered-2".equals(recovery) && recovery.equals(restarted.getCurrentConfigName())
                        && "pvp".equals(restarted.getFailedProfile()) && Files.notExists(reserved),
                "startup creates a separate writable recovery profile without using a reserved name");
        fixture.text.setText("after recovery");
        restarted.flushNow();
        check(restarted.loadConfig("renamed") && restarted.loadConfig(recovery)
                        && fixture.text.getText().equals("after recovery"), "recovered edits survive switching away and back");
        restarted.saveOnShutdown();
        fixture.text.setText("temporary");
        ConfigManager reopened = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        reopened.loadCurrentConfig();
        check(reopened.getCurrentConfigName().equals(recovery) && fixture.text.getText().equals("after recovery")
                        && Files.readString(selected).equals("{bad") && Files.readString(JsonFiles.backup(selected)).equals("{damaged-backup"),
                "after restart, recovery edits persist and both failed files are left for manual repair");
    }

    private static void clipboardLifecycle(Path root) throws Exception {
        class ClipboardModule extends Module {
            int transitions;
            boolean locked;
            final BooleanSetting first = new BooleanSetting("first", "").setValue(false);
            final BooleanSetting second = new BooleanSetting("second", "").setValue(false)
                    .onChange(value -> { if (value) throw new IllegalStateException("mock callback"); });

            ClipboardModule() {
                super("clipboard", ModuleCategory.OTHER);
                setup(first, second);
            }

            @Override public boolean isServerLocked() { return locked; }
            @Override public void setState(boolean enabled) {
                boolean previous = state;
                super.setState(enabled);
                if (previous != state) transitions++;
            }
        }
        ClipboardModule module = new ClipboardModule();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(module), Runnable::run);
        manager.enableAutoSave();
        AtomicInteger notifications = new AtomicInteger();
        Module.setGlobalStateChangeListener(changed -> {
            notifications.incrementAndGet();
            manager.requestAutoSave();
        });
        try {
            JsonObject paste = SettingSerializer.writeFlat(module);
            paste.addProperty("enabled", true);
            SettingSerializer.CURRENT.preparePaste(module, paste).run();
            manager.flushIfDirty();
            check(module.transitions == 1 && notifications.get() == 1 && read(manager.getConfigFile("default").toPath())
                    .getAsJsonObject("modules").getAsJsonObject("clipboard").get("enabled").getAsBoolean(),
                    "pasting only enabled uses the normal module lifecycle and schedules the next tick save");
            SettingSerializer.CURRENT.preparePaste(module, paste).run();
            check(module.transitions == 1 && notifications.get() == 1, "an identical paste has no side effects");
            paste.addProperty("enabled", false);
            paste.addProperty("bind", 61);
            SettingSerializer.CURRENT.preparePaste(module, paste).run();
            check(module.transitions == 2 && module.getKey() == 61 && notifications.get() == 2,
                    "one paste of state and key publishes one final notification");
            paste.addProperty("first", true);
            paste.addProperty("second", true);
            paste.addProperty("enabled", true);
            try {
                SettingSerializer.CURRENT.preparePaste(module, paste).run();
                throw new AssertionError("failed clipboard callback accepted");
            } catch (IllegalStateException expected) {
                check(!module.first.isValue() && !module.second.isValue() && !module.isState()
                                && notifications.get() == 2, "callback failure rolls back earlier values and discards state updates");
            }
            module.locked = true;
            paste.remove("first");
            paste.remove("second");
            SettingSerializer.CURRENT.preparePaste(module, paste).run();
            check(module.isState() && !module.isEnabled() && module.transitions == 2 && notifications.get() == 3,
                    "locked modules retain the requested state without activating against server rules");
        } finally {
            Module.setGlobalStateChangeListener(null);
        }
    }

    private static void backgroundOperations(Path root) throws Exception {
        Fixture fixture = new Fixture();
        Thread client = Thread.currentThread();
        try (ExecutorService writer = Executors.newSingleThreadExecutor()) {
            class ControlledIO {
                final ArrayDeque<Runnable> disk = new ArrayDeque<>();
                final ArrayDeque<Runnable> ui = new ArrayDeque<>();

                void step() throws Exception {
                    writer.submit(disk.removeFirst()).get(5, TimeUnit.SECONDS);
                    if (!ui.isEmpty()) ui.removeFirst().run();
                }

                void finish() throws Exception {
                    for (int i = 0; i < 12 && !disk.isEmpty(); i++) step();
                    check(disk.isEmpty() && ui.isEmpty(), "bounded profile work finishes without another game tick");
                }
            }
            ControlledIO queue = new ControlledIO();
            ConfigManager manager = new ConfigManager(root.toFile(), () -> {
                check(Thread.currentThread() == client, "live modules must only be inspected on the client");
                return List.of(fixture.module);
            }, queue.disk::add, vorga.phazeclient.core.Main.menuPreferences(), queue.ui::add);
            manager.enableAutoSave();
            manager.saveCurrentConfig();
            fixture.text.setText("target");
            manager.saveConfig("other");
            fixture.text.setText("active");
            manager.requestAutoSave();
            manager.flushIfDirty();
            var loading = manager.loadConfigAsync("other");
            check(!loading.isDone() && queue.disk.size() == 1 && manager.isProfileBusy()
                    && !manager.renameConfigAsync("default", "busy").join(), "a busy writer does not block the UI or allow overlapping actions");
            queue.step(); // autosave
            queue.step(); // read and prepare the selected card
            fixture.text.setText("during write");
            manager.markDirty();
            queue.finish();
            Path marker = root.resolve("Phaze/files/current_config.json");
            check(!loading.join() && fixture.text.getText().equals("during write") && dirtyAt(manager) != 0
                    && read(marker).get("current_config").getAsString().equals("default"),
                    "a stale switch restores its marker and never discards edits made during publication");
            var again = manager.loadConfigAsync("other");
            queue.finish();
            check(again.join() && fixture.text.getText().equals("target")
                    && textOf(read(manager.getConfigFile("default").toPath())).equals("during write"),
                    "switch persists the newest state before applying the selected card");
            var export = manager.exportConfigToStringAsync("default");
            queue.finish();
            check(textOf(decode(export.join())).equals("during write"), "background export uses the inactive card");
            var imported = manager.importFromStringAsync(export.join(), "shared");
            queue.finish();
            check("shared".equals(imported.join()) && fixture.text.getText().equals("during write"),
                    "background import applies its validated snapshot on the client");
            var renamed = manager.renameConfigAsync("shared", "renamed");
            fixture.text.setText("pending rename");
            manager.requestAutoSave();
            manager.flushIfDirty();
            queue.finish();
            manager.flushIfDirty();
            queue.finish();
            check(renamed.join() && !manager.configExists("shared")
                    && textOf(read(manager.getConfigFile("renamed").toPath())).equals("pending rename"),
                    "an edit during rename is published under the new name");
            check(manager.catalog().names().isEmpty(), "the first menu frame never waits for directory metadata");
            queue.finish();
            check(manager.isConfigNameCached("renamed") && manager.catalog().metadata().get("renamed").imported(),
                    "the immutable card snapshot includes names and source badges");
            var created = manager.createNewConfigAsync();
            queue.finish();
            var deleted = manager.deleteConfigAsync(created.join());
            queue.finish();
            check(deleted.join() && !manager.configExists(created.join()) && manager.getCurrentConfigName().equals("default"),
                    "deleting an active copy selects a valid fallback before removing the former card");
            var cancelled = manager.loadConfigAsync("other");
            queue.step();
            check(cancelled.cancel(false), "a closing screen may abandon the switch result during publication");
            queue.finish();
            check(!manager.isProfileBusy() && manager.getCurrentConfigName().equals("other")
                            && read(marker).get("current_config").getAsString().equals("other")
                            && fixture.text.getText().equals("target"),
                    "cancelling a UI callback cannot skip the transaction or leave the manager locked");
            var back = manager.loadConfigAsync("default");
            queue.finish();
            check(back.join(), "another switch is accepted after cancellation");
            var last = manager.renameConfigAsync("default", "last");
            writer.submit(queue.disk.removeFirst()).get(5, TimeUnit.SECONDS);
            manager.finishPendingOnExit();
            check(!last.isDone() && !queue.ui.isEmpty(), "the emergency barrier does not run owner callbacks");
            manager.saveOnShutdown();
            queue.ui.removeFirst().run();
            check(last.join() && !manager.configExists("default") && manager.configExists("last")
                    && read(marker).get("current_config").getAsString().equals("last"),
                    "normal shutdown drains completed writes without waiting on its own client queue");
        }
    }

    private static void chatHistoryDuringSwitch(Path root) throws Exception {
        class History extends Module {
            final BooleanSetting extended = new BooleanSetting("Longer Chat History", "").setValue(false);
            final ValueSetting limit = new ValueSetting("History Limit", "").range(200, 32767).setValue(1000);
            final BooleanSetting reject = new BooleanSetting("Reject", "").setValue(false);
            int lines = 350;
            int trims;
            int transitions;
            final Runnable trim = () -> {
                trims++;
                lines = Math.min(lines, state && extended.isValue() ? limit.getInt() : 100);
            };

            History() {
                super("chat_helper", ModuleCategory.OTHER);
                setup(extended, limit, reject);
                state = true;
                extended.setValue(true);
                extended.onChange(value -> ConfigEffects.afterApply(trim));
                limit.onChange(value -> ConfigEffects.afterApply(trim));
                reject.onChange(value -> {
                    if (value) throw new IllegalStateException("Simulated failure after setting chat limit");
                });
            }

            @Override public void restoreState(boolean enabled) {
                state = enabled;
                transitions++;
                ConfigEffects.afterApply(trim);
            }
        }
        History history = new History();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(history));
        manager.saveCurrentConfig();
        check(manager.createNewConfig() != null && history.lines == 350 && history.trims == 0 && history.transitions == 0,
                "copying the active profile does not even reapply its settings");
        check(manager.loadConfig("default") && history.lines == 350 && history.trims == 1 && history.transitions == 0,
                "identical profiles never expose the intermediate 100-line cap or toggle the module");
        JsonObject config = read(manager.getConfigFile("default").toPath());
        JsonObject settings = config.getAsJsonObject("modules").getAsJsonObject("chat_helper").getAsJsonObject("settings");
        settings.addProperty("History Limit", 200);
        settings.addProperty("Reject", true);
        Files.writeString(manager.getConfigFile("reject").toPath(), config.toString());
        check(!manager.loadConfig("reject") && history.lines == 350 && history.trims == 1 && history.limit.getInt() == 1000,
                "a failed switch restores settings without any destructive history callback");
        settings.addProperty("Reject", false);
        Files.writeString(manager.getConfigFile("shorter").toPath(), config.toString());
        check(manager.loadConfig("shorter") && history.lines == 200 && history.trims == 2,
                "the committed shorter limit is applied once");
        history.extended.setValue(false);
        check(history.lines == 100 && history.trims == 3, "direct setting changes still take effect immediately");
        var chat = bytecode("vorga/phazeclient/implement/features/modules/chat/ChatHelper");
        check(chat.methods.stream().flatMap(m -> calls(m.instructions.toArray()).stream()).anyMatch(call ->
                        call.owner.equals("vorga/phazeclient/implement/config/ConfigEffects") && call.name.equals("afterApply")),
                "ChatHelper routes history updates through the transaction used by the behavioral probe");
    }

    private static String textOf(JsonObject document) {
        return document.getAsJsonObject("modules").getAsJsonObject("config_test").getAsJsonObject("settings").get("Text").getAsString();
    }

    private static void hudScaleRestart(Path root) throws Exception {
        var doll = PaperDoll.getInstance();
        var timer = TrapTimer.getInstance();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(doll, timer));
        try {
            manager.saveCurrentConfig();
            Path path = manager.getConfigFile("default").toPath();
            JsonObject file = read(path);
            JsonObject modules = file.getAsJsonObject("modules");
            // A real pre-removal profile can carry obsolete rates even when the module was disabled.
            JsonObject retired = JsonParser.parseString("""
                    {"enabled":false,"key":-1,"settings":{"Refresh Rate":30,"Blur Background FPS":180}}
                    """).getAsJsonObject();
            modules.add("hudoptimizer", retired);
            for (float requested : new float[]{0.25F, 0.5F, 0.75F, 1, 3, 4}) {
                retired.addProperty("enabled", requested >= 1);
                for (var panel : List.of(doll, timer)) {
                    modules.getAsJsonObject(panel.getName()).addProperty("hud_scale", requested);
                    panel.setHudScale(2);
                }
                Files.writeString(path, file.toString());
                manager.loadCurrentConfig();
                float expected = Math.clamp(requested, .5F, 3F);
                check(doll.getHudScale() == expected && timer.getHudScale() == expected,
                        "Paper Doll and Trap Timer restore the same bounded scale for " + requested);
                manager.saveCurrentConfig();
                JsonObject saved = read(path).getAsJsonObject("modules");
                check(saved.keySet().equals(Set.of(doll.getName(), timer.getName())),
                        "saving a pre-removal profile keeps only registered panels");
                for (var panel : List.of(doll, timer))
                    check(saved.getAsJsonObject(panel.getName()).get("hud_scale").getAsFloat() == expected,
                            "normalized scale survives a save for " + panel.getName());
            }
        } finally {
            doll.resetHudTransform();
            timer.resetHudTransform();
        }
    }

    private static void hudLayoutRestart(Path root) throws Exception {
        var rect = BossBarHud.getInstance();
        var armor = ArmorHud.getInstance();
        rect.setHudPosition(600, 400, 800, 600);
        rect.setHudLayoutSize(200, 200);
        rect.setHudScale(1.5F);
        armor.setHudPosition(350, 200, 800, 600);
        armor.setHudLayoutSize(100, 200);
        armor.setHudScale(1.25F);
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(rect, armor));
        manager.saveCurrentConfig();
        JsonObject saved = read(manager.getConfigFile("default").toPath()).getAsJsonObject("modules");
        check(saved.getAsJsonObject(rect.getName()).get("hud_layout_w").getAsFloat() == 200,
                "widget extent is persisted alongside its reference screen");
        rect.resetHudTransform(); armor.resetHudTransform();
        manager.loadCurrentConfig();
        check(rect.getHudX() == 600 && rect.getHudY() == 400 && rect.getHudRefWidth() == 800
                && rect.getHudLayoutWidth() == 200 && rect.getHudScale() == 1.5F,
                "rectangle restart restores pixels/reference/extent atomically, ignoring fallback ratios");
        check(armor.getHudX() == 350 && armor.getHudY() == 200 && armor.getHudRefWidth() == 800
                && armor.getHudLayoutHeight() == 200 && armor.getHudScale() == 1.25F,
                "armor restart restores its complete screen-space layout");
        for (float fraction : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
            float oldX = fraction * 600;
            float fullscreenX = vorga.phazeclient.api.system.hud.HudPositionMath.rescale(oldX, 800, 1920, 200);
            check(Math.abs(fullscreenX - fraction * 1720) < 0.001F,
                    "small-window restart preserves left/center/right fraction of available screen");
            float restoredX = vorga.phazeclient.api.system.hud.HudPositionMath.rescale(fullscreenX, 1920, 800, 200);
            check(Math.abs(restoredX - oldX) < 0.001F, "fullscreen/windowed round trip preserves layout");
        }
        check(vorga.phazeclient.api.system.hud.HudPositionMath.rescale(400, 600, 1080, 200) == 880,
                "bottom anchored HUD remains bottom anchored after restart");
        check(vorga.phazeclient.api.system.hud.HudPositionMath.rescale(300, 400, 640, 100) == 540,
                "player-model GUI coordinate space remains independent of pixel-space HUDs");
        for (Class<?> type : List.of(vorga.phazeclient.implement.features.modules.hud.RectHudModule.class, ArmorHud.class)) {
            type = type.getMethod("setHudScale", float.class).getDeclaringClass();
            ClassNode node = new ClassNode();
            try (InputStream stream = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
                new ClassReader(stream).accept(node, 0);
            }
            var setter = node.methods.stream().filter(m -> m.name.equals("setHudScale")).findFirst().orElseThrow();
            for (AbstractInsnNode instruction : setter.instructions) {
                check(!(instruction instanceof MethodInsnNode call && call.name.equals("markResolvedForCurrentScreen")),
                        "restoring/clamping scale cannot overwrite the saved position reference");
            }
        }
    }

    private static void loadAndImportIsolation(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.enableAutoSave();
        Setting.setGlobalChangeListener(setting -> manager.markDirty());
        Module.setGlobalStateChangeListener(module -> manager.flushNow());
        manager.saveCurrentConfig();
        JsonObject original = read(manager.getConfigFile("default").toPath());
        fixture.text.setText("unsaved temporary value");
        fixture.bool.setValue(false);
        manager.loadCurrentConfig();
        check(decode(manager.exportCurrentToString()).equals(original),
                "every setting type round-trips through reset, load and the shared serializer");
        JsonObject incoming = new JsonObject();
        JsonObject modules = new JsonObject();
        JsonObject module = new JsonObject();
        JsonObject settings = new JsonObject();
        settings.addProperty("Text", "incoming%%text");
        module.add("settings", settings);
        module.addProperty("key", 91);
        modules.add("config_test", module);
        incoming.add("modules", modules);
        Path second = manager.getConfigFile("second").toPath();
        Files.writeString(second, incoming.toString());
        manager.loadConfig("second");
        check(fixture.text.getText().equals("incoming text") && fixture.module.getKey() == 91, "new config is applied");
        check(!fixture.bool.isValue(), "missing settings reset to in-code defaults instead of merging");
        check(read(manager.getConfigFile("default").toPath()).equals(original), "load callbacks cannot overwrite outgoing config with defaults");
        check(read(second).equals(incoming) && dirtyAt(manager) == 0, "load callbacks cannot overwrite the incoming config or enqueue an autosave");
        String imported = manager.importFromString(manager.exportCurrentToString(), "shared");
        check("shared".equals(imported) && manager.getCurrentConfigName().equals(imported), "import switches to its fresh destination");
        check(manager.isImportedConfig(imported), "import writes its file-local marker atomically");
        fixture.text.setText("edited import");
        manager.flushNow();
        check(manager.isImportedConfig(imported) && read(second).getAsJsonObject("modules")
                .getAsJsonObject("config_test").getAsJsonObject("settings").get("Text").getAsString().equals("incoming text"),
                "editing an import cannot overwrite the previous config");
        manager.deleteConfig(imported);
        check(!manager.configExists(imported) && manager.getCurrentConfigName().equals("default"),
                "deleting the active import does not recreate it through load/save callbacks");
        Setting.setGlobalChangeListener(null);
        Module.setGlobalStateChangeListener(null);
    }

    private static void debounceAndImmediateSave(Path root) throws Exception {
        Fixture fixture = new Fixture();
        AtomicInteger snapshots = new AtomicInteger();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> {
            snapshots.incrementAndGet();
            return List.of(fixture.module);
        });
        Path target = manager.getConfigFile("default").toPath();
        manager.enableAutoSave();
        manager.markDirty();
        manager.flushIfDirty();
        check(!Files.exists(target), "ordinary setting changes stay debounced");
        ageDirty(manager);
        manager.flushIfDirty();
        manager.flushIfDirty();
        check(snapshots.get() == 1 && dirtyAt(manager) == 0, "one elapsed debounce publishes once and consumes dirty state");
        Module.setGlobalStateChangeListener(module -> manager.flushNow());
        fixture.module.setKey(77);
        check(read(target).getAsJsonObject("modules").getAsJsonObject("config_test").get("key").getAsInt() == 77,
                "module key change is on disk before its listener returns, without a tick");
        Module.setGlobalStateChangeListener(null);
    }

    private static void queuedAutoSave(Path root) throws Exception {
        Fixture fixture = new Fixture();
        List<Runnable> jobs = new ArrayList<>();
        AtomicInteger snapshots = new AtomicInteger();
        Thread owner = Thread.currentThread();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> {
            check(Thread.currentThread() == owner, "the writer never reads live modules");
            snapshots.incrementAndGet();
            return List.of(fixture.module);
        }, jobs::add);
        manager.enableAutoSave();
        Path target = manager.getConfigFile("default").toPath();
        fixture.text.setText("first");
        manager.requestAutoSave();
        manager.requestAutoSave();
        manager.markDirty();
        manager.flushIfDirty();
        check(jobs.size() == 1 && snapshots.get() == 1 && Files.notExists(target),
                "module change schedules one end-of-tick save with no disk work on that tick");
        fixture.text.setText("second");
        manager.requestAutoSave();
        manager.flushIfDirty();
        fixture.text.setText("third");
        manager.requestAutoSave();
        manager.flushIfDirty();
        check(jobs.size() == 1 && snapshots.get() == 1 && dirtyAt(manager) != 0 && manager.loadConfig("default"),
                "ticks and active-card clicks do not wait or build more snapshots while the writer is busy");
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            check(textOf(read(target)).equals("first"), "a queued snapshot is detached from later edits");
            manager.flushIfDirty();
            check(jobs.size() == 1 && snapshots.get() == 2, "intervening edits coalesce into one fresh snapshot");
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            check(manager.renameConfig("default", "moved") && Files.notExists(target),
                    "rename consumes pending publication before moving the active profile");
            Path moved = manager.getConfigFile("moved").toPath();
            check(textOf(read(moved)).equals("third") && textOf(read(JsonFiles.backup(moved))).equals("first"),
                    "renamed primary and backup retain the queued versions in order");
            Path blocker = Files.createDirectory(moved.resolveSibling("moved.Phaze.tmp"));
            fixture.text.setText("fourth");
            manager.requestAutoSave();
            manager.flushIfDirty();
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            manager.flushIfDirty();
            check(dirtyAt(manager) != 0 && jobs.isEmpty() && textOf(read(moved)).equals("third"),
                    "failed asynchronous publication leaves the file intact and waits before retrying");
            Files.delete(blocker);
            ageDirty(manager);
            manager.flushIfDirty();
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            fixture.text.setText("last");
            manager.markDirty();
            manager.saveOnShutdown();
            check(textOf(read(moved)).equals("last") && textOf(read(JsonFiles.backup(moved))).equals("fourth")
                    && jobs.isEmpty() && dirtyAt(manager) == 0, "shutdown saves edits after the last queued snapshot");
        }
    }

    private static void metadataCache(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        check(!manager.metadata("default").exists(), "a not-yet-saved default has no file metadata");
        manager.saveCurrentConfig();
        Path path = manager.getConfigFile("default").toPath();
        ConfigMetadata original = manager.metadata("default");
        check(original.size() == Files.size(path) && !original.imported() && original == manager.metadata("default"),
                "unchanged profiles reuse cached metadata");
        JsonObject edited = read(path);
        edited.addProperty("imported", true);
        Files.writeString(path, edited.toString());
        check(manager.isImportedConfig("default"), "external file changes refresh the source badge");
        check(!manager.renameConfig("default", "named") && read(path).equals(edited),
                "metadata refresh does not authorize renaming a generation we have not loaded");
        manager.loadCurrentConfig();
        check(manager.renameConfig("default", "named") && !manager.metadata("default").exists()
                && manager.isImportedConfig("named"), "rename updates both metadata entries");
        manager.deleteConfig("named");
        check(!manager.metadata("named").exists(), "delete invalidates metadata");
    }

    private static void concurrentSaves(Path root) throws Exception {
        Fixture fixture = new Fixture();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximum = new AtomicInteger();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> {
            int count = active.incrementAndGet();
            maximum.accumulateAndGet(count, Math::max);
            Thread.yield();
            active.decrementAndGet();
            return List.of(fixture.module);
        });
        try (ExecutorService executor = Executors.newFixedThreadPool(6)) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int worker = 0; worker < 6; worker++) futures.add(executor.submit(() -> {
                await(start);
                for (int iteration = 0; iteration < 12; iteration++) manager.saveConfig("race");
            }));
            start.countDown();
            for (Future<?> future : futures) future.get(20, TimeUnit.SECONDS);
        }
        Path target = manager.getConfigFile("race").toPath();
        check(maximum.get() == 1, "concurrent save callers cannot overlap snapshots or shared temp/backup publication");
        check(read(target).equals(read(target.resolveSibling("race.Phaze.bak"))), "concurrent target and backup remain complete JSON");
        check(!Files.exists(target.resolveSibling("race.Phaze.tmp")), "concurrent writes leave no stranded temp file");
    }

    private static void dirtyNotificationDuringSave(Path root) throws Exception {
        Fixture fixture = new Fixture();
        CountDownLatch snapshotEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ConfigManager manager = new ConfigManager(root.toFile(), () -> {
            snapshotEntered.countDown();
            await(release);
            return List.of(fixture.module);
        });
        manager.enableAutoSave();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> save = executor.submit(manager::flushNow);
            check(snapshotEntered.await(5, TimeUnit.SECONDS), "save reaches its snapshot");
            CountDownLatch dirtyStarted = new CountDownLatch(1);
            Future<?> dirty = executor.submit(() -> {
                dirtyStarted.countDown();
                manager.markDirty();
            });
            check(dirtyStarted.await(5, TimeUnit.SECONDS), "concurrent notification is issued");
            release.countDown();
            save.get(10, TimeUnit.SECONDS);
            dirty.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
        check(dirtyAt(manager) != 0, "a notification racing a save is not cleared by that older save");
    }

    private static void backgroundLifecycle(Path root) throws Exception {
        Fixture fixture = new Fixture();
        Thread client = Thread.currentThread();
        var jobs = new ArrayDeque<Runnable>();
        AtomicInteger snapshots = new AtomicInteger();
        var menu = vorga.phazeclient.core.Main.menuPreferences();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> {
            check(Thread.currentThread() == client, "startup and shutdown inspect modules only on the client");
            snapshots.incrementAndGet();
            return List.of(fixture.module);
        }, jobs::add, menu, Runnable::run, true);
        manager.saveCurrentConfig();
        check(manager.isProfileBusy() && jobs.size() == 1 && Files.notExists(root) && snapshots.get() == 0,
                "early initialization queues one read without creating folders or publishing defaults");
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            ConfigManager seed = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
            seed.setCurrentConfigName("chosen");
            fixture.text.setText("before launch");
            seed.saveCurrentConfig();
            Path target = seed.getConfigFile("chosen").toPath();
            fixture.text.setText("not loaded");
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            check(snapshots.get() == 0 && fixture.text.getText().equals("not loaded"),
                    "the writer reads the active marker and both generations without applying settings");
            manager.loadCurrentConfig();
            check(!manager.isProfileBusy() && manager.getCurrentConfigName().equals("chosen")
                            && fixture.text.getText().equals("before launch"),
                    "registration barrier applies the prefetched profile before services start");
            snapshots.set(0);
            fixture.text.setText("before close");
            manager.beginShutdown();
            manager.beginShutdown();
            check(jobs.size() == 1 && snapshots.get() == 1 && textOf(read(target)).equals("before launch"),
                    "shutdown queues one detached snapshot and lets other shutdown steps run");
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            manager.saveOnShutdown();
            manager.saveOnShutdown();
            check(snapshots.get() == 1 && textOf(read(target)).equals("before close")
                            && textOf(read(JsonFiles.backup(target))).equals("before launch"),
                    "the normal barrier never rotates a successfully queued final save twice");

            ConfigManager late = new ConfigManager(root.toFile(), () -> List.of(fixture.module), jobs::add);
            late.loadCurrentConfig();
            fixture.text.setText("snapshot");
            late.beginShutdown();
            fixture.text.setText("late edit");
            late.markDirty();
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            late.saveOnShutdown();
            check(textOf(read(target)).equals("late edit") && textOf(read(JsonFiles.backup(target))).equals("snapshot"),
                    "an edit between shutdown steps survives the durability barrier");

            ConfigManager retry = new ConfigManager(root.toFile(), () -> List.of(fixture.module), jobs::add);
            retry.loadCurrentConfig();
            fixture.text.setText("retry");
            Path blocker = Files.createDirectory(JsonFiles.temporary(target));
            retry.beginShutdown();
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            Files.delete(blocker);
            retry.saveOnShutdown();
            check(jobs.isEmpty() && textOf(read(target)).equals("retry") && textOf(read(JsonFiles.backup(target))).equals("late edit"),
                    "a failed shutdown job is retried synchronously before exit");

            ConfigManager waiting = new ConfigManager(root.toFile(), () -> List.of(fixture.module), jobs::add);
            waiting.loadCurrentConfig();
            waiting.enableAutoSave();
            fixture.text.setText("auto");
            waiting.requestAutoSave();
            waiting.flushIfDirty();
            fixture.text.setText("final");
            waiting.markDirty();
            // A timeout here must fail the test instead of hanging a verification JVM on join().
            var closing = new java.util.concurrent.FutureTask<Void>(() -> { waiting.beginShutdown(); return null; });
            Thread.ofPlatform().daemon().start(closing);
            closing.get(5, TimeUnit.SECONDS);
            check(jobs.size() == 1, "the final snapshot queues behind an unfinished autosave without waiting on it");
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            check(jobs.size() == 1 && textOf(read(target)).equals("auto"), "the first write publishes before the final one");
            worker.submit(jobs.removeFirst()).get(5, TimeUnit.SECONDS);
            waiting.saveOnShutdown();
            check(jobs.isEmpty() && textOf(read(target)).equals("final") && textOf(read(JsonFiles.backup(target))).equals("auto"),
                    "shutdown preserves the newest edit and its predecessor in publication order");
        }
    }

    private static void backgroundRecovery(Path root) throws Exception {
        var fixture = new Fixture();
        var disk = new ArrayDeque<Runnable>();
        var ui = new ArrayDeque<Runnable>();
        Thread owner = Thread.currentThread();
        var manager = new ConfigManager(root.toFile(), () -> {
            check(Thread.currentThread() == owner, "recovery never reads the live module from the writer");
            return List.of(fixture.module);
        }, disk::add, vorga.phazeclient.core.Main.menuPreferences(), ui::add, true);
        Path broken = manager.getConfigFile("default").toPath();
        Files.createDirectories(broken.getParent());
        String future = "{\"settingsVersion\":99,\"modules\":{}}";
        Files.writeString(broken, future);
        Files.writeString(JsonFiles.backup(broken), "{damaged");
        Path marker = root.resolve("Phaze/files/current_config.json");
        Path reserved = manager.getConfigFile("recovered-1").toPath();
        try (var writer = Executors.newSingleThreadExecutor()) {
            writer.submit(disk.removeFirst()).get(5, TimeUnit.SECONDS);
            fixture.text.setText("at launch");
            manager.loadCurrentConfig();
            manager.enableAutoSave();
            check(manager.isProfileBusy() && disk.size() == 1 && Files.notExists(reserved)
                            && Files.notExists(marker) && "default".equals(manager.getUnsupportedProfile()),
                    "startup returns before allocating a recovery name or writing the profile and marker");
            check(Files.notExists(marker.getParent()), "reading an existing profile needs no marker directory creation");
            // The user adds a file between registration and the disk step. A failed marker is retryable.
            Files.writeString(reserved, "user data");
            Files.createDirectories(JsonFiles.temporary(marker));
            fixture.text.setText("during recovery");
            manager.requestAutoSave();
            manager.flushIfDirty();
            check(disk.size() == 1 && !manager.deleteConfigAsync("default").join(),
                    "a recovery excludes overlapping saves and profile actions");
            writer.submit(disk.removeFirst()).get(5, TimeUnit.SECONDS);
            Path recovered = manager.getConfigFile("recovered-2").toPath();
            check(manager.getRecoveryProfile() == null && textOf(read(recovered)).equals("at launch"),
                    "the detached snapshot is published before the client selects its destination");
            ui.removeFirst().run();
            check("recovered-2".equals(manager.getRecoveryProfile()) && dirtyAt(manager) != 0 && Files.notExists(marker),
                    "a failed marker preserves the selected recovery slot and pending edits");
            Files.delete(JsonFiles.temporary(marker));
            manager.flushIfDirty();
            writer.submit(disk.removeFirst()).get(5, TimeUnit.SECONDS);
            manager.flushIfDirty();
            check(textOf(read(recovered)).equals("during recovery") && textOf(read(JsonFiles.backup(recovered))).equals("at launch")
                            && read(marker).get("current_config").getAsString().equals("recovered-2") && dirtyAt(manager) == 0,
                    "the next save publishes live edits and repairs the marker without another recovery copy");
            check(Files.readString(reserved).equals("user data") && Files.readString(broken).equals(future)
                            && Files.readString(JsonFiles.backup(broken)).equals("{damaged"),
                    "recovery preserves the occupied name and both generations of the unsupported profile");
            check(!JsonFiles.createProfile(reserved, read(recovered)) && Files.readString(reserved).equals("user data")
                            && Files.notExists(JsonFiles.temporary(reserved)), "exclusive creation never replaces a late primary");
            Path late = manager.getConfigFile("late").toPath();
            Files.writeString(JsonFiles.temporary(late), "foreign stage");
            check(!JsonFiles.createProfile(late, read(recovered)) && Files.notExists(late)
                            && Files.readString(JsonFiles.temporary(late)).equals("foreign stage"),
                    "exclusive creation leaves a competing stage intact");
        }
    }

    private static void recoveryRetry(Path root) throws Exception {
        var fixture = new Fixture();
        var seed = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        fixture.text.setText("other profile");
        seed.saveConfig("other");
        String share = seed.exportCurrentToString();
        var disk = new ArrayDeque<Runnable>();
        var ui = new ArrayDeque<Runnable>();
        var submissions = new AtomicInteger();
        var manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module), command -> {
            if (submissions.incrementAndGet() == 2) throw new java.util.concurrent.RejectedExecutionException();
            disk.add(command);
        }, vorga.phazeclient.core.Main.menuPreferences(), ui::add, true);
        Path damaged = manager.getConfigFile("default").toPath();
        Files.createDirectories(damaged.getParent());
        Files.writeString(damaged, "{bad");
        disk.removeFirst().run();
        manager.loadCurrentConfig();
        manager.enableAutoSave();
        check(submissions.get() == 2 && manager.getRecoveryProfile() == null && dirtyAt(manager) != 0,
                "a rejected recovery remains retryable without enabling writes to the failed source");
        fixture.text.setText("edit before retry");
        manager.markDirty();
        var load = manager.loadConfigAsync("other");
        check(load.isDone() && !load.join() && disk.isEmpty() && fixture.text.getText().equals("edit before retry"),
                "writer rejection then edit then loadConfigAsync before flush cannot replace unsaved live data");
        check(manager.isProfileBusy() && share != null && manager.importFromStringAsync(share, "shared").getNow("queued") == null
                        && manager.createNewConfigAsync().getNow("queued") == null
                        && !manager.renameConfigAsync("other", "renamed").getNow(true)
                        && !manager.deleteConfigAsync("other").getNow(true),
                "imports and other profile transactions are blocked until a safe recovery file exists");
        manager.setCurrentConfigName("unused");
        manager.loadCurrentConfig();
        check(!manager.loadConfig("other") && manager.importFromString(share, "copy") == null
                        && manager.getCurrentConfigName().equals("default") && submissions.get() == 2
                        && fixture.text.getText().equals("edit before retry") && dirtyAt(manager) != 0,
                "direct selection and synchronous reload or import cannot bypass the recovery barrier");
        ageDirty(manager);
        manager.flushIfDirty();
        disk.removeFirst().run();
        fixture.text.setText("between commit and callback");
        manager.requestAutoSave();
        ui.removeFirst().run();
        check(dirtyAt(manager) != 0 && "recovered-1".equals(manager.getCurrentConfigName()),
                "successful recovery cannot clear a newer edit while its owner callback is queued");
        manager.flushIfDirty();
        disk.removeFirst().run();
        manager.flushIfDirty();
        Path saved = manager.getConfigFile("recovered-1").toPath();
        check(dirtyAt(manager) == 0 && Files.readString(damaged).equals("{bad")
                        && textOf(read(saved)).equals("between commit and callback")
                        && textOf(read(JsonFiles.backup(saved))).equals("edit before retry"),
                "the retry and the newer edit are committed in order without waiting for shutdown");
        check(!manager.isProfileBusy() && manager.loadConfig("other") && fixture.text.getText().equals("other profile")
                        && manager.loadConfig("recovered-1") && fixture.text.getText().equals("between commit and callback"),
                "profile switching resumes and round-trips the latest edit once the recovery has a safe destination");
    }

    private static void shutdownDuringRecovery(Path root) throws Exception {
        for (boolean reject : List.of(false, true)) {
            Path home = root.resolve(reject ? "rejected" : "pending");
            var fixture = new Fixture();
            var disk = new ArrayDeque<Runnable>();
            var ui = new ArrayDeque<Runnable>();
            var submissions = new AtomicInteger();
            var manager = new ConfigManager(home.toFile(), () -> List.of(fixture.module), command -> {
                if (reject && submissions.getAndIncrement() > 0) throw new java.util.concurrent.RejectedExecutionException();
                disk.add(command);
            }, vorga.phazeclient.core.Main.menuPreferences(), ui::add, true);
            Path damaged = manager.getConfigFile("default").toPath();
            Files.createDirectories(damaged.getParent());
            Files.writeString(damaged, "{bad");
            disk.removeFirst().run();
            fixture.text.setText("initial");
            manager.loadCurrentConfig();
            var begin = new java.util.concurrent.FutureTask<Void>(() -> { manager.beginShutdown(); return null; });
            Thread.ofPlatform().daemon().start(begin);
            begin.get(5, TimeUnit.SECONDS);
            check(manager.isProfileBusy() && !manager.loadConfigAsync("default").join(),
                    "shutdown freezes profile actions before waiting for a recovery");
            fixture.text.setText("last edit");
            manager.markDirty();
            if (!reject) disk.removeFirst().run();
            manager.saveOnShutdown(); // No further client tick or queued callback is needed.
            ui.forEach(Runnable::run);
            manager.saveOnShutdown();
            Path saved = manager.getConfigFile("recovered-1").toPath();
            check(Files.readString(damaged).equals("{bad") && textOf(read(saved)).equals("last edit")
                            && read(home.resolve("Phaze/files/current_config.json")).get("current_config").getAsString().equals("recovered-1")
                            && disk.isEmpty() && Files.notExists(manager.getConfigFile("recovered-2").toPath()),
                    "the final barrier preserves the latest edit after pending or rejected recovery");
            check(reject ? Files.notExists(JsonFiles.backup(saved)) : textOf(read(JsonFiles.backup(saved))).equals("initial"),
                    "a stale recovery callback and repeated shutdown never rotate the last generation twice");
        }
    }

    private static void overlappingShutdown(Path root) throws Exception {
        var fixture = new Fixture();
        var steps = new ShutdownSteps();
        var order = new StringBuilder();
        var disk = new ArrayDeque<Runnable>();
        var manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module), disk::add);
        fixture.text.setText("last state");
        Runnable snapshot = () -> { manager.beginShutdown(); order.append('s'); };
        Runnable cleanup = () -> {
            order.append('c');
            disk.removeFirst().run(); // Only cleanup can release the queued writer.
            throw new IllegalStateException("expected cleanup failure");
        };
        Runnable barrier = () -> { manager.saveOnShutdown(); order.append('b'); };
        var close = new java.util.concurrent.FutureTask<Void>(() -> {
            steps.stop(snapshot, cleanup, barrier);
            steps.stop(snapshot, cleanup, barrier);
            return null;
        });
        Thread.ofPlatform().daemon().start(close);
        close.get(5, TimeUnit.SECONDS);
        Path saved = manager.getConfigFile("default").toPath();
        check(order.toString().equals("scb") && disk.isEmpty() && textOf(read(saved)).equals("last state")
                        && Files.notExists(JsonFiles.backup(saved)),
                "cleanup can release the writer and even fail before the one mandatory profile barrier");
    }

    private static void obsoleteCatalogReads(Path root) throws Exception {
        var disk = new ArrayDeque<Runnable>();
        var manager = new ConfigManager(root.toFile(), List::of, disk::add);
        var before = manager.catalog();
        manager.beginShutdown();
        check(disk.size() == 2, "a refresh and final publication share one writer");
        disk.removeFirst().run();
        check(manager.catalog() == before && disk.size() == 1, "shutdown drops a queued refresh before the final save");
        disk.removeFirst().run();
        manager.saveOnShutdown();
        check(Files.isRegularFile(manager.getConfigFile("default").toPath()), "skipping a refresh cannot skip the final write");

        var first = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var reads = new AtomicInteger();
        var catalog = new ProfileCatalog(disk::add, () -> new String[]{"a", "b", "c"}, name -> {
            reads.incrementAndGet();
            first.countDown();
            await(release);
            return root.resolve(name);
        });
        try (var writer = Executors.newSingleThreadExecutor()) {
            var empty = catalog.current(true);
            var reading = writer.submit(disk.removeFirst());
            try {
                check(first.await(5, TimeUnit.SECONDS), "the first metadata lookup is in flight");
                catalog.invalidate();
            } finally {
                release.countDown();
            }
            reading.get(5, TimeUnit.SECONDS);
            check(reads.get() == 1 && catalog.current(true) == empty,
                    "an invalidated scan skips all remaining lookups and publishes no partial list");
            writer.submit(disk.removeFirst()).get(5, TimeUnit.SECONDS);
            check(reads.get() == 4 && catalog.current(false).names().equals(List.of("a", "b", "c")),
                    "normal invalidation still permits a complete later refresh");
        }
    }

    private static void exitDuringProfileDrain() throws Exception {
        var callbacks = new ArrayDeque<Runnable>();
        var queue = new ProfileQueue(Runnable::run, callbacks::add);
        var first = new CompletableFuture<Boolean>();
        var joining = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var write = new CompletableFuture<Boolean>() {
            @Override public Boolean join() {
                joining.countDown();
                await(release);
                return super.join();
            }
        };
        var result = queue.start(true, false, () -> queue.await(first).thenCompose(ok -> queue.await(write)));
        first.complete(true); // The owner must drain both steps without pumping its callback queue.
        try (var owner = Executors.newSingleThreadExecutor()) {
            var drain = owner.submit(queue::drain);
            try {
                check(joining.await(5, TimeUnit.SECONDS), "the owner joins the second disk step during shutdown");
                // The owner is held on the latch. Only the hook can attach another waiter to this write.
                int callbacksBeforeHook = write.getNumberOfDependents();
                Thread hook = Thread.ofPlatform().daemon().start(() -> queue.finishPendingOnExit(null));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (hook.isAlive() && write.getNumberOfDependents() == callbacksBeforeHook
                        && System.nanoTime() < deadline) hook.join(5);
                check(hook.isAlive() && write.getNumberOfDependents() > callbacksBeforeHook,
                        "the JVM hook waits for the in-flight write even without an autosave");
                write.complete(true);
                hook.join(2_000);
                check(!hook.isAlive() && !drain.isDone(), "the hook finishes while the owner is still blocked");
            } finally {
                write.complete(false); // Unblock the owner if an earlier assertion failed.
                release.countDown();
            }
            drain.get(5, TimeUnit.SECONDS);
            check(result.get(5, TimeUnit.SECONDS), "the owner completes the whole profile transaction");
            callbacks.forEach(Runnable::run);
        }
    }

    private static void shutdownBarrier(Path root) throws Exception {
        Fixture fixture = new Fixture();
        AtomicInteger snapshots = new AtomicInteger();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> {
            snapshots.incrementAndGet();
            return List.of(fixture.module);
        });
        manager.saveCurrentConfig();
        fixture.module.setKey(99);
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) futures.add(executor.submit(manager::saveOnShutdown));
            for (Future<?> future : futures) future.get(10, TimeUnit.SECONDS);
        }
        manager.saveOnShutdown();
        manager.saveCurrentConfig();
        check(snapshots.get() == 2, "lifecycle and concurrent JVM shutdown callers share exactly one final snapshot");
        Path target = manager.getConfigFile("default").toPath();
        check(read(target).getAsJsonObject("modules").getAsJsonObject("config_test").get("key").getAsInt() == 99,
                "final save captures the most recent change inside the debounce window");
        check(read(target.resolveSibling("default.Phaze.bak")).getAsJsonObject("modules")
                .getAsJsonObject("config_test").get("key").getAsInt() != 99,
                "duplicate shutdown saves do not rotate away the previous-good backup");
    }

    private static void failureRetry(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.enableAutoSave();
        Path blockedTemp = manager.getConfigFile("default").toPath().resolveSibling("default.Phaze.tmp");
        Files.createDirectory(blockedTemp);
        Files.writeString(blockedTemp.resolve("lock"), "test-owned blocker");
        manager.flushNow();
        check(dirtyAt(manager) != 0, "failed immediate save leaves the change pending");
        manager.saveOnShutdown();
        Files.delete(blockedTemp.resolve("lock"));
        Files.delete(blockedTemp);
        manager.saveOnShutdown();
        check(Files.isRegularFile(manager.getConfigFile("default").toPath()) && dirtyAt(manager) == 0,
                "failed lifecycle save is retryable by the JVM safety net");
    }

    private static void backupRecovery(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        Path target = manager.getConfigFile("default").toPath();
        JsonObject imported = read(target);
        imported.addProperty("imported", true);
        Files.writeString(target, imported.toString());
        manager.loadCurrentConfig();
        manager.saveCurrentConfig();
        Path backup = target.resolveSibling("default.Phaze.bak");
        String previousGood = Files.readString(backup);
        Files.writeString(target, "{broken");
        manager.loadCurrentConfig();
        manager.saveCurrentConfig();
        check(Files.readString(backup).equals(previousGood), "a corrupt primary never overwrites its good backup during recovery save");
        check(manager.isImportedConfig("default"), "backup recovery preserves imported semantics");
        manager.setCurrentConfigName("first");
        manager.setCurrentConfigName("second");
        manager.saveCurrentConfig();
        manager.saveCurrentConfig();
        Files.writeString(root.resolve("Phaze/files/current_config.json"), "{broken");
        ConfigManager reopened = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        check(reopened.getCurrentConfigName().equals("first"), "active-config metadata recovers from its atomic-write backup");
    }

    private static void markerRollback(Path root) throws Exception {
        Fixture fixture = new Fixture();
        var disk = new ArrayDeque<Runnable>();
        var ui = new ArrayDeque<Runnable>();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module), disk::add,
                vorga.phazeclient.core.Main.menuPreferences(), ui::add);
        manager.enableAutoSave();
        manager.setCurrentConfigName("original");
        manager.saveCurrentConfig();
        var creating = manager.createNewConfigAsync();
        disk.removeFirst().run(); // choose free name
        ui.removeFirst().run();   // queue the copy
        fixture.text.setText("edited during creation");
        manager.markDirty();
        for (int i = 0; i < 5 && !disk.isEmpty(); i++) {
            disk.removeFirst().run();
            ui.removeFirst().run();
        }
        check(creating.isDone() && creating.join() == null && !manager.configExists("new-config1"),
                "stale creation rolls back the copy");
        manager.saveCurrentConfig();
        Files.writeString(root.resolve("Phaze/files/current_config.json"), "{damaged");
        fixture.text.setText("after restart");
        var restarted = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        restarted.loadCurrentConfig();
        restarted.saveOnShutdown();
        check("original".equals(restarted.getCurrentConfigName()) && fixture.text.getText().equals("edited during creation")
                        && !restarted.configExists("new-config1"),
                "marker recovery never selects or recreates a rolled-back copy");
    }

    private static void markerAfterProfileChanges(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.setCurrentConfigName("first");
        manager.saveCurrentConfig();
        check("new-config1".equals(manager.createNewConfig()), "second card activates");
        Path marker = root.resolve("Phaze/files/current_config.json");
        Path backup = JsonFiles.backup(marker);
        check(manager.renameConfig("first", "renamed") && "renamed".equals(read(backup).get("current_config").getAsString()),
                "an inactive rename updates an existing backup reference to the same card");
        manager.deleteConfig("renamed");
        Files.writeString(marker, "{damaged");
        var reopened = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        reopened.loadCurrentConfig();
        check("new-config1".equals(reopened.getCurrentConfigName()), "deleting an inactive backup target keeps a usable marker");
        reopened.deleteConfig("new-config1");
        Files.writeString(marker, "{damaged");
        var restarted = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        restarted.loadCurrentConfig();
        restarted.saveOnShutdown();
        check("default".equals(restarted.getCurrentConfigName()) && !restarted.configExists("new-config1"),
                "deleting the active card cannot resurrect it after a marker failure");
    }

    private static void concurrentCopyRollback(Path root) throws Exception {
        Fixture fixture = new Fixture();
        var disk = new ArrayDeque<Runnable>();
        var ui = new ArrayDeque<Runnable>();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module), disk::add,
                vorga.phazeclient.core.Main.menuPreferences(), ui::add);
        manager.enableAutoSave();
        manager.saveCurrentConfig();
        var result = manager.createNewConfigAsync();
        disk.removeFirst().run(); // choose name
        ui.removeFirst().run();
        disk.removeFirst().run(); // publish copy and marker, pause before the UI commits
        Path copy = manager.getConfigFile("new-config1").toPath();
        String original = Files.readString(copy);
        String replacement = original.replace("hello /world", "another writer");
        check(!original.equals(replacement), "concurrent copy fixture contains a distinct edit");
        Files.writeString(copy, replacement);
        Files.writeString(JsonFiles.backup(copy), original);
        Files.writeString(JsonFiles.temporary(copy), "next write");
        manager.markDirty();
        ui.removeFirst().run();
        disk.removeFirst().run();
        ui.removeFirst().run();
        check(result.isDone() && result.join() == null && manager.getCurrentConfigName().equals("default"),
                "stale creation restores the original selection");
        check(Files.isRegularFile(copy) && Files.readString(copy).equals(replacement)
                        && Files.readString(JsonFiles.backup(copy)).equals(original)
                        && Files.readString(JsonFiles.temporary(copy)).equals("next write"),
                "rollback must not erase another writer's primary, backup or stage");
        JsonObject published = read(JsonFiles.backup(copy));
        Path alone = root.resolve("copy.Phaze");
        check(JsonFiles.createProfile(alone, published), "independent publication succeeds");
        String exact = Files.readString(alone);
        Files.writeString(alone, exact + " ");
        JsonFiles.rollbackCreation(alone, published);
        check(Files.readString(alone).equals(exact + " "), "an external edit to the primary alone prevents rollback");
        Files.writeString(alone, exact);
        Files.writeString(JsonFiles.backup(alone), "other backup");
        JsonFiles.rollbackCreation(alone, published);
        check(Files.exists(alone) && Files.readString(JsonFiles.backup(alone)).equals("other backup"),
                "a concurrent backup alone prevents rollback");
        Files.delete(JsonFiles.backup(alone));
        JsonFiles.rollbackCreation(alone, published);
        check(Files.notExists(alone), "cancelling our own unchanged publication removes it");
    }

    private static void interruptedStages(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        String profile = Files.readString(manager.getConfigFile("default").toPath());
        Path path = manager.getConfigFile("partial").toPath();
        Path stage = JsonFiles.temporary(path);
        Path backupStage = JsonFiles.temporary(JsonFiles.backup(path));
        Files.writeString(stage, "{incomplete");
        Files.writeString(backupStage, profile);
        check(manager.exportConfigToString("partial") != null && Files.notExists(path)
                        && Files.readString(backupStage).equals(profile) && Files.readString(stage).equals("{incomplete"),
                "export reads a complete backup stage without publishing it");
        check(manager.loadConfig("partial") && Files.readString(path).equals(profile)
                        && Files.notExists(backupStage) && Files.readString(stage).equals("{incomplete"),
                "a truncated first stage cannot hide the only complete backup stage");
        Path newer = manager.getConfigFile("newer").toPath();
        JsonObject future = read(path);
        future.addProperty("settingsVersion", 3);
        Files.writeString(JsonFiles.temporary(newer), profile);
        Files.writeString(JsonFiles.temporary(JsonFiles.backup(newer)), future.toString());
        check(!manager.loadConfig("newer") && manager.getUnsupportedProfile().equals("newer")
                        && Files.notExists(newer) && Files.readString(JsonFiles.temporary(newer)).equals(profile)
                        && Files.readString(JsonFiles.temporary(JsonFiles.backup(newer))).equals(future.toString()),
                "future backup stage prevents promotion of either stage");
    }

    private static void stagedBackup(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        Path path = manager.getConfigFile("new-config1").toPath();
        Path stage = JsonFiles.temporary(JsonFiles.backup(path));
        String profile = Files.readString(manager.getConfigFile("default").toPath());
        Files.writeString(stage, profile);
        check(List.of(manager.getConfigList()).contains("new-config1") && manager.metadata("new-config1").exists()
                        && "new-config2".equals(manager.createNewConfig()),
                "a lone staged backup reserves its name and appears in the catalog");
        manager.saveConfig("new-config1");
        check(Files.notExists(path) && Files.readString(stage).equals(profile), "a direct save cannot mask a lone staged backup");
        Path renamed = manager.getConfigFile("restored").toPath();
        Path renamedStage = JsonFiles.temporary(JsonFiles.backup(renamed));
        check(manager.renameConfig("new-config1", "restored") && Files.notExists(stage) && Files.isRegularFile(renamedStage),
                "rename transfers the staged backup even in the absence of other generations");
        fixture.text.setText("changed");
        check(manager.loadConfig("restored") && fixture.text.getText().equals("hello /world") && Files.notExists(renamedStage)
                        && Files.readString(renamed).equals(profile), "only a complete lone staged backup is restored");
        check(manager.loadConfig("new-config2"), "switch to another card before deletion");
        Files.writeString(renamedStage, "{unfinished");
        manager.deleteConfig("restored");
        check(Files.notExists(renamedStage) && Files.notExists(renamed) && !manager.configExists("restored"),
                "deletion clears all generations including a stale backup stage");
    }

    private static void portableEnvelope(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        Path active = manager.getConfigFile("default").toPath();
        String saved = Files.readString(active);
        JsonObject incoming = read(active);
        var unknown = new JsonObject();
        incoming.getAsJsonObject("modules").add("from_another_version", unknown);
        unknown.addProperty("settings", "wrong type");
        check(manager.importFromString(encode(incoming), "invalid") == null && !manager.configExists("invalid")
                        && "default".equals(manager.getCurrentConfigName()) && Files.readString(active).equals(saved)
                        && Files.notExists(JsonFiles.backup(active)),
                "an imported unknown module must pass the same envelope checks as the next startup");
        unknown.add("settings", new JsonObject());
        check("portable".equals(manager.importFromString(encode(incoming), "portable")),
                "a well-formed unknown module is still accepted for compatibility");
    }

    private static void portableSize(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        Path active = manager.getConfigFile("default").toPath();
        Path marker = root.resolve("Phaze/files/current_config.json");
        String saved = Files.readString(active);
        String selection = Files.readString(marker);
        // Use trailing whitespace to exercise the exact byte boundary without creating a huge JSON object.
        int limit = 8 * 1024 * 1024;
        byte[] document = new byte[limit + 1];
        byte[] header = "{\"modules\":{}}".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(header, 0, document, 0, header.length);
        java.util.Arrays.fill(document, header.length, document.length, (byte) ' ');
        check(ProfileTransfer.decode(encode(document, limit)) != null, "the import byte limit is inclusive");
        String oversized = encode(document, limit + 1);
        check(manager.importFromString(oversized, "oversized") == null && !manager.configExists("oversized")
                        && "default".equals(manager.getCurrentConfigName()) && Files.readString(active).equals(saved)
                        && Files.readString(marker).equals(selection) && Files.notExists(JsonFiles.backup(active))
                        && ProfileFiles.vacant(manager.getConfigFile("oversized").toPath()),
                "over-limit import cannot create any files, rotate the outgoing profile or change the marker");
        JsonObject incoming = read(active);
        incoming.addProperty("padding", "x".repeat(limit));
        check(ProfileTransfer.encode(incoming) == null, "export cannot produce a share larger than the import limit");
    }

    private static void interruptedSave(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        fixture.text.setText("first save");
        manager.saveCurrentConfig();
        Path primary = manager.getConfigFile("default").toPath();
        Path staged = JsonFiles.temporary(primary);
        String original = Files.readString(primary);
        Files.move(primary, staged);
        fixture.text.setText("unsaved defaults");
        ConfigManager restarted = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        restarted.saveCurrentConfig();
        check(Files.notExists(primary) && Files.readString(staged).equals(original),
                "a staged first save blocks default publication before startup loading");
        restarted.loadCurrentConfig();
        check(fixture.text.getText().equals("first save") && Files.readString(primary).equals(original)
                        && Files.notExists(staged), "a complete first save is recovered before the next write");

        fixture.text.setText("committed");
        restarted.saveCurrentConfig();
        Files.writeString(staged, original);
        Files.writeString(JsonFiles.temporary(JsonFiles.backup(primary)), "{unfinished");
        fixture.text.setText("new session");
        restarted.loadCurrentConfig();
        check(fixture.text.getText().equals("committed"), "a staged rotation cannot displace a committed generation");
        restarted.saveCurrentConfig();
        check(textOf(read(JsonFiles.backup(primary))).equals("committed") && Files.notExists(staged)
                        && Files.notExists(JsonFiles.temporary(JsonFiles.backup(primary))),
                "the next rotation completes with a verified backup and no stale staging files");

        Path other = manager.getConfigFile("other").toPath();
        Files.writeString(JsonFiles.backup(other), original);
        check(List.of(restarted.getConfigList()).contains("other") && restarted.metadata("other").exists()
                        && restarted.renameConfig("other", "restored") && restarted.loadConfig("restored")
                        && fixture.text.getText().equals("first save"),
                "a backup-only profile can still be discovered, renamed and selected");

        Path orphan = JsonFiles.temporary(manager.getConfigFile("new-config1").toPath());
        JsonObject future = read(primary);
        future.addProperty("settingsVersion", 3);
        Files.writeString(orphan, future.toString());
        restarted.saveConfig("new-config1");
        check(!restarted.loadConfig("new-config1") && "new-config1".equals(restarted.getUnsupportedProfile())
                        && "new-config2".equals(restarted.createNewConfig()) && Files.readString(orphan).equals(future.toString()),
                "a staged future profile is protected from saves, loading and automatic name selection");
        String committed = Files.readString(primary);
        String rotated = Files.readString(JsonFiles.backup(primary));
        for (Path slot : List.of(staged, JsonFiles.temporary(JsonFiles.backup(primary)))) {
            Files.writeString(slot, future.toString());
            restarted.saveConfig("default");
            check(Files.readString(slot).equals(future.toString()) && Files.readString(primary).equals(committed)
                            && Files.readString(JsonFiles.backup(primary)).equals(rotated),
                    "an unfinished future rotation blocks publication before any temp file is changed");
            Files.delete(slot);
        }
        Path partial = JsonFiles.temporary(manager.getConfigFile("partial").toPath());
        Files.writeString(partial, "{unfinished");
        check(!restarted.loadConfig("partial") && Files.readString(partial).equals("{unfinished"),
                "an incomplete first save is left untouched for manual repair");
    }

    private static void invalidProfileEnvelope(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        manager.saveConfig("other");
        Path primary = manager.getConfigFile("other").toPath();
        Path backup = JsonFiles.backup(primary);
        String previousGood = Files.readString(manager.getConfigFile("default").toPath());
        Files.writeString(backup, previousGood);
        Files.writeString(primary, "{}");
        check(JsonFiles.inspectProfile(primary).status() == JsonFiles.Status.INVALID,
                "a JSON object without the required modules map is rejected as a profile");
        check(manager.loadConfig("other"), "load the new backup generation before repairing its invalid primary");
        manager.saveConfig("other");
        check(Files.readString(backup).equals(previousGood)
                        && JsonFiles.inspectProfile(primary).status() == JsonFiles.Status.VALID,
                "saving over an invalid profile cannot rotate it over the last good backup");
    }

    private static void newerProfileVersion(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        manager.saveCurrentConfig();
        Path primary = manager.getConfigFile("default").toPath();
        Path backup = JsonFiles.backup(primary);
        String known = Files.readString(primary);
        Files.writeString(backup, known);
        JsonObject future = read(primary);
        future.addProperty("settingsVersion", 3);
        future.addProperty("futureField", "keep me");
        String newer = future.toString();
        Files.writeString(primary, newer);
        manager.saveCurrentConfig();
        check(Files.readString(primary).equals(newer) && Files.readString(backup).equals(known),
                "an externally updated profile cannot be overwritten by a running older client");
        ConfigManager reopened = new ConfigManager(root.toFile(), () -> List.of(fixture.module), Runnable::run);
        reopened.loadCurrentConfig();
        check("default".equals(reopened.getUnsupportedProfile()) && reopened.getRecoveryProfile() != null,
                "a newer primary is distinguished from corruption even with a compatible backup");
        reopened.enableAutoSave();
        fixture.text.setText("new local edit");
        reopened.requestAutoSave();
        reopened.flushIfDirty();
        check(!reopened.loadConfig("default") && reopened.exportConfigToString("default") == null,
                "cannot silently load the backup or share an unsupported version");
        reopened.saveConfig("default");
        reopened.saveOnShutdown();
        ConfigManager next = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        next.loadCurrentConfig();
        check(Files.readString(primary).equals(newer) && Files.readString(backup).equals(known)
                && fixture.text.getText().equals("new local edit"), "both generations survive autosave, shutdown and restart");
        for (String version : List.of("3", "2147483648", "9223372036854775808", "100e2147483647",
                "999999999999999999999999999999999999999")) {
            JsonObject futureBackup = JsonParser.parseString(known).getAsJsonObject();
            futureBackup.add("settingsVersion", JsonParser.parseString(version));
            futureBackup.addProperty("futureField", "keep me");
            String futureBackupText = futureBackup.toString();
            Files.writeString(primary, known);
            Files.writeString(backup, futureBackupText);
            check(JsonFiles.inspectProfile(backup).status() == JsonFiles.Status.UNSUPPORTED,
                    "integral profile version " + version + " is recognized as unsupported, not malformed");
            next.saveConfig("default");
            check(Files.readString(primary).equals(known) && Files.readString(backup).equals(futureBackupText),
                    "unsupported backup " + version + " survives save without rotation");
        }
        Files.delete(primary);
        Files.createDirectory(primary);
        Files.writeString(backup, known);
        check(!next.loadConfig("default") && next.getUnsupportedProfile() == null,
                "a filesystem failure is not treated as corruption or a future version");
    }

    private static void legacyProfileVersion(Path root) throws Exception {
        Path file = Files.createDirectories(root).resolve("old.profile");
        JsonObject flat = new JsonObject();
        flat.add("config_test", SettingSerializer.writeFlat(new Fixture().module));
        Files.writeString(file, flat.toString());
        check(flat.equals(JsonFiles.readLegacyProfile(file)), "legacy profiles without version or modules retain flat entries");
        JsonObject current = new JsonObject();
        current.add("modules", flat);
        SettingSerializer.markCurrent(current);
        current.addProperty("profileName", "old");
        LegacyProfileStorage storage = new LegacyProfileStorage(root);
        check(storage.activate(storage.read("old"), false, null)
                        && storage.save(current) && read(file).equals(current),
                "compatible flat profiles can be migrated to the current container");
        JsonObject future = current.deepCopy();
        future.addProperty("settingsVersion", 3);
        future.addProperty("futureField", "preserve");
        Path staged = JsonFiles.temporary(file);
        Files.writeString(staged, future.toString());
        check(!storage.save(current) && Files.readString(staged).equals(future.toString())
                && read(file).equals(current), "legacy save preserves a future staged document and the original");
        Files.delete(staged);
        Files.delete(JsonFiles.backup(file));
        for (String protectedText : List.of(future.toString(), "{damaged", "{\"modules\":[]}")) {
            Files.writeString(file, protectedText);
            LegacyProfileStorage closed = new LegacyProfileStorage(root);
            check(JsonFiles.readLegacyProfile(file) == null && closed.read("old") == null
                            && !closed.save(current) && !closed.create("old", current)
                            && Files.readString(file).equals(protectedText),
                    "legacy rename and save reject incompatible or damaged input before mutation");
        }
    }

    private static void profileNames(Path root) throws Exception {
        Fixture fixture = new Fixture();
        ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(fixture.module));
        Path dir = manager.getConfigsDir().toPath();
        Path backup = dir.resolve("new-config1.Phaze.bak");
        Files.writeString(backup, "reserved");
        manager.setCurrentConfigName("new-config2");
        check("new-config3".equals(manager.createNewConfig()) && Files.readString(backup).equals("reserved"),
                "new profiles skip backup-only names and the active name before the first save");
        fixture.text.setText("archived");
        manager.saveConfig("archived");
        fixture.text.setText("current");
        manager.setCurrentConfigName("archived");
        manager.saveCurrentConfig();
        check(fixture.text.getText().equals("archived") && textOf(read(dir.resolve("archived.Phaze"))).equals("archived")
                        && textOf(read(dir.resolve("new-config3.Phaze"))).equals("current"),
                "selecting an existing name saves outgoing changes and loads the target before autosaving");
        Files.writeString(dir.resolve("broken.Phaze"), "{broken");
        manager.setCurrentConfigName("broken");
        manager.saveCurrentConfig();
        check(manager.getCurrentConfigName().equals("archived") && Files.readString(dir.resolve("broken.Phaze")).equals("{broken"),
                "an unreadable target cannot become writable by selecting its name");
        Files.move(dir, dir.resolveSibling("saved-configs"));
        Files.writeString(dir, "not a directory");
        check(manager.createNewConfig() == null && manager.getCurrentConfigName().equals("archived"),
                "a missing directory listing aborts name selection without an unbounded loop");
    }

    private static void discordTemplates(Path root) throws Exception {
        DiscordRpc rpc = DiscordRpc.getInstance();
        List<TextSetting> templates = List.of(rpc.detailsTemplate, rpc.stateTemplate,
                rpc.menuDetails, rpc.menuState, rpc.singleplayerDetails, rpc.singleplayerState);
        List<String> defaults = templates.stream().map(TextSetting::getDefaultText).toList();
        List<String> previous = templates.stream().map(TextSetting::getText).toList();
        boolean previousWorld = rpc.showWorldName.isValue();
        boolean previousCoordinates = rpc.showCoordinates.isValue();
        try {
            check(!previousWorld && !previousCoordinates,
                    "Discord world name and coordinates are private by default");
            ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(rpc));
            Path target = manager.getConfigFile("default").toPath();
            for (int index = 0; index < templates.size(); index++) {
                templates.get(index).setText("line " + index + " {player} · {ping|—}");
            }
            rpc.showWorldName.setValue(true);
            rpc.showCoordinates.setValue(true);
            manager.saveCurrentConfig();
            JsonObject values = read(target).getAsJsonObject("modules")
                    .getAsJsonObject("discord_rpc").getAsJsonObject("settings");
            check(values.has("Details") && values.has("State"),
                    "Existing Discord Details and State saved keys are retained");
            check(!values.has("Hide In Menus"), "Removed menu-hiding setting is not saved");
            for (TextSetting template : templates) template.setText("temporary");
            rpc.showWorldName.setValue(false);
            rpc.showCoordinates.setValue(false);
            manager.loadCurrentConfig();
            for (int index = 0; index < templates.size(); index++) {
                check(templates.get(index).getText().equals("line " + index + " {player} · {ping|—}"),
                        "All six Discord templates survive a save/load cycle: " + index);
            }
            check(rpc.showWorldName.isValue() && rpc.showCoordinates.isValue(),
                    "Explicit Discord privacy permissions survive save/load");

            JsonObject legacy = read(target);
            JsonObject legacySettings = legacy.getAsJsonObject("modules")
                    .getAsJsonObject("discord_rpc").getAsJsonObject("settings");
            legacySettings.entrySet().removeIf(entry -> !entry.getKey().equals("Details")
                    && !entry.getKey().equals("State"));
            legacySettings.addProperty("Details", "legacy:{server}");
            legacySettings.addProperty("State", "legacy:{player}");
            legacySettings.addProperty("Hide In Menus", true);
            Files.writeString(target, legacy.toString());
            manager.loadCurrentConfig();
            check(rpc.detailsTemplate.getText().equals("legacy:{server}")
                            && rpc.stateTemplate.getText().equals("legacy:{player}"),
                    "Legacy Discord server templates are not replaced by new presets");
            for (int index = 2; index < templates.size(); index++) {
                check(templates.get(index).getText().equals(defaults.get(index)),
                        "Legacy configs use the new context template defaults: " + index);
            }
            check(!rpc.showWorldName.isValue() && !rpc.showCoordinates.isValue(),
                    "Legacy configs cannot enable new private Discord variables");
            check(rpc.settings().stream().noneMatch(setting -> setting.getRawName().equals("Hide In Menus")),
                    "Legacy menu-hiding config cannot recreate the removed setting");
        } finally {
            for (int index = 0; index < templates.size(); index++) templates.get(index).setText(previous.get(index));
            rpc.showWorldName.setValue(previousWorld);
            rpc.showCoordinates.setValue(previousCoordinates);
        }
    }

    private static void portableSettings(Path root) throws Exception {
        DiscordRpc rpc = DiscordRpc.getInstance();
        Translator translator = Translator.getInstance();
        List<Module> modules = List.of(rpc, translator);
        JsonObject previousRpc = SettingSerializer.writeFlat(rpc);
        JsonObject previousTranslator = SettingSerializer.writeFlat(translator);
        try {
            ConfigManager manager = new ConfigManager(root.toFile(), () -> modules);
            rpc.showCoordinates.setValue(true);
            rpc.showWorldName.setValue(true);
            rpc.detailsTemplate.setText("on {world_name} at {x}");
            translator.apifyToken.setText("sender-test-value");
            translator.apifyActor.setText("sender-actor");
            translator.provider.setSelected("Apify");
            manager.saveCurrentConfig();
            manager.saveConfig("second");
            JsonObject legacy = read(manager.getConfigFile("second").toPath());
            check(legacy.toString().contains("sender-test-value"), "the local file retains its own token");
            for (String name : List.of("default", "second")) {
                JsonObject exported = decode(manager.exportConfigToString(name)).getAsJsonObject("modules");
                check(!exported.has("imported") && !exported.toString().contains("sender-test-value")
                        && !exported.toString().contains("sender-actor") && !exported.toString().contains("Provider")
                        && !exported.toString().contains("Show Coordinates") && !exported.toString().contains("Show World Name")
                        && !exported.toString().contains("Show Server Name") && exported.toString().contains("{world_name}")
                        && !exported.getAsJsonObject("discord_rpc").has("enabled") && !exported.getAsJsonObject("translator").has("key"),
                        "active and inactive shares retain templates and omit local consent and account settings");
            }
            JsonObject clipboard = ConfigSharing.filterClipboard(translator, SettingSerializer.writeFlat(translator));
            check(!clipboard.has("Apify Token") && !clipboard.has("Provider") && !clipboard.has("Apify Actor")
                    && !clipboard.has("enabled") && !clipboard.has("bind") && clipboard.has("Min Length"),
                    "copying a module omits account data and keeps portable options");
            rpc.showCoordinates.setValue(false);
            rpc.showWorldName.setValue(false);
            rpc.showServerName.setValue(false);
            rpc.detailsTemplate.setText("private");
            translator.apifyToken.setText("local++%%value");
            translator.apifyActor.setText("local-actor");
            translator.provider.setSelected("Google");
            legacy.remove("settingsVersion");
            for (Module module : modules) {
                JsonObject data = legacy.getAsJsonObject("modules").getAsJsonObject(module.getName());
                data.addProperty("enabled", !module.isState());
                data.addProperty("key", 111);
                JsonObject oldClipboard = data.getAsJsonObject("settings").deepCopy();
                oldClipboard.addProperty("enabled", !module.isState());
                oldClipboard.addProperty("bind", 111);
                SettingSerializer.LEGACY.prepareFlat(module, ConfigSharing.filterClipboard(module, oldClipboard)).run();
                check(module.getKey() != 111 && !rpc.showCoordinates.isValue() && !rpc.showServerName.isValue()
                        && translator.apifyToken.getText().equals("local++%%value"), "legacy paste respects local settings");
            }
            rpc.detailsTemplate.setText("local");
            manager.enableAutoSave();
            String imported = manager.importFromString(encode(legacy), "shared");
            check("shared".equals(imported) && !read(manager.getConfigFile(imported).toPath()).toString().contains("sender-test-value")
                            && !rpc.showCoordinates.isValue() && !rpc.showWorldName.isValue() && !rpc.showServerName.isValue()
                            && rpc.isState() == previousRpc.get("enabled").getAsBoolean() && rpc.getKey() != 111
                            && translator.isState() == previousTranslator.get("enabled").getAsBoolean() && translator.getKey() != 111
                            && rpc.detailsTemplate.getText().equals("on {world_name} at {x}") && translator.provider.isSelected("Google")
                            && translator.apifyToken.getText().equals("local++%%value") && translator.apifyActor.getText().equals("local-actor"),
                    "legacy share cannot change local consent, module state or account, even with legacy text escapes");
            check(manager.loadConfig(imported) && translator.apifyToken.getText().equals("local++%%value")
                    && translator.apifyActor.getText().equals("local-actor"),
                    "reselecting a freshly imported card cannot clear local values before the first local save");
            manager.saveCurrentConfig();
            translator.apifyToken.setText("temporary");
            manager.loadCurrentConfig();
            check(translator.apifyToken.getText().equals("local++%%value") && !rpc.showServerName.isValue(),
                    "local save of an imported profile retains the recipient's settings");
        } finally {
            SettingSerializer.CURRENT.prepareFlat(rpc, previousRpc).run();
            SettingSerializer.CURRENT.prepareFlat(translator, previousTranslator).run();
        }
    }

    private static String encode(JsonObject document) throws Exception {
        byte[] json = document.toString().getBytes(StandardCharsets.UTF_8);
        return encode(json, json.length);
    }

    private static String encode(byte[] json, int length) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(json, 0, length);
        }
        return "PHAZE1:" + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static void colorCorrection(Path root) throws Exception {
        ColorCorrection module = ColorCorrection.getInstance();
        List<ValueSetting> sliders = List.of(module.brightness, module.contrast, module.saturation,
                module.hue, module.gamma, module.temperature, module.vibrance);
        List<Float> previous = sliders.stream().map(ValueSetting::getValue).toList();
        float[] configured = {0.25F, 1.5F, 0.5F, 0.2F, 1.25F, -0.3F, 0.4F};
        Set<String> keys = Set.of("Brightness", "Contrast", "Saturation", "Hue", "Gamma", "Temperature", "Vibrance");
        try {
            check(module.settings().size() == 8 && module.settings().getFirst() == module.mainSection
                            && module.settings().stream().skip(1).toList().equals(sliders),
                    "Color Correction exposes General and exactly the seven ordinary sliders");
            ConfigManager manager = new ConfigManager(root.toFile(), () -> List.of(module));
            Path target = manager.getConfigFile("default").toPath();
            for (int index = 0; index < sliders.size(); index++) sliders.get(index).setValue(configured[index]);
            manager.saveCurrentConfig();
            JsonObject legacy = read(target);
            JsonObject values = legacy.getAsJsonObject("modules").getAsJsonObject("color_correction").getAsJsonObject("settings");
            check(values.keySet().equals(keys), "Only ordinary color correction values are persisted");
            for (String removed : List.of("Blocks", "Fluids", "Sky", "Clouds", "Players", "Entities")) {
                JsonObject group = new JsonObject();
                group.addProperty("Red", 0.1F);
                group.addProperty("Alpha", 0.0F);
                group.addProperty("Brightness", -1.0F);
                values.add(removed, group);
            }
            Files.writeString(target, legacy.toString());
            sliders.forEach(ValueSetting::reset);
            manager.loadCurrentConfig();
            for (int index = 0; index < sliders.size(); index++) {
                check(Math.abs(sliders.get(index).getValue() - configured[index]) < 0.001F,
                        "Legacy advanced entries do not change ordinary " + sliders.get(index).getRawName());
            }
            manager.saveCurrentConfig();
            check(read(target).getAsJsonObject("modules").getAsJsonObject("color_correction")
                            .getAsJsonObject("settings").keySet().equals(keys),
                    "Saving a legacy config removes obsolete advanced groups");
        } finally {
            for (int index = 0; index < sliders.size(); index++) sliders.get(index).setValue(previous.get(index));
        }
    }

    private static void lifecycleWiring() throws Exception {
        ClassNode main = bytecode("vorga/phazeclient/core/Main");
        var client = bytecode("vorga/phazeclient/core/client/ClientMain");
        check(main.methods.stream().flatMap(m -> calls(m.instructions.toArray()).stream()).anyMatch(call ->
                        call.owner.equals("vorga/phazeclient/core/ShutdownSteps") && call.name.equals("stop"))
                        && client.methods.stream().flatMap(m -> calls(m.instructions.toArray()).stream()).anyMatch(call ->
                        call.owner.equals(main.name) && call.name.equals("registerClientCleanup")),
                "client cleanup participates in the main profile shutdown barrier");
        long hooks = main.methods.stream().flatMap(method -> calls(method.instructions.toArray()).stream())
                .filter(call -> call.owner.equals("java/lang/Runtime") && call.name.equals("addShutdownHook")).count();
        check(hooks == 1, "Main registers only one JVM config safety net");
        long finalSaves = main.methods.stream().flatMap(method -> calls(method.instructions.toArray()).stream())
                .filter(call -> call.owner.equals(CONFIG_MANAGER) && call.name.equals("saveOnShutdown")).count();
        long barriers = main.methods.stream().flatMap(method -> calls(method.instructions.toArray()).stream())
                .filter(call -> call.owner.equals(CONFIG_MANAGER) && call.name.equals("finishPendingOnExit")).count();
        check(finalSaves == 1 && barriers == 1,
                "only CLIENT_STOPPING takes a final snapshot, the JVM hook only waits for detached work");
        List<String> saves = main.methods.stream().flatMap(method -> calls(method.instructions.toArray()).stream())
                .filter(call -> call.owner.equals(CONFIG_MANAGER)).map(call -> call.name).toList();
        check(saves.contains("beginShutdown"), "normal shutdown queues the final snapshot before waiting for disk");
        check(saves.contains("requestAutoSave") && saves.contains("flushIfDirty") && !saves.contains("flushNow"),
                "Main batches module notifications and submits detached snapshots on the client tick");
        ClassNode manager = bytecode(CONFIG_MANAGER);
        check(saves.contains("open") && !saves.contains("getInstance") && manager.methods.stream()
                        .filter(m -> m.name.equals("getInstance")).flatMap(m -> calls(m.instructions.toArray()).stream())
                        .anyMatch(call -> call.owner.equals(main.name) && call.name.equals("getConfigManager")),
                "the compatibility accessor returns the profile coordinator owned by the accepted entry point");
        check(manager.methods.stream().flatMap(m -> java.util.Arrays.stream(m.instructions.toArray()))
                        .filter(org.objectweb.asm.tree.InvokeDynamicInsnNode.class::isInstance)
                        .map(org.objectweb.asm.tree.InvokeDynamicInsnNode.class::cast)
                        .flatMap(call -> java.util.Arrays.stream(call.bsmArgs))
                        .noneMatch(arg -> arg instanceof org.objectweb.asm.Handle handle
                                && handle.getOwner().equals("net/minecraft/util/thread/ThreadExecutor")),
                "the owner callback cannot introduce a ThreadExecutor method handle into profile code");
        for (String methodName : List.of("saveSnapshot", "export")) {
            var method = manager.methods.stream().filter(m -> m.name.equals(methodName)).findFirst().orElseThrow();
            check(calls(method.instructions.toArray()).stream().anyMatch(call -> call.owner.equals(CONFIG_MANAGER)
                            && call.name.equals("buildCurrentConfigJson")), methodName + " reuses the shared snapshot builder");
        }
        String serializer = "vorga/phazeclient/implement/config/SettingSerializer";
        for (String type : List.of("profile/MenuProfileManager", "ModuleClipboard")) {
            ClassNode adapter = bytecode("vorga/phazeclient/implement/menu/" + type);
            List<String> methods = adapter.methods.stream().flatMap(m -> calls(m.instructions.toArray()).stream())
                    .filter(call -> call.owner.equals(serializer)).map(call -> call.name).toList();
            String reader = type.startsWith("profile/") ? "prepareFlat" : "preparePaste";
            check(methods.containsAll(List.of("markCurrent", "forDocument", "writeFlat", reader)),
                    type + " delegates both old and current formats to the shared serializer");
        }
    }

    private static List<MethodInsnNode> calls(AbstractInsnNode[] instructions) {
        List<MethodInsnNode> calls = new ArrayList<>();
        for (AbstractInsnNode instruction : instructions) if (instruction instanceof MethodInsnNode call) calls.add(call);
        return calls;
    }

    private static ClassNode bytecode(String name) throws Exception {
        ClassNode node = new ClassNode();
        try (InputStream input = ConfigPersistenceChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class " + name);
            new ClassReader(input).accept(node, 0);
        }
        return node;
    }

    private static JsonObject read(Path path) throws Exception {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static JsonObject decode(String share) throws Exception {
        check(share != null && share.startsWith("PHAZE1:"), "portable prefix retained");
        byte[] gzip = Base64.getDecoder().decode(share.substring("PHAZE1:".length()));
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(gzip))) {
            return JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static long dirtyAt(ConfigManager manager) throws Exception {
        Field field = ConfigManager.class.getDeclaredField("dirtyAt");
        field.setAccessible(true);
        return field.getLong(manager);
    }

    private static void ageDirty(ConfigManager manager) throws Exception {
        Field field = ConfigManager.class.getDeclaredField("dirtyAt");
        field.setAccessible(true);
        field.setLong(manager, System.currentTimeMillis() - 300L);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for test coordination");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static final class OfflineModule extends Module {
        private OfflineModule() { super("config_test", ModuleCategory.OTHER); }
        @Override public void setState(boolean enabled) { state = enabled; }
    }

    private static final class Fixture {
        private final OfflineModule module = new OfflineModule();
        private final BooleanSetting bool = new BooleanSetting("Boolean", "").setValue(false);
        private final TextSetting text = new TextSetting("Text", "").setText("default");

        private Fixture() {
            bool.setValue(true);
            text.setText("hello /world");
            MultiColorSetting palette = new MultiColorSetting("MultiColor", "").colors("One", "Two")
                    .defaultColors(0xFF123456, 0xFFABCDEF);
            palette.setSelectedColorIndex(1);
            ItemPickerSetting item = new ItemPickerSetting("Item", "", 0x123456);
            item.setSerializedState(true, "minecraft:stone", "Stone Name", "Stone", false, 0x654321);
            module.setup(bool, new ValueSetting("Value", "").range(0, 10).setValue(3.5F), text,
                    new BindSetting("Bind", "").setKey(65), new ColorSetting("Color", "").value(0xFF654321),
                    new SelectSetting("Select", "").value("A", "B").selected("B"),
                    new MultiSelectSetting("MultiSelect", "").value("A", "B", "C").selected("A", "C"), palette,
                    new GroupSetting("Group", "").setValue(true).settings(new GroupSetting("Nested", "").setValue(true)
                            .settings(new BooleanSetting("Child", "").setValue(true))),
                    item, new ItemPickerSetting("EmptyItem", "", 0), new SectionSetting("UI only"));
        }
    }
}
