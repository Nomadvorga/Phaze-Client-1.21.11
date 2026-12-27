package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

public final class MemoryHud extends RectHudModule {
    private static final MemoryHud INSTANCE = new MemoryHud();
    private final MemoryHudLabel label = new MemoryHudLabel();

    public static MemoryHud getInstance() {
        return INSTANCE;
    }

    public final SelectSetting displayMode = new SelectSetting("Display Mode", "Memory display format")
            .value("Percentage", "Megabytes", "Gigabytes").selected("Percentage");
    public final BooleanSetting colorBasedOnUsage = new BooleanSetting("Color Based On Usage", "Change color based on memory usage").setValue(true);

    public final BooleanSetting reverseOrder = new BooleanSetting("Reverse Order", "Show value before label, e.g. \"50% Mem\" instead of \"Mem: 50%\"").setValue(false);

    public final ColorSetting lowUsageColor = usageColor("Low Usage Color", "Below 50% heap usage", 0xFF00FF00);
    public final ColorSetting mediumUsageColor = usageColor("Medium Usage Color", "Between 50% and 75% heap usage", 0xFFFFFF00);
    public final ColorSetting highUsageColor = usageColor("High Usage Color", "At least 75% heap usage", 0xFFFF0000);

    private ColorSetting usageColor(String name, String description, int value) {
        return new ColorSetting(name, description).value(value).noAlpha().visible(colorBasedOnUsage::isValue);
    }

    private MemoryHud() {
        super("memory_hud", "Memory HUD", 100.0f, 50.0f, 1.0f);
        setupTextPanel(0, 0);
        removeSetting(textColor);
        textColor.visible(() -> !colorBasedOnUsage.isValue());
        setup(new SectionSetting("Format"), displayMode, reverseOrder,
                new SectionSetting("Usage Colors"), colorBasedOnUsage, textColor, lowUsageColor, mediumUsageColor, highUsageColor);
        pair(colorBasedOnUsage, textColor);
        pair(lowUsageColor, mediumUsageColor);
    }

    public String getMemoryText() {
        Runtime runtime = Runtime.getRuntime();
        return label.sample(runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(),
                displayMode.getSelected(), reverseOrder.isValue());
    }

    /** The renderer requests the color after the text. Keep both on the same heap sample. */
    public int getMemoryColor() {
        if (!colorBasedOnUsage.isValue()) return textColor.getColor();
        if (label.usage() == null) getMemoryText();
        return switch (label.usage()) {
            case LOW -> lowUsageColor.getColor();
            case MEDIUM -> mediumUsageColor.getColor();
            case HIGH -> highUsageColor.getColor();
        };
    }

    @Override
    public String getDescription() {
        return "Shows RAM usage in HUD";
    }

    @Override
    public String getIcon() {
        return "memory_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
