package vorga.phazeclient.implement.messenger;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only plain, undecorated scoreboard text crosses the Minecraft adapter. */
enum MessengerRealm {
    FUNTIME, HOLYWORLD;

    private static final Pattern FUNTIME_LINE = Pattern.compile("Анархия\\s*[-–—#№:]?\\s*(\\d{1,4})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern HOLYWORLD_LINE = Pattern.compile(
            "(\\p{L}{3,16})\\s*(\\(\\s*\\d{1,2}(?:\\.\\d{1,2}){0,2}\\s*\\))?\\s*#\\s*(\\d{1,4})",
            Pattern.UNICODE_CHARACTER_CLASS);

    static MessengerRealm forHost(String host) {
        if (host == null || host.isEmpty()) return null;
        for (String segment : host.split("\\.")) {
            switch (segment) {
                case "funtime" -> {
                    return FUNTIME;
                }
                case "holyworld", "hollyworld" -> {
                    return HOLYWORLD;
                }
                default -> {
                }
            }
        }
        return null;
    }

    String parse(String line) {
        if (line == null || line.isEmpty()) return null;
        if (this == FUNTIME) {
            Matcher matcher = FUNTIME_LINE.matcher(line);
            return matcher.find() ? valid("Анархия " + Integer.parseInt(matcher.group(1))) : null;
        }
        Matcher matcher = HOLYWORLD_LINE.matcher(line);
        if (!matcher.find()) return null;
        String version = matcher.group(2) == null ? "" : matcher.group(2).replaceAll("\\s+", "");
        return valid(matcher.group(1) + version + " #" + Integer.parseInt(matcher.group(3)));
    }

    private static String valid(String label) {
        return MessengerWorldKeys.isValidLabel(label) ? label : null;
    }
}
