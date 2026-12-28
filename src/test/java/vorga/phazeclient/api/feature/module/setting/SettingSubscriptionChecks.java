package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class SettingSubscriptionChecks {
    public static void main(String[] args) {
        independentOwners();
        changesDuringDispatch();
        storedAndEffectiveValues();
        unchangedWrites();
        System.out.println("Setting subscription checks passed");
    }

    private static void independentOwners() {
        var events = new ArrayList<String>();
        var first = new BooleanSetting("one", "").setValue(false).onChange(value -> events.add("value=" + value));
        var second = new BooleanSetting("two", "");
        Consumer<Setting> observer = changed -> events.add(changed.getConfigId());
        try (var global = Setting.subscribeGlobal(observer);
             var duplicate = Setting.subscribeGlobal(observer);
             var local = first.subscribe(s -> events.add("local"))) {
            Setting.setGlobalChangeListener(s -> events.add("legacy"));
            first.setValue(true);
            expect(events, "legacy", "one", "one", "local", "value=true");
            global.close();
            global.close();
            Setting.setGlobalChangeListener(s -> events.add("replacement"));
            second.setValue(true);
            expect(events, "replacement", "two");
            Setting.setGlobalChangeListener(null);
            first.reset();
            expect(events, "one", "local", "value=false");
        } finally {
            Setting.setGlobalChangeListener(null);
        }
        first.setValue(true);
        expect(events, "value=true");
    }

    private static void changesDuringDispatch() {
        var events = new ArrayList<String>();
        var value = new TextSetting("Text", "").setText("start");
        var handles = new Setting.Subscription[3];
        handles[0] = value.subscribe(changed -> {
            events.add("once");
            handles[0].close();
            handles[1].close();
            handles[2] = value.subscribe(next -> events.add("later"));
        });
        handles[1] = value.subscribe(changed -> events.add("removed"));
        value.setText("first");
        expect(events, "once");
        value.setText("second");
        expect(events, "later");
        handles[2].close();
        value.reset();
        expect(events);
    }

    private static void storedAndEffectiveValues() {
        var events = new ArrayList<String>();
        var slider = new ValueSetting("physical-id", "New caption", "").range(0, 10).setValue(10)
                .onChange(value -> events.add("value=" + value));
        var choice = new SelectSetting("Choice", "").value("A", "B").selected("A")
                .onChange(events::add);
        var owner = new SettingRepository("fixture");
        owner.setup(slider, choice);
        try (var global = Setting.subscribeGlobal(changed -> events.add(changed.getConfigId()))) {
            slider.restoreValue(25);
            slider.restoreValue(25);
            choice.restoreSelection("Unknown");
            choice.restoreSelection("Unknown");
            expect(events, "physical-id", "Choice");
            if (slider.getValue() != 10 || slider.getSerializedValue() != 25
                    || !choice.getSelected().equals("A") || !choice.getSerializedSelection().equals("Unknown")) {
                throw new AssertionError("A listener changed the profile representation");
            }
            slider.setFullWidth(true);
            slider.visible(() -> false).step(2).snapTo(3, 1);
            slider.getInput().beginAdjustment();
            slider.getInput().endAdjustment();
            expect(events);
            slider.setValue(4);
            choice.setSelected("B");
            expect(events, "physical-id", "value=4.0", "Choice", "B");
        }
    }

    private static void unchangedWrites() {
        var events = new ArrayList<String>();
        var bind = new BindSetting("Bind", "").setKey(35);
        var group = new GroupSetting("Group", "").setValue(true);
        var text = new TextSetting("Text", "").setText("test");
        var color = new ColorSetting("Color", "").value(0x79123456);
        try (var global = Setting.subscribeGlobal(s -> events.add(s.getConfigId()))) {
            bind.setKey(35);
            group.setValue(true);
            text.setText("test");
            color.setColor(color.getColor());
            color.setAlpha(color.getAlpha());
            color.setHue(color.getHue());
            color.setSaturation(color.getSaturation());
            color.setBrightness(color.getBrightness());
            expect(events);
            bind.setKey(36);
            group.setValue(false);
            text.setText("next");
            color.setAlpha(1);
            expect(events, "Bind", "Group", "Text", "Color");
            for (Setting setting : List.of(bind, group, text, color)) {
                setting.reset();
                setting.reset();
            }
            expect(events, "Bind", "Group", "Text", "Color");
        }
    }

    private static void expect(List<String> events, String... expected) {
        if (!events.equals(List.of(expected))) throw new AssertionError("Expected " + List.of(expected) + ", got " + events);
        events.clear();
    }
}
