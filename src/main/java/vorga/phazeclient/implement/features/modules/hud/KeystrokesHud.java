package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.setting.implement.*;

public final class KeystrokesHud extends RectHudModule {
    public static final int KEY_COUNT = 7;
    private static final KeystrokesHud INSTANCE = new KeystrokesHud();
    public static KeystrokesHud getInstance() { return INSTANCE; }

    public final BooleanSetting movement = new BooleanSetting("Movement", "Show movement keys").setValue(true);
    public final BooleanSetting clicks = new BooleanSetting("Mouse Buttons", "Show left and right clicks").setValue(true);
    public final BooleanSetting jump = new BooleanSetting("Spacebar", "Show the jump bar").setValue(true);
    public final BooleanSetting arrows = new BooleanSetting("Use Arrows", "Replace movement key names with arrows").setValue(false);
    public final BooleanSetting leftCps = new BooleanSetting("Left CPS", "Count left clicks per second").setValue(false).visible(clicks::isValue);
    public final BooleanSetting rightCps = new BooleanSetting("Right CPS", "Count right clicks per second").setValue(false).visible(clicks::isValue);
    public final BooleanSetting innerBorder = new BooleanSetting("Inner Border", "Give each key a separate outline").setValue(false)
            .visible(() -> background.isValue() && border.isValue());
    public final ValueSetting boxSize = new ValueSetting("Box Size", "Side length of a movement key").range(10, 32).setValue(18);
    public final ValueSetting spaceThickness = new ValueSetting("Spacebar Thickness", "Thickness of the jump line")
            .range(1f, 4.25f).step(.25f).setValue(1).visible(jump::isValue);
    public final ColorSetting pressedText = new ColorSetting("Pressed Text Color", "Label on a pressed key").value(0xFF000000).noAlpha();
    public final ColorSetting pressedFill = new ColorSetting("Pressed Background Color", "Background on a pressed key").value(0x6FFFFFFF);
    public final AnimationOptions animation = new AnimationOptions();

    public static final class AnimationOptions {
        public final BooleanSetting animate = new BooleanSetting("Animate", "Play a shape animation on press").setValue(false);
        public final SelectSetting type = new SelectSetting("Animation Type", "Play each tap independently or follow the held key")
                .value("Stacked", "Synced").selected("Stacked").visible(animate::isValue);
        public final SelectSetting timer = new SelectSetting("Timer Type", "Grow once or grow and shrink")
                .value("Half", "Complete").selected("Half").visible(this::stacked);
        public final SelectSetting shape = new SelectSetting("Animation", "Shape of the press effect")
                .value("Fill", "Smooth Fill", "Ripple", "Collapse", "Zipper", "Triangulate", "Spiral", "Sand", "Circular Fill",
                        "Multi Square Fill", "Head Fill", "Cross Collapse", "Cross Grow", "Horizontal Collapse", "Horizontal Grow",
                        "Vertical Collapse", "Vertical Grow", "Diagonal Collapse", "Diagonal Grow").selected("Ripple").visible(animate::isValue);
        public final BooleanSetting animateColor = new BooleanSetting("Animate Color", "Change the effect color as it plays").setValue(false).visible(this::tintable);
        public final ColorSetting start = new ColorSetting("Animation Start Color", "Initial color of the press effect").value(0xC0FFFFFF).visible(this::colored);
        public final ColorSetting middle = new ColorSetting("Animation Center Color", "Color at full size and the last color in Half").value(0x6FFFFFFF).visible(this::colored);
        public final ColorSetting end = new ColorSetting("Animation End Color", "Final color as the effect shrinks in Complete or Synced").value(0x6FFFFFFF).visible(this::colored);
        public final ValueSetting duration = new ValueSetting("Duration", "Animation duration in seconds").range(.1f, 1f).step(.05f).setValue(.5f).visible(animate::isValue);
        public final SelectSetting timing = new SelectSetting("Timing Function", "Rate of change during the animation")
                .value("Ease", "Linear", "Ease In", "Ease Out", "Ease In Out").selected("Linear").visible(this::stacked);
        private boolean stacked() { return animate.isValue() && type.isSelected("Stacked"); }
        private boolean tintable() { return animate.isValue() && !shape.isSelected("Head Fill"); }
        private boolean colored() { return tintable() && animateColor.isValue(); }
        private boolean usesPressedFill() { return !animate.isValue() || (tintable() && !animateColor.isValue()); }
    }

    private KeystrokesHud() {
        super("keystrokes_hud", "Keystrokes", 22, 218, 1);
        settings().clear();
        textShadow.setDefaultValue(false).setValue(false);
        borderColor.setDefaultColor(0xFFFFFFFF);
        borderColor.reset();
        borderThickness.setDefaultValue(1f).setValue(1);
        pressedFill.visible(() -> animation.usesPressedFill() && (background.isValue() || animation.animate.isValue()));
        setup(mainSection, textShadow, background, border, innerBorder, borderThickness, borderColor,
                new SectionSetting("Keys"), movement, arrows, clicks, jump, boxSize, spaceThickness,
                new SectionSetting("CPS"), leftCps, rightCps,
                new SectionSetting("Key Colors"), textColor, pressedText, pressedFill);
        pair(textShadow, background);
        pair(border, innerBorder);
        pair(borderThickness, borderColor);
        pair(movement, arrows);
        pair(clicks, jump);
        pair(boxSize, spaceThickness);
        pair(leftCps, rightCps);
        pair(textColor, pressedText);
        setupHudBackground();
        setup(new SectionSetting("Key Animation"), animation.animate, animation.type, animation.shape,
                animation.duration, animation.timer, animation.timing,
                new SectionSetting("Animation Colors"), animation.animateColor, animation.start, animation.middle, animation.end);
        pair(animation.animate, animation.type);
        pair(animation.timer, animation.timing);
        pair(animation.animateColor, animation.start);
        pair(animation.middle, animation.end);
    }

    @Override public int getResolvedBackgroundColor(MinecraftClient client) {
        return isVanillaPreset() ? 0x6F000000 : super.getResolvedBackgroundColor(client);
    }
    @Override public String getDescription() { return "Shows movement keys, jump and mouse buttons"; }
    @Override public String getIcon() { return "keystrokes_hud.png"; }
    @Override public float getIconSize() { return 21.0F; }
}
