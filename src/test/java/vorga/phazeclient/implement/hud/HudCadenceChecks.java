package vorga.phazeclient.implement.hud;

import java.time.LocalTime;
import vorga.phazeclient.implement.features.modules.hud.*;

public final class HudCadenceChecks {
    private static int checks;

    public static void main(String[] args) {
        var labels = new HudLabels();
        check(labels.fpsChanged(0, false), "zero FPS is a valid initial sample");
        String first = labels.fps(800, false);
        for (int i = 0; i < 800; ++i) {
            check(!labels.fpsChanged(800, false) && first == labels.fps(800, false), "reuse published label");
        }
        check(labels.fpsChanged(799, false) && labels.fps(799, false).equals("FPS: 799"), "no second timer");
        check(labels.fpsChanged(799, true) && labels.fps(799, true).equals("799 FPS"), "reverse label");
        var clicks = new HudClicks();
        var cps = CpsHud.getInstance();
        labels.cps(cps, clicks);
        clicks.update(true, false, true, false, 1);
        check(labels.cpsChanged(cps, clicks), "click invalidates label");
        check(labels.cps(cps, clicks).equals(cps.formatCounts(1, 0)), "unchanged CPS format");
        clicks.update(false, false, true, false, 1_000_000_002L);
        check(labels.cpsChanged(cps, clicks), "click expiration invalidates label");
        var second = labels.clock(123_000L);
        check(second == labels.clock(123_999L), "all compositions reuse a civil second");
        check(labels.clock(124_000L).equals(second.plusSeconds(1)), "clock boundary");
        check(labels.clock(123_001L).equals(second), "clock rollback");
        var now = LocalTime.of(23, 59, 40);
        String time = labels.time(now, true, false, false, null, false);
        check(time == labels.time(now.plusSeconds(19), true, false, false, null, false), "same minute");
        check(labels.time(now.plusSeconds(20), true, false, false, null, false).equals("0:00"), "midnight");
        check(labels.time(now, false, true, true, TimeHud.Phase.DAY, false).equals("11:59:40 PM Day"), "12h clock");
        check(labels.time(now, false, true, true, TimeHud.Phase.DUSK, true).contains("Dusk"), "phase and color");
        for (String format : SessionTimeHud.durationFormats()) {
            check(HudLabels.showsMillis(format) == !SessionTimeHud.formatDuration(0, format)
                    .equals(SessionTimeHud.formatDuration(1, format)), "precision " + format);
            for (long pivot : new long[]{50, 150, 999, 59500, 59950, 60000, 3600000, 86400000}) {
                for (long ms = pivot - 5; ms < pivot + 6; ++ms) {
                    check(labels.session(ms, format).equals(SessionTimeHud.formatDuration(ms, format)), format + " at " + ms);
                }
            }
        }
        var demand = new HudCadence();
        demand.begin();
        demand.include(FpsHud.getInstance(), false);
        demand.include(cps, false);
        check(demand.eventsOnly(true, false, 0), "two event sources can sleep");
        check(!demand.eventsOnly(false, false, 0) && !demand.eventsOnly(true, true, 0), "editor and blur stay live");
        demand.settingsChanged();
        check(!demand.eventsOnly(true, false, 0) && !demand.eventsOnly(true, false, 99_999_999L)
                && demand.eventsOnly(true, false, 100_000_000L), "style boost expires");
        demand.include(FpsHud.getInstance(), true);
        check(!demand.eventsOnly(true, false, 100_000_001L), "color transition keeps static labels awake");
        var tint = new HudColorTransition();
        tint.sample(0xFF000000, 0);
        int intermediate = tint.sample(0xFFFFFFFF, 50_000_000_000L);
        check(tint.active() && intermediate != 0xFFFFFFFF && intermediate != 0xFF000000, "wake from idle without a jump");
        for (var module : new RectHudModule[]{MinimapHud.getInstance(), MovementSpeedHud.getInstance(),
                PaperDoll.getInstance(), DirectionHud.getInstance(), SprintHud.getInstance()}) {
            demand.begin();
            demand.include(module, false);
            check(!demand.eventsOnly(true, false, 101_000_000L), "motion stays live for " + module.getClass());
        }
        demand.begin();
        demand.include(FpsHud.getInstance(), false);
        check(demand.eventsOnly(true, false, 0), "hidden motion no longer drives captures");
        System.out.println("HUD cadence checks passed: " + checks);
    }

    private static void check(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }
}
