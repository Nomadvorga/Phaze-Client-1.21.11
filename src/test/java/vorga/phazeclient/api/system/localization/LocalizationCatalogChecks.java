package vorga.phazeclient.api.system.localization;

import com.google.gson.stream.JsonReader;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.SettingRepository;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

public final class LocalizationCatalogChecks {
    private static final Pattern ID = Pattern.compile("[a-z0-9_]+(?:\\.[a-z0-9_]+)*");
    private static final Pattern TOKEN = Pattern.compile("%(?:\\d+\\$)?(?:\\.\\d+)?[dsf]|\\{[^{}]*}");
    private static int checks;

    public static void main(String[] args) throws IOException {
        String previous = Lang.getActive();
        try {
            verifyCatalogs();
            verifyLegacyLabels();
            verifyFallback();
            verifySettingPresentationKeys();
            verifyRegistration();
            verifyOptions();
            reject("{\"id\":\"one\",\"id\":\"two\"}");
            reject("{\"id\":123}");
            reject("{\"id\":null}");
            reject("{\" \":\"value\"}");
            reject("{} {}");
        } finally {
            Lang.setActive(previous);
        }
        System.out.println("Client localization catalog checks passed: " + checks);
    }

    private static void verifyCatalogs() throws IOException {
        Map<String, String> en = LocalizationManager.readCatalog("en_us");
        Map<String, String> ru = LocalizationManager.readCatalog("ru_ru");
        equal(en.keySet(), ru.keySet(), "catalog IDs");
        Set<String> labels = new HashSet<>();
        Lang.setActive(Lang.EN);
        for (var pair : en.entrySet()) {
            String id = pair.getKey();
            String text = pair.getValue();
            equal(ID.matcher(id).matches(), true, id);
            equal(Lang.t(id), text, id);
            equal(tokens(text), tokens(ru.get(id)), id);
            if (id.startsWith("setting.")) {
                equal(labels.add(text), true, "ambiguous legacy label " + text);
                equal(Lang.translate(text), text, id);
            }
        }
        Lang.setActive(Lang.RU);
        ru.forEach((id, text) -> {
            equal(Lang.t(id), text, id);
            if (id.startsWith("setting.")) equal(Lang.translate(en.get(id)), text, id);
        });
        equal(LocalizationManager.getInstance().get("ui.key"), "Клавиша", "binding language");
        equal(Lang.t("trap_timer.middle"), " ", "significant whitespace");
        equal(Lang.t("item.minecraft.golden_helmet"), "Золотой шлем", "offline item fallback");
    }

    private static List<String> tokens(String value) {
        return TOKEN.matcher(value).results().map(MatchResult::group).toList();
    }

    private static void verifyLegacyLabels() {
        Lang.setActive(Lang.RU);
        Map.of("Custom", "Кастом", "General", "Общие", "Vanilla", "Ванилла",
                "Fill Color", "Цвет заполнения", "Trap Name", "Имя «Трапка»", "Motion Blur", "Размытие движения",
                "Search...", "Поиск...", "Sound Volume", "Громкость", "Sound volume", "Громкость звука",
                "Bind 8 Key", "Бинд 8 - клавиша").forEach((label, value) -> equal(Lang.translate(label), value, label));
        equal(Lang.translate("updates.title"), "updates.title", "message IDs are not English labels");
        equal(Lang.t("General"), "General", "English labels are not message IDs");
        equal(Lang.t("setting.general"), "Общие", "direct ID lookup");
    }

    private static void verifyFallback() {
        LocalizationManager partial = new LocalizationManager(
                Map.of("title", "Title", "setting.command", "Command", "control.example.command.name", "Command"),
                Map.of("setting.command", "Команда", "control.example.command.name", "Текст команды"));
        partial.setActive(Lang.RU);
        equal(partial.get("title"), "Title", "missing Russian entry");
        equal(partial.getOrDefault("title", "Local title"), "Title", "prefer catalog English to fallback text");
        equal(partial.get("control.example.command.name"), "Текст команды", "context-specific label");
        equal(partial.translate("Command"), "Команда", "contextual keys cannot alter legacy translations");
        equal(partial.get("missing"), "missing", "unknown ID");
        equal(partial.translate("Label"), "Label", "unknown label");
        equal(partial.translate(null), null, "null label");
        equal(partial.get(null), null, "null ID");
        var labels = new java.util.HashMap<>(Map.of("setting.one", "Same", "setting.two", "Same"));
        var translations = new java.util.HashMap<>(Map.of("setting.one", "Первое", "setting.two", "Второе"));
        var ambiguous = new LocalizationManager(labels, translations);
        labels.clear();
        translations.clear();
        ambiguous.setActive(Lang.RU);
        equal(ambiguous.translate("Same"), "Same", "legacy lookup cannot choose between conflicting labels");
        equal(ambiguous.get("setting.two"), "Второе", "explicit context survives a legacy collision");
        equal(ambiguous.hasKey("setting.one"), true, "catalog snapshot owns its keys");
        Lang.setActive("unknown");
        equal(Lang.getActive(), Lang.EN, "unknown locale");
        equal(Lang.t("setting.general"), "General", "switch back to English");
    }

