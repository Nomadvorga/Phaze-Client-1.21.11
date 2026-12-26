package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

import java.util.Locale;

public final class SessionTimeHud extends RectHudModule {
    private static final SessionTimeHud INSTANCE = new SessionTimeHud();
    private static final long SESSION_START_MS = System.currentTimeMillis();
    public long getSessionStartMs() { return SESSION_START_MS; }

    public final SectionSetting sessionSection = new SectionSetting("Session");
    public final SelectSetting displayOption = new SelectSetting("Display Option", "Session time format")
            .value(durationFormats())
            .selected("12:34:56");

    public static String[] durationFormats() {
        return new String[] {"12:34:56", "12:34", "12:34:56.789", "12:34:56:789",
                "12 : 34 : 56", "12 : 34", "12 : 34 : 56 . 789", "12 : 34 : 56 : 789",
                "12h 34m", "12h 34m 56s", "12h 34m 56s 789ms", "123.456s", "12345ms",
                "Dynamic", "Dynamic Compact"};
    }

    public static String formatDuration(long elapsedMillis, String format) {
        long elapsed = Math.max(0, elapsedMillis);
        long totalSeconds = elapsed / 1000, totalHours = totalSeconds / 3600;
        long days = totalHours / 24, hours = totalHours % 24, minutes = totalSeconds / 60 % 60;
        long seconds = totalSeconds % 60, millis = elapsed % 1000;
        if ("Dynamic".equals(format)) {
            return (days > 0 ? days + "d " : "") + (totalHours > 0 ? hours + "h " : "")
                    + (totalSeconds >= 60 ? minutes + "m " : "") + seconds + "s";
        }
        if ("Dynamic Compact".equals(format)) {
            if (days > 0) return days + "d" + hours + "h";
            if (hours > 0) return hours + "h" + minutes + "m";
            if (minutes > 0) return minutes + "m" + seconds + "s";
            return String.format(Locale.ROOT, "%.1fs", elapsed / 1000.0);
        }
        if ("12345ms".equals(format)) return elapsed + "ms";
        if ("123.456s".equals(format)) return String.format(Locale.ROOT, "%d.%03ds", totalSeconds, millis);
        // Preserve elapsed hours across midnight, including sessions lasting more than one day.
        String pattern = switch (format) {
            case "12:34" -> "%02d:%02d";
            case "12:34:56.789" -> "%02d:%02d:%02d.%03d";
            case "12:34:56:789" -> "%02d:%02d:%02d:%03d";
            case "12 : 34 : 56" -> "%02d : %02d : %02d";
            case "12 : 34" -> "%02d : %02d";
            case "12 : 34 : 56 . 789" -> "%02d : %02d : %02d . %03d";
            case "12 : 34 : 56 : 789" -> "%02d : %02d : %02d : %03d";
            case "12h 34m" -> "%dh %dm";
            case "12h 34m 56s" -> "%dh %dm %ds";
            case "12h 34m 56s 789ms" -> "%dh %dm %ds %03dms";
            default -> "%02d:%02d:%02d";
        };
        return String.format(Locale.ROOT, pattern, totalHours, minutes, seconds, millis);
    }

    public static SessionTimeHud getInstance() {
        return INSTANCE;
    }

    private SessionTimeHud() {
        super("session_time_hud", "Session Time", 22.0f, 476.0f, 1.0f);
        setupTextPanel(60, 80, 120);
        displayOption.setFullWidth(true);
        setup(sessionSection, displayOption);
    }

    @Override
    public String getIcon() {
        return "session_time.png";
    }

    @Override
    public String getDescription() {
        return "Shows current session duration";
    }

    @Override
    public float getIconSize() {
        return 24.0F;
    }
}
