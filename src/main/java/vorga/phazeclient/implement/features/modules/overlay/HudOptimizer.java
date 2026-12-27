package vorga.phazeclient.implement.features.modules.overlay;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudRefreshPolicy;
import vorga.phazeclient.api.system.shape.implement.Blur;
public final class HudOptimizer extends Module {
    private static final HudOptimizer INSTANCE = new HudOptimizer();
    public final SectionSetting generalSection = new SectionSetting("General");
    public final ValueSetting refreshRate = new ValueSetting("Refresh Rate", "Base rate for regular panels. Static labels update on change. Smooth motion targets at least 120 Hz.")
            .range(10, 120)
            .setValue(HudRefreshPolicy.DEFAULT_HZ)
            .onChange(value -> BatchedHudBuffer.INSTANCE.setTargetFps(value.intValue()));
    public final ValueSetting blurBackgroundFps = new ValueSetting("Blur Background FPS", "Rate for the world behind blurred panels. Values below 120 use 120 Hz.")
            .range(10, 360)
            .step(1)
            .setValue(HudRefreshPolicy.DEFAULT_HZ)
            .onChange(value -> Blur.INSTANCE.setHudBackgroundFps(HudRefreshPolicy.background(value.intValue())));
    private HudOptimizer() {
        super("hudoptimizer", "HUD Optimizer", ModuleCategory.HUD);
        setup(generalSection, refreshRate, blurBackgroundFps);
        pair(refreshRate, blurBackgroundFps);
        BatchedHudBuffer.INSTANCE.setTargetFps((int) refreshRate.getValue());
        Blur.INSTANCE.setHudBackgroundFps(HudRefreshPolicy.background(blurBackgroundFps.getInt()));
    }
    public static HudOptimizer getInstance() {
        return INSTANCE;
    }
    @Override
    public boolean isDefaultStateOn() {
        return true;
    }
    @Override
    public String getDescription() {
        return "Refreshes the HUD on demand. Motion and blur target at least 120 Hz. Disable for uncapped rendering.";
    }
    @Override
    public String getIcon() {
        return "hudoptimizer.png";
    }
    @Override
    public float getIconSize() {
        return 21.0F;
    }
    @Override
    public boolean isCanBind() {
        return false;
    }
    @Override
    public boolean isEnabledByDefault() {
        return true;
    }
    @Override
    public void deactivate() {
        BatchedHudBuffer.INSTANCE.invalidate();
    }
}
