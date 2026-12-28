package vorga.phazeclient.implement.menu.components.implement.settings;

import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

import java.util.ArrayList;
import java.util.List;

public final class SettingComponentRegistryChecks {
    private static class Flag extends BooleanSetting {
        Flag() {
            super("private-flag", "Caption", "Hint");
        }
    }

    private static final class Child extends Flag {}

    private static final class FlagControl extends CheckboxComponent {
        FlagControl(Flag flag) { super(flag); }
    }

    public static void main(String[] args) {
        var child = new Child();
        check(SettingComponents.create(child).getClass() == CheckboxComponent.class, "Inherited built-in factory");
        var handle = SettingComponents.register(Flag.class, FlagControl::new);
        try {
            check(SettingComponents.create(child) instanceof FlagControl, "Closest registered parent wins");
            try {
                SettingComponents.register(Flag.class, CheckboxComponent::new);
                throw new AssertionError("Duplicate control replaced registered factory");
            } catch (IllegalStateException expected) {
                check(SettingComponents.create(child) instanceof FlagControl, "Conflict must preserve factory");
            }
            var flag = new BooleanSetting("Plain", "");
            var controls = new ArrayList<AbstractSettingComponent>();
            SettingComponents.addAll(List.of(flag, child), controls);
            check(controls.get(0).getClass() == CheckboxComponent.class && controls.get(0).getSetting() == flag
                    && controls.get(1) instanceof FlagControl && controls.get(1).getSetting() == child, "Control and order");
        } finally {
            handle.close();
        }
        try (var next = SettingComponents.register(Flag.class, FlagControl::new)) {
            handle.close();
            check(SettingComponents.create(child) instanceof FlagControl, "Stale handle cannot remove new factory");
        }
        check(SettingComponents.create(child).getClass() == CheckboxComponent.class, "Built-in restored");
        try {
            SettingComponents.create(new Setting("untagged"));
            throw new AssertionError("Unknown types must be diagnosed");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(Setting.class.getName()), "Unknown type in diagnostic");
        }

        var edits = new ArrayList<String>();
        var slider = new ValueSetting("GUI Scale", "Unrelated label", "").range(0F, 10F).step(1F)
                .setValue(5F).snapToDefault(0.25F).onAdjustment(() -> edits.add("start"), () -> edits.add("end"));
        slider.restoreValue(17.25F);
        try (Setting.Subscription ignored = slider.subscribe(setting -> edits.add("write"))) {
            SettingComponents.create(slider);
            check(edits.isEmpty() && slider.getValue() == 10F && slider.getSerializedValue() == 17.25F
                    && slider.getStep() == 1F, "Constructing a control mutated its model");
            slider.getInput().beginAdjustment();
            slider.setValue(slider.getInput().applySnap(4.9F));
            slider.getInput().endAdjustment();
            check(edits.equals(List.of("start", "write", "end")) && slider.getValue() == 5F, "Adjustment lifecycle");
        }
        System.out.println("Setting control registry checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
