package vorga.phazeclient.api.system.localization;

import com.google.gson.stream.JsonReader;
import vorga.phazeclient.base.util.Lang;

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
        LocalizationManager partial = new LocalizationManager(Map.of("title", "Title"), Map.of());
        partial.setActive(Lang.RU);
        equal(partial.get("title"), "Title", "missing Russian entry");
        equal(partial.get("missing"), "missing", "unknown ID");
        equal(partial.translate("Label"), "Label", "unknown label");
        equal(partial.translate(null), null, "null label");
        equal(partial.get(null), null, "null ID");
        Lang.setActive("unknown");
        equal(Lang.getActive(), Lang.EN, "unknown locale");
        equal(Lang.t("setting.general"), "General", "switch back to English");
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
