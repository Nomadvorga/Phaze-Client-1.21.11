package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class DayCounterHud extends RectHudModule {
    private static final DayCounterHud INSTANCE = new DayCounterHud();

    public static DayCounterHud getInstance() {
        return INSTANCE;
    }


    public final BooleanSetting reverseOrder = new BooleanSetting("Reverse Order", "Show \"Day: 5\" instead of \"5 Days\"").setValue(false);

    public final BooleanSetting useWorldTime = new BooleanSetting("Use World Time", "Count days from the daylight cycle, including sleep and time changes").setValue(false);

    private DayCounterHud() {
        super("day_counter_hud", "Day Counter", 22.0f, 338.0f, 1.0f);
        setupTextPanel(0, 0);
        setup(new SectionSetting("Format"), useWorldTime, reverseOrder);
        pair(useWorldTime, reverseOrder);
    }

    @Override
    public String getDescription() {
        return "Shows current world day";
    }

    @Override
    public String getIcon() {
        return "day_counter_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