    private static void verifySettingPresentationKeys() {
        Setting enabled = new Setting("command_enabled", "Command", "Send a command after respawn");
        Setting command = new Setting("command_text", "Command", "Command text");
        enabled.setLocalizationKeys("control.auto_respawn.command_enabled.name", "control.auto_respawn.command_enabled.description");
        command.setLocalizationKeys("control.auto_respawn.command_text.name", "control.auto_respawn.command_text.description");
        equal(enabled.getConfigId(), "command_enabled", "explicit display IDs preserve config key");
        equal(command.getConfigId(), "command_text", "second display ID preserves config key");
        equal(command.getRawName(), "Command", "legacy lookup retains original label");
        command.setModuleContext("auto_respawn");
        try {
            command.setLocalizationKeys("control.other.name", null);
            throw new AssertionError("Registered control accepted replacement keys");
        } catch (IllegalStateException expected) {
            equal(command.getNameTranslationKey(), "control.auto_respawn.command_text.name", "preserve registered key");
        }
        Lang.setActive(Lang.RU);
        equal(enabled.getName(), "Отправлять команду", "same English label uses first contextual key");
        equal(command.getName(), "Текст команды", "same English label uses second contextual key");
        equal(enabled.getDescription(), "Отправлять заданную команду после возрождения", "contextual description key");
        Lang.setActive(Lang.EN);
        equal(enabled.getName(), "Run Command", "English contextual key");
        equal(command.getName(), "Command Text", "English contextual text label");
        Setting missing = new Setting("missing", "Fallback", "Fallback description");
        missing.setLocalizationKeys("control.missing.name", "control.missing.description");
        Lang.setActive(Lang.RU);
        equal(missing.getName(), "Fallback", "missing explicit setting key falls back to label");
        equal(missing.getDescription(), "Fallback description", "missing explicit description key falls back");
    }

    private static void verifyRegistration() {
        Lang.setActive(Lang.RU);
        var scale = new Setting("GUI Scale", "New fallback", "Different hint");
        new SettingRepository("themes") {}.setup(scale);
        equal(scale.getName(), "Масштаб интерфейса", "registration in Russian uses stable ID");
        equal(scale.getConfigId(), "GUI Scale", "profile ID preserved");
        equal(scale.getRawName(), "New fallback", "fallback available for legacy callers");
        Lang.setActive(Lang.EN);
        equal(scale.getName(), "GUI Scale", "English caption comes from the catalog");
        equal(scale.getDescription(), "Scale the entire Phaze GUI", "catalog hint independent of fallback");
        var outer = new Setting("Background", "Outer");
        var inner = new Setting("Background", "Inner");
        new SettingRepository("better_f3") {}.setup(outer, new GroupSetting("Game Info", "").settings(inner));
        equal(outer.getDescription(), "Draw a background behind each line", "scope overrides shared description");
        equal(inner.getDescription(), "Draw a background", "nested scope is distinct");
        var renamed = new Setting("Background", "New caption", "New hint");
        var foreign = new Setting("extension-id", "Background", "General");
        var slot = new vorga.phazeclient.api.feature.module.setting.implement.ItemPickerSetting("stable", "", 1)
                .rowLabel("setting.custom_item_slot_1", "New slot caption");
        var repository = new SettingRepository("extension") {};
        var differentCase = new Setting("background", "background", "General");
        repository.setup(renamed, foreign, slot, differentCase);
        Lang.setActive(Lang.RU);
        equal(renamed.getName(), Lang.t("setting.background"), "shared keys survive a fallback caption change");
        equal(differentCase.getDescription(), "General", "shared hints require the exact historical ID");
        equal(differentCase.getName(), "background", "lowercase extension ID is a separate token");
        equal(foreign.getName(), "Background", "foreign fallback is literal even when it matches an English label");
        equal(foreign.getDescription(), "General", "foreign hint never inherits an unrelated resource");
        equal(slot.getRowTitle(), Lang.t("setting.custom_item_slot_1"), "slot caption has an independent resource ID");
        equal(repository.getByConfigId("New caption") == null, true, "presentation cannot select a profile setting");
        equal(repository.getByConfigId("extension-id") == foreign, true, "exact profile ID lookup");
        Lang.setActive(Lang.EN);
        var custom = new Setting("background", "Third party title", "Third party description");
        new SettingRepository("addon") {}.setup(custom);
        equal(custom.getName(), "Third party title", "unrelated shared key cannot replace an explicit label");
        equal(custom.getDescription(), "Third party description", "unrelated shared hint cannot override fallback");
    }

