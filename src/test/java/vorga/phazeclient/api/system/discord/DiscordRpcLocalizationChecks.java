package vorga.phazeclient.api.system.discord;

import vorga.phazeclient.base.util.Lang;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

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
        translation("setting.context", "Context", "Контекст");
        translation("setting.details", "Details", "Детали");
        translation("setting.state", "State", "Состояние");
        translation("setting.server", "Server", "Сервер");
        translation("setting.singleplayer", "Singleplayer", "Одиночная игра");
        translation("setting.menu", "Menu", "Меню");
        translation("setting.general", "General", "Общие");
        translation("setting.privacy", "Privacy", "Приватность");
        translation("setting.show_server_name", "Show Server Name", "Показывать имя сервера");
        translation("setting.show_world_name", "Show World Name", "Показывать название мира");
        translation("setting.show_coordinates", "Show Coordinates", "Показывать координаты");
        translation("setting.timestamp", "Timestamp", "Время");
        translation("setting.elapsed_time", "Elapsed Time", "Прошедшее время");
        translation("setting.session", "Session", "Сессия");
        translation("setting.world", "World", "Мир");
        translation("setting.off", "Off", "Выкл");
    }

    private static void descriptions(Path root) throws IOException {
        String moduleSource = Files.readString(root.resolve(
                "src/main/java/vorga/phazeclient/implement/features/modules/integration/DiscordRpc.java"));
        Map.of(
                "setting.description.discord_rpc",
                "Discord Rich Presence: отдельные шаблоны для меню, одиночной игры и сервера",
                "control.discord_rpc.context.description",
                "Выберите шаблоны статуса Discord для редактирования.",
                "control.discord_rpc.show_server_name.description",
                "Разрешить {server} и {server_name} отображать сведения о сервере. Если выключено, их значения пусты.",
                "control.discord_rpc.show_world_name.description",
                "Разрешить {world_name} отображать название сохранения одиночной игры.",
                "control.discord_rpc.show_coordinates.description",
                "Разрешить {x}, {y} и {z} отображать ваши координаты.",
                "control.discord_rpc.elapsed_time.description",
                "Сессия: время с запуска клиента. Мир: отсчёт сбрасывается при входе в мир. Выкл: не показывать прошедшее время.").forEach((key, russian) -> {
            Lang.setActive(Lang.EN);
            String english = Lang.t(key);
            check(moduleSource.contains("\"" + english + "\""), "current module description: " + key);
            translation(key, english, russian);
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
        translation("setting.description.discord_rpc.template", englishPrefix + tokenList + englishSuffix,
                "Tab внутри {} - переменные. Shift+Tab - предыдущая. Доступны: " + tokenList
                        + ". Запасное значение: {ping|--}. Название мира и координаты требуют включения опций в разделе «Приватность».");
        Lang.setActive(Lang.RU);
        for (String token : tokens) equal(Lang.t(token), token, "literal token: " + token);
    }

    private static void canonicalStrings() {
        Lang.setActive(Lang.RU);
        for (String text : List.of("Discord RPC", "Phaze Client", "discord_rpc", "Menu Details", "Menu State",
                "Singleplayer Details", "Singleplayer State", "Playing on {server}", "In {dimension} as {player}",
                "In the main menu", "Playing Phaze Client", "Playing Singleplayer", "{ping|--}", "Hide In Menus")) {
            equal(Lang.t(text), text, "canonical string remains unchanged: " + text);
        }
        equal(Lang.t(null), null, "null input");
        equal(Lang.t(""), "", "empty input");
        Lang.setActive("unsupported-locale");
        equal(Lang.t("setting.context"), "Context", "unsupported locale falls back to English");
    }

    private static void translation(String key, String english, String russian) {
        Lang.setActive(Lang.EN);
        equal(Lang.t(key), english, "English: " + english);
        Lang.setActive(Lang.RU);
        String actual = Lang.t(key);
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
