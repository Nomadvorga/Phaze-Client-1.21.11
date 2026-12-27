package vorga.phazeclient.implement.features.modules.world;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

public final class TimeChanger extends Module {
    private static final TimeChanger INSTANCE = new TimeChanger();

    public static TimeChanger getInstance() {
        return INSTANCE;
    }

    public final ValueSetting timeValue = new ValueSetting("Time", "Set world time (0-24000 ticks)");

    private TimeChanger() {
        super("time_changer", "Time Changer", ModuleCategory.OTHER, true, false);
        timeValue.range(0, 24000).setValue(12000);
        setup(timeValue);
    }

    public long displayTime(long actualTime) {
        if (!state || !isEnabled()) return actualTime;
        // Keep the world day for the debug screen and day counters. 24000 is dawn of the same day.
        return actualTime - Math.floorMod(actualTime, 24000L) + (long) timeValue.getValue() % 24000L;
    }

    @Override
    public String getDescription() {
        return "Change the time of day in the world (client-side, works on any server)";
    }

    @Override
    public String getIcon() {
        return "time_changer.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    @Override
    public boolean showIconInSettings() {
        return false;
    }
}
