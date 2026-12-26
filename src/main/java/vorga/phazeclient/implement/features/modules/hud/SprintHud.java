package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;

public final class SprintHud extends RectHudModule {
    private static final SprintHud INSTANCE = new SprintHud();

    public static SprintHud getInstance() {
        return INSTANCE;
    }

    public final BooleanSetting iconMode = new BooleanSetting("Icon Mode", "Show compact movement symbols").setValue(false);
    public final TextSetting sprintingText = label("Sprinting Text", "Sprinting");
    public final TextSetting sneakingText = label("Sneaking Text", "Sneaking");
    public final TextSetting flyingText = label("Flying Text", "Flying");
    public final BooleanSetting showRidingText = new BooleanSetting("Show Riding Text", "Indicate when riding a vehicle").setValue(true);
    public final BooleanSetting descendingText = new BooleanSetting("Descending Text", "Indicate descent or dismounting").setValue(true);

    private TextSetting label(String name, String initial) {
        return new TextSetting(name, "Label shown for this movement state").setMax(32).setText(initial)
                .visible(() -> !iconMode.isValue());
    }

    public String displayLabel(TextSetting setting) {
        String label = setting.getText();
        return label == null || label.isBlank() ? setting.getDefaultText() : label.strip();
    }

    private SprintHud() {
        super("sprint_hud", "Sprint HUD", 22.0f, 96.0f, 1.0f);
        setupTextPanel(50, 80);
        setup(new SectionSetting("Movement"), iconMode, showRidingText, descendingText,
                new SectionSetting("Labels"), sprintingText, sneakingText, flyingText);
        pair(showRidingText, descendingText);
    }

    @Override
    public String getDescription() {
        return "Shows current sprint, sneak, and flying state";
    }

    @Override
    public String getIcon() {
        return "sprint_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
