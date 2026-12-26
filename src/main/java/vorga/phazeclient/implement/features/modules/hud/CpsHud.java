package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class CpsHud extends RectHudModule {
    private static final CpsHud INSTANCE = new CpsHud();

    public static CpsHud getInstance() {
        return INSTANCE;
    }

    public final BooleanSetting showCpsText = new BooleanSetting("Show CPS Text", "Show or hide the CPS text").setValue(true);
    public final BooleanSetting rightClickCps = new BooleanSetting("Right Click CPS", "Show right click CPS alongside left click").setValue(false);
    public final BooleanSetting reverseText = new BooleanSetting("Reverse Order", "Show the CPS label before the counts").setValue(false);

    public final BooleanSetting ignoreCancelledClicks = new BooleanSetting("Ignore Cancelled Clicks", "Skip left clicks while using an item").setValue(false);
    public final ColorSetting lineColor = new ColorSetting("Line Color", "Color of the separator between click counts")
            .value(0xFF202020).noAlpha().visible(rightClickCps::isValue);

    public String formatCounts(int left, int right) {
        String counts = rightClickCps.isValue() ? left + "  " + right : Integer.toString(left);
        if (!showCpsText.isValue()) return counts;
        return reverseText.isValue() ? "CPS " + counts : counts + " CPS";
    }

    private CpsHud() {
        super("cps_hud", "CPS");
        setupTextPanel(40, 62);
        reverseText.visible(showCpsText::isValue);
        setup(new SectionSetting("Format"), showCpsText, reverseText,
                new SectionSetting("Clicks"), rightClickCps, lineColor, ignoreCancelledClicks);
        pair(showCpsText, reverseText);
        pair(rightClickCps, lineColor);
    }

    @Override
    public String getDescription() {
        return "Shows current clicks per second on HUD";
    }

    @Override
    public String getIcon() {
        return "cps_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
