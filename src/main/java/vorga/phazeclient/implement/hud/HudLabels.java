package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.implement.features.modules.hud.CpsHud;
import vorga.phazeclient.implement.features.modules.hud.DayCounterHud;
import vorga.phazeclient.implement.features.modules.hud.SessionTimeHud;
import vorga.phazeclient.implement.features.modules.hud.TimeHud;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Render-thread display values. A composition may reuse a label, never a timer-delayed sample. */
final class HudLabels {
    private static final DateTimeFormatter CLOCK_24 = DateTimeFormatter.ofPattern("H:mm", Locale.US);
    private static final DateTimeFormatter CLOCK_24_SECONDS = DateTimeFormatter.ofPattern("H:mm:ss", Locale.US);
    private static final DateTimeFormatter CLOCK_12 = DateTimeFormatter.ofPattern("h:mm", Locale.US);
    private static final DateTimeFormatter CLOCK_12_SECONDS = DateTimeFormatter.ofPattern("h:mm:ss", Locale.US);
    private static final DateTimeFormatter CLOCK_12_AM_PM = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
    private static final DateTimeFormatter CLOCK_12_SECONDS_AM_PM = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US);

    private String fpsText, cpsText, dayText, clockText, sessionText, sessionFormat;
    private int frames, left, right, clockUnit;
    private boolean reverseFps, reverseDay, cpsLabel, reverseCps, colored;
    private long days, elapsedUnit;
    private TimeHud.Phase phase;
    private DateTimeFormatter clockFormat;

    boolean fpsChanged(int value, boolean reverse) {
        return fpsText == null || frames != value || reverseFps != reverse;
    }

    String fps(int value, boolean reverse) {
        if (fpsChanged(value, reverse)) {
            frames = value;
            reverseFps = reverse;
            fpsText = reverse ? value + " FPS" : "FPS: " + value;
        }
        return fpsText;
    }

    boolean cpsChanged(CpsHud hud, HudClicks clicks) {
        return cpsText == null || left != clicks.left(hud.ignoreCancelledClicks.isValue())
                || right != (hud.rightClickCps.isValue() ? clicks.right() : -1)
                || cpsLabel != hud.showCpsText.isValue() || reverseCps != hud.reverseText.isValue();
    }

    String cps(CpsHud hud, HudClicks clicks) {
        int l = clicks.left(hud.ignoreCancelledClicks.isValue());
        int r = hud.rightClickCps.isValue() ? clicks.right() : -1;
        boolean label = hud.showCpsText.isValue(), reverse = hud.reverseText.isValue();
        if (cpsText == null || left != l || right != r || cpsLabel != label || reverseCps != reverse) {
            left = l;
            right = r;
            cpsLabel = label;
            reverseCps = reverse;
            cpsText = hud.formatCounts(l, r);
        }
        return cpsText;
    }

    private static long dayNumber(MinecraftClient client, DayCounterHud hud) {
        if (client.world == null) return 0;
        long ticks = hud.useWorldTime.isValue() ? client.world.getTimeOfDay() : client.world.getTime();
        return Math.max(0L, ticks / 24000L) + 1;
    }

    boolean dayChanged(MinecraftClient client, DayCounterHud hud) {
        return dayText == null || days != dayNumber(client, hud) || reverseDay != hud.reverseOrder.isValue();
    }

    String day(MinecraftClient client, DayCounterHud hud) {
        long value = dayNumber(client, hud);
        boolean reverse = hud.reverseOrder.isValue();
        if (dayText == null || days != value || reverseDay != reverse) {
            days = value;
            reverseDay = reverse;
            dayText = reverse ? "Day: " + value : value + (value == 1 ? " Day" : " Days");
        }
        return dayText;
    }

    private long clockSecond;
    private LocalTime localTime;

    LocalTime clock(long nowMs) {
        long second = Math.floorDiv(nowMs, 1000L);
        if (localTime == null || clockSecond != second) {
            localTime = LocalTime.ofInstant(Instant.ofEpochSecond(second), ZoneId.systemDefault());
            clockSecond = second;
        }
        return localTime;
    }

    boolean timeChanged(TimeHud hud, MinecraftClient client, long nowMs) {
        if (clockText == null || (hud.showPhase.isValue() && client.world != null
                ? hud.phaseForTime(client.world.getTimeOfDay()) : null) != phase) return true;
        return clock(nowMs).toSecondOfDay() / (hud.showSeconds.isValue() ? 1 : 60) != clockUnit;
    }

    String time(TimeHud hud, MinecraftClient client) {
        TimeHud.Phase current = hud.showPhase.isValue() && client.world != null
                ? hud.phaseForTime(client.world.getTimeOfDay()) : null;
        return time(clock(System.currentTimeMillis()), hud.hour24.isValue(), hud.showSeconds.isValue(), hud.showAmPm.isValue(),
                current, hud.colorPhase.isValue());
    }

    String time(LocalTime now, boolean hour24, boolean seconds, boolean amPm, TimeHud.Phase current, boolean color) {
        int unit = now.toSecondOfDay() / (seconds ? 1 : 60);
        DateTimeFormatter formatter = hour24 ? (seconds ? CLOCK_24_SECONDS : CLOCK_24)
                : amPm ? (seconds ? CLOCK_12_SECONDS_AM_PM : CLOCK_12_AM_PM)
                : (seconds ? CLOCK_12_SECONDS : CLOCK_12);
        if (clockText == null || unit != clockUnit || clockFormat != formatter || phase != current || colored != color) {
            clockUnit = unit;
            clockFormat = formatter;
            phase = current;
            colored = color;
            clockText = now.format(formatter);
            if (phase != null) clockText += " " + (color ? phase.colorCode + phase.label + "§r" : phase.label);
        }
        return clockText;
    }

    boolean sessionChanged(SessionTimeHud hud, long nowMs) {
        String format = hud.displayOption.getSelected();
        return !format.equals(sessionFormat)
                || sessionUnit(Math.max(0, nowMs - hud.getSessionStartMs()), format) != elapsedUnit;
    }

    String session(SessionTimeHud hud, long nowMs) {
        return session(Math.max(0, nowMs - hud.getSessionStartMs()), hud.displayOption.getSelected());
    }

    String session(long elapsed, String format) {
        long unit = sessionUnit(elapsed, format);
        if (sessionText == null || elapsedUnit != unit || !format.equals(sessionFormat)) {
            elapsedUnit = unit;
            sessionFormat = format;
            sessionText = SessionTimeHud.formatDuration(elapsed, format);
        }
        return sessionText;
    }

    static boolean showsMillis(String format) {
        return sessionUnit(0, format) != sessionUnit(1, format);
    }

    // Use the first millisecond of each display bucket so that changing precision cannot alias.
    static long sessionUnit(long ms, String format) {
        return switch (format) {
            case "12:34", "12 : 34", "12h 34m" -> ms / 60000 * 60000;
            case "12:34:56", "12 : 34 : 56", "12h 34m 56s", "Dynamic" -> ms / 1000 * 1000;
            case "Dynamic Compact" -> ms < 60000 ? (ms + 50) / 100 * 100 - 50
                    : ms < 3600000 ? ms / 1000 * 1000
                    : ms < 86400000 ? ms / 60000 * 60000 : ms / 3600000 * 3600000;
            default -> ms; // millisecond formats and future formats with unknown precision
        };
    }
}