    private static void verifyOptions() {
        Lang.setActive(Lang.RU);
        var alignment = new SelectSetting("Alignment", "").value("Left", "Right").selected("Right");
        var hand = new SelectSetting("Hand", "").value("Left", "Right").selected("Right");
        new SettingRepository("mouseclicker") {}.setup(alignment, hand);
        equal(alignment.getSelectedLocalized(), "Справа", "shared choice translation");
        equal(hand.getSelectedLocalized(), "Правая", "scoped hand translation");
        equal(hand.getListLocalized(), List.of("Левая", "Правая"), "scoped list in original order");
        equal(hand.getSerializedSelection(), "Right", "selection token is language independent");
        hand.restoreSelection("Unavailable");
        equal(hand.getSelectedLocalized(), "Правая", "unavailable single option shows localized default");
        equal(hand.getSerializedSelection(), "Unavailable", "unavailable profile value stays intact");
        var multi = new MultiSelectSetting("Options", "").value("Left", "Right", "RIGHT", "right!");
        multi.selected("Left");
        var dynamic = new SelectSetting("Files", "").dynamicValues(() -> List.of("Blue"), "Blue");
        var order = new SelectSetting("Порядок паков", "").value("Первый", "Последний").selected("Первый");
        order.setOptionLocalizationKey("Первый", "control.pack_display_hud.pack_order.option.first");
        new SettingRepository("example") {}.setup(multi, dynamic, order);
        equal(multi.getListLocalized(), List.of("Слева", "Справа", "RIGHT", "right!"), "exact shared keys only");
        var fromProfile = List.of("Right", "Future", "Left");
        multi.restoreSelection(fromProfile);
        equal(multi.getSelectedLocalized(), List.of("Справа", "Слева"), "only available options are displayed in profile order");
        equal(multi.getSelected(), List.of("Right", "Left"), "unknown options stay inactive");
        equal(multi.getSerializedSelection(), fromProfile, "unknown option retains its position in the profile");
        equal(dynamic.getSelectedLocalized(), "Blue", "dynamic resource names remain literal");
        equal(order.getSelectedLocalized(), "Первый", "explicit option in Russian");
        Lang.setActive(Lang.EN);
        equal(order.getSelectedLocalized(), "First", "explicit option follows locale changes");
        equal(order.getSerializedSelection(), "Первый", "legacy Cyrillic token preserved");
        equal(hand.getListLocalized(), List.of("Left", "Right"), "list follows locale changes");
        equal(multi.getSelectedLocalized(), List.of("Right", "Left"), "effective selection follows locale changes");
        equal(multi.getSerializedSelection(), fromProfile, "switching languages keeps the original selection");
        try {
            order.setOptionLocalizationKey("Первый", "control.invalid");
            throw new AssertionError("Registered option accepted a different translation key");
        } catch (IllegalStateException expected) {
            equal(order.getSelectedLocalized(), "First", "registered option remains bound");
        }
    }

    private static void reject(String json) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            LocalizationManager.readEntries(reader);
            throw new AssertionError("Accepted invalid translation document " + json);
        } catch (IOException expected) {
            checks++;
        }
    }

    private static void equal(Object actual, Object expected, String label) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError(label + " expected " + expected + ", got " + actual);
        }
        checks++;
    }
}
