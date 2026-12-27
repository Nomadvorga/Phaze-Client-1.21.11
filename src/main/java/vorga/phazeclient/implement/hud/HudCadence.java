package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.implement.features.modules.hud.CpsHud;
import vorga.phazeclient.implement.features.modules.hud.DayCounterHud;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.SessionTimeHud;
import vorga.phazeclient.implement.features.modules.hud.TimeHud;

/** Aggregate visible demand without adding framebuffers or moving panels between layers. */
final class HudCadence {
    private boolean live, fps, cps, day, time, session;
    private long styleUpdatedAt;
    private boolean styleActive;
    private volatile boolean styleChanged;

    void settingsChanged() { styleChanged = true; }

    void begin() {
        live = fps = cps = day = time = session = false;
    }

    void include(RectHudModule panel, boolean animating) {
        live |= animating;
        if (panel instanceof FpsHud) fps = true;
        else if (panel instanceof CpsHud) cps = true;
        else if (panel instanceof DayCounterHud) day = true;
        else if (panel instanceof TimeHud) time = true;
        else if (panel instanceof SessionTimeHud timer) {
            session = true;
            // A one-millisecond display cannot drive an event on every monitor frame.
            live |= HudLabels.showsMillis(timer.displayOption.getSelected());
        } else live = true;
    }

    boolean eventsOnly(boolean world, boolean blur, long now) {
        if (styleChanged) {
            styleChanged = false;
            styleActive = true;
            styleUpdatedAt = now;
        }
        if (now - styleUpdatedAt >= 100_000_000L) styleActive = false;
        return world && !live && !blur && !styleActive;
    }

    boolean changed(MinecraftClient client, HudLabels labels, HudClicks clicks, boolean eventsOnly) {
        if (fps && labels.fpsChanged(client.getCurrentFps(), FpsHud.getInstance().reverseOrder.isValue())) return true;
        if (!eventsOnly) return false;
        if (cps && labels.cpsChanged(CpsHud.getInstance(), clicks)) return true;
        if (day && labels.dayChanged(client, DayCounterHud.getInstance())) return true;
        if (!time && !session) return false;
        long now = System.currentTimeMillis();
        return time && labels.timeChanged(TimeHud.getInstance(), client, now)
                || session && labels.sessionChanged(SessionTimeHud.getInstance(), now);
    }
}
