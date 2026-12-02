package vorga.phazeclient.api.system.discord;

import vorga.phazeclient.base.util.Lang;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Pure offline localization checks; compile with Lang and DiscordPresenceRenderer only. */
public final class DiscordRpcLocalizationChecks {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[^{}]*}");
    private static int checks;

    public static void main(String[] args) throws IOException {
        String previousLocale = Lang.getActive();
        try {
            labelsAndValues();
            descriptions(args.length == 0 ? Path.of(".") : Path.of(args[0]));
            canonicalStrings();
            System.out.println("Discord RPC localization checks passed: " + checks);
        } finally {
            Lang.setActive(previousLocale);
        }
    }

    private static void labelsAndValues() {
        Map<String, String> labels = Map.ofEntries(
                Map.entry("Context", "Контекст"), Map.entry("Details", "Детали"),
                Map.entry("State", "Состояние"), Map.entry("Server", "Сервер"),
                Map.entry("Singleplayer", "Одиночная игра"), Map.entry("Menu", "Меню"),
                Map.entry("General", "Общие"), Map.entry("Privacy", "Приватность"),
                Map.entry("Show Server Name", "Показывать имя сервера"),
                Map.entry("Show World Name", "Показывать название мира"),
                Map.entry("Show Coordinates", "Показывать координаты"),
                Map.entry("Timestamp", "Время"), Map.entry("Elapsed Time", "Прошедшее время"),
                Map.entry("Session", "Сессия"), Map.entry("World", "Мир"), Map.entry("Off", "Выкл"));
        labels.forEach(DiscordRpcLocalizationChecks::translation);
    }

    private static void descriptions(Path root) throws IOException {
        String moduleSource = Files.readString(root.resolve(
                "src/main/java/vorga/phazeclient/implement/features/modules/other/DiscordRpc.java"));
        Map<String, String> descriptions = Map.of(
                "Discord Rich Presence: separate menu, singleplayer and server templates",
                "Discord Rich Presence: отдельные шаблоны для меню, одиночной игры и сервера",
                "Choose which Discord status templates to edit.",
                "Выберите шаблоны статуса Discord для редактирования.",
                "Allow {server} and {server_name} to include server information. When OFF, their values are empty.",
                "Разрешить {server} и {server_name} отображать сведения о сервере. Если выключено, их значения пусты.",
                "Allow {world_name} to include your singleplayer save name.",
                "Разрешить {world_name} отображать название сохранения одиночной игры.",
                "Allow {x}, {y} and {z} to include your position.",
                "Разрешить {x}, {y} и {z} отображать ваши координаты.",
                "Session: time since the client launched. World: resets when you join a world. Off: no elapsed badge.",
                "Сессия: время с запуска клиента. Мир: отсчёт сбрасывается при входе в мир. Выкл: не показывать прошедшее время.");
        descriptions.forEach((english, russian) -> {
            check(moduleSource.contains("\"" + english + "\""), "current module description: " + english);
            translation(english, russian);
        });

        List<String> tokens = DiscordPresenceRenderer.TOKENS;
        check(tokens.size() == 19, "all 19 advertised tokens");
        List<String> names = tokens.stream().map(token -> token.substring(1, token.length() - 1)).toList();
        check(names.equals(names.stream().sorted().toList()), "tokens are alphabetical");
        String tokenList = String.join(", ", tokens);
        String englishPrefix = "Tab inside {} - variables. Shift+Tab - previous. Available: ";
        String englishSuffix = ". Fallback: {ping|--}. World name and coordinates require the Privacy options.";
        String settingSource = Files.readString(root.resolve(
                "src/main/java/vorga/phazeclient/api/feature/module/setting/implement/DiscordTemplateSetting.java"));
        check(settingSource.contains("\"" + englishPrefix + "\""), "current Tab hint prefix");
        check(settingSource.contains("String.join(\", \", DiscordPresenceRenderer.TOKENS)"), "hint uses advertised tokens");
        check(settingSource.contains("\"" + englishSuffix + "\""), "current Tab hint suffix");
        translation(englishPrefix + tokenList + englishSuffix,
                "Tab внутри {} - переменные. Shift+Tab - предыдущая. Доступны: " + tokenList
                        + ". Запасное значение: {ping|--}. Название мира и координаты требуют включения опций в разделе «Приватность».");
        Lang.setActive(Lang.RU);
        for (String token : tokens) equal(Lang.translate(token), token, "literal token: " + token);
    }

    private static void canonicalStrings() {
        Lang.setActive(Lang.RU);
        for (String text : List.of("Discord RPC", "Phaze Client", "discord_rpc", "Menu Details", "Menu State",
                "Singleplayer Details", "Singleplayer State", "Playing on {server}", "In {dimension} as {player}",
                "In the main menu", "Playing Phaze Client", "Playing Singleplayer", "{ping|--}", "Hide In Menus")) {
            equal(Lang.translate(text), text, "canonical string remains unchanged: " + text);
        }
        equal(Lang.translate(null), null, "null input");
        equal(Lang.translate(""), "", "empty input");
        Lang.setActive("unsupported-locale");
        equal(Lang.translate("Context"), "Context", "unsupported locale falls back to English");
    }

    private static void translation(String english, String russian) {
        Lang.setActive(Lang.EN);
        equal(Lang.translate(english), english, "English: " + english);
        Lang.setActive(Lang.RU);
        String actual = Lang.translate(english);
        equal(actual, russian, "Russian: " + english);
        if (english.contains("{")) {
            equal(PLACEHOLDER.matcher(actual).results().map(match -> match.group()).toList(),
                    PLACEHOLDER.matcher(english).results().map(match -> match.group()).toList(),
                    "placeholders and their order: " + english);
        }
    }

    private static void equal(Object actual, Object expected, String message) {
        check(java.util.Objects.equals(actual, expected), message + ": expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
