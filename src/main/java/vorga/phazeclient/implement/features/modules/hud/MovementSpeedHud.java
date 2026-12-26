package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

public final class MovementSpeedHud extends RectHudModule {
    private static final MovementSpeedHud INSTANCE = new MovementSpeedHud();

    public static MovementSpeedHud getInstance() {
        return INSTANCE;
    }

    public final BooleanSetting onlyUseGroundSpeed = new BooleanSetting("Only Use Ground Speed", "Only count horizontal speed").setValue(false);
    public final SelectSetting roundTo = new SelectSetting("Round To", "Decimal places for speed display")
            .value("Nearest", "1 Decimal", "2 Decimals", "3 Decimals")
            .selected("2 Decimals");

    public final BooleanSetting reverseOrder = new BooleanSetting("Reverse Order", "Add \"Speed:\" prefix instead of just \"X m/s\"").setValue(false);

    public final BooleanSetting useAverageVelocity = new BooleanSetting("Use Average Velocity", "Smooth changes in speed").setValue(false);
    public final ValueSetting averagingPeriod = new ValueSetting("Averaging Period", "Speed samples per second")
            .range(1, 50).setValue(8).visible(useAverageVelocity::isValue);
    private long lastSample;
    private double average;
    private boolean averagedGroundSpeed;

    private MovementSpeedHud() {
        super("movement_speed_hud", "Movement Speed", 22.0f, 510.0f, 1.0f);
        setupTextPanel();
        setup(new SectionSetting("Format"), roundTo, reverseOrder,
                new SectionSetting("Speed"), onlyUseGroundSpeed, useAverageVelocity, averagingPeriod);
        pair(useAverageVelocity, averagingPeriod);
    }

    @Override
    public String getDescription() {
        return "Shows current movement speed";
    }

    @Override
    public String getIcon() {
        return "movement_speed.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    public String getSpeedText(double speed) {
        double displaySpeed = speed;
        if (useAverageVelocity.isValue()) {
            long now = System.nanoTime();
            if (lastSample == 0 || now - lastSample > 2_000_000_000L || averagedGroundSpeed != onlyUseGroundSpeed.isValue()) {
                average = speed;
                lastSample = now;
                averagedGroundSpeed = onlyUseGroundSpeed.isValue();
            } else if (now - lastSample >= 1_000_000_000L / Math.max(1, averagingPeriod.getInt())) {
                average = (average + speed) * 0.5;
                lastSample = now;
            }
            displaySpeed = average;
        } else {
            lastSample = 0;
        }
        String rounding = roundTo.getSelected();

        if (rounding.equals("Nearest")) {
            return String.format("%.0f", displaySpeed);
        } else if (rounding.equals("1 Decimal")) {
            return String.format("%.1f", displaySpeed);
        } else if (rounding.equals("2 Decimals")) {
            return String.format("%.2f", displaySpeed);
        } else {
            return String.format("%.3f", displaySpeed);
        }
    }
}
