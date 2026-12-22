package vorga.phazeclient.implement.features.modules.other;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

public final class FastExp extends Module {
    private static final FastExp INSTANCE = new FastExp();

    public final SectionSetting generalSection = new SectionSetting("General");
    public final ValueSetting delay = new ValueSetting(
            "Delay",
            "Minimum gap (ms) between bottle throws. 50 reproduces the unrestricted Fast-Exp behavior (one throw per game tick); raising it throttles the rate, with 200 matching vanilla's natural 4-tick cooldown."
    ).range(50, 200).step(10).setValue(50);

    private FastExp() {
        super("fast_exp", "Fast Exp", ModuleCategory.UTILITIES);
        delay.setFullWidth(true);
        setup(generalSection, delay);
    }

    public static FastExp getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Removes the right-click delay when throwing experience bottles";
    }

    @Override
    public String getIcon() {
        return "fast_exp.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    /** Held use is sampled once per client tick. Round up to respect the configured minimum. */
    public int cooldownTicks() {
        return (int) Math.ceil(delay.getValue() / 50.0);
    }
}
