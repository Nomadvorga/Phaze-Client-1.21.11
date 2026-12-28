package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ItemPickerSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.features.modules.hud.AudioSubtitlesHud;
import vorga.phazeclient.implement.features.modules.hud.PackDisplayHud;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Runs under the temporary game directory installed by SelectSettingChecks. */
final class SettingRoundTripCases {
    private static int checks;

    static int run() throws Exception {
        checks = 0;
        numbers();
        pickerNames();
        fixedPicker();
        hudDefaults();
        return checks;
    }

    private static void numbers() {
        Module module = new Module("limits", ModuleCategory.OTHER);
        List<Float> events = new ArrayList<>();
        var limit = new ValueSetting("Limit", "").range(2, 10).setValue(3.5f).onChange(events::add);
        var nested = new ValueSetting("Offset", "").range(-2f, 2f);
        var free = new ValueSetting("Free", "").setValue(1);
        var group = new GroupSetting("Group", "").settings(nested);
        module.setup(limit, group, free);
        JsonObject input = SettingSerializer.writeFlat(module);
        input.addProperty("Limit", 42.25f);
        input.addProperty("Free", -250.75f);
        input.getAsJsonObject("Group").addProperty("Offset", -11.5f);
        Runnable apply = SettingSerializer.LEGACY.prepareFlat(module, input);
        check(limit.getValue() == 3.5f && events.isEmpty(), "preparing slider values has no effects");
        apply.run();
        apply.run();
        check(limit.getValue() == 10 && limit.getInt() == 10 && nested.getValue() == -2 && free.getValue() == -250.75f,
                "limit both ends of a range and leave unrestricted settings alone");
        check(events.equals(List.of(10f)) && limit.isModified() && group.isModified(), "one effective change per slider");
        check(SettingSerializer.writeFlat(module).equals(input), "raw numbers survive a nested and flat save");
        limit.reset();
        group.reset();
        check(limit.getValue() == 3.5f && nested.getValue() == 0 && !group.isModified(), "reset keeps fractional defaults");
        SettingSerializer.CURRENT.preparePaste(module, input).run();
        check(SettingSerializer.writeFlat(module).equals(input), "clipboard keeps out-of-range numbers");
        List<Setting> dirty = new ArrayList<>();
        Setting.setGlobalChangeListener(dirty::add);
        try {
            limit.restoreValue(75f);
            limit.restoreValue(75f);
            check(limit.getSerializedValue() == 75f && limit.getValue() == 10, "different foreign number at the same bound");
            limit.setValue(10);
            check(dirty.equals(List.of(limit, limit)) && events.equals(List.of(10f, 3.5f, 10f)),
                    "raw-only changes mark dirty without repeating callbacks");
        } finally {
            Setting.setGlobalChangeListener(null);
        }
        check(limit.getSerializedValue() == 10f, "explicit selection at the same boundary clears foreign value");
        limit.setValue(-99);
        check(limit.getValue() == 2 && limit.getSerializedValue() == 2, "explicit edits are clamped on disk too");
        limit.setMin(4f);
        check(limit.getValue() == 4 && limit.getSerializedValue() == 2, "narrowing the range keeps the original");
        limit.restoreValue(14f);
        limit.setMax(15f);
        check(limit.getValue() == 14 && limit.getSerializedValue() == 14, "widening the range recovers a stored number");
        JsonObject broken = input.deepCopy();
        broken.getAsJsonObject("Group").addProperty("Offset", "1e100");
        rejected(() -> SettingSerializer.CURRENT.prepareFlat(module, broken));
        rejected(() -> limit.restoreValue(Float.NaN));
        rejected(() -> limit.setValue(Float.NEGATIVE_INFINITY));
        rejected(() -> limit.range(1, 1));
        check(limit.getValue() == 14 && limit.getSerializedValue() == 14 && limit.getMin() == 4 && limit.getMax() == 15,
                "malformed values and ranges do not change prior state");
    }

    private static void pickerNames() {
        Module module = new Module("items", ModuleCategory.OTHER);
        var picker = new ItemPickerSetting("Item", "", 1).rowLabel("Item slot");
        module.setup(picker);
        picker.restoreState(true, "other:item", "", "typed", true, 2);
        JsonObject saved = SettingSerializer.writeFlat(module);
        check(picker.getDisplayName().equals("other:item") && saved.getAsJsonObject("Item").get("displayName").getAsString().isEmpty(),
                "display fallback never becomes a user-supplied name");
        picker.reset();
        SettingSerializer.CURRENT.prepareFlat(module, saved).run();
        check(picker.getRowTitle().equals("Item slot") && SettingSerializer.writeFlat(module).equals(saved), "unnamed custom row stays unnamed");
        picker.restoreState(false, "other:item", "other:item", "typed", false, 3);
        JsonObject inactive = SettingSerializer.writeFlat(module);
        picker.reset();
        SettingSerializer.CURRENT.prepareFlat(module, inactive).run();
        check(!picker.isActive() && !picker.isEnabled() && picker.getItemId().equals("other:item")
                && picker.getHighlightColor() == 3 && picker.getMatchName().equals("typed")
                && inactive.getAsJsonObject("Item").get("displayName").getAsString().equals("other:item"),
                "disabled custom row retains the explicit name, ID, filter and color");
        picker.reset();
        check(!SettingSerializer.writeFlat(module).get("Item").getAsBoolean(), "unchanged empty slot keeps compact format");
    }

    private static void fixedPicker() throws Exception {
        Module module = new Module("item_highlighter", ModuleCategory.OTHER);
        var picker = new ItemPickerSetting("Custom Item 1", "", 1).rowLabel("Custom Item 1");
        // Mirror fixedSelection without bootstrapping the game item registry.
        field(picker, "defaultPickerEnabled", false);
        field(picker, "defaultActive", true);
        field(picker, "defaultItemId", "minecraft:snowball");
        picker.reset();
        module.setup(picker);
        String language = Lang.getActive();
        try {
            Lang.setActive(Lang.RU);
            check(picker.getRowTitle().equals("Свой предмет 1"), "row label uses the registered localization key");
        } finally {
            Lang.setActive(language);
        }
        JsonObject saved = SettingSerializer.writeFlat(module);
        JsonObject item = saved.getAsJsonObject(picker.getConfigId());
        item.addProperty("displayName", picker.getItemId());
        for (SettingSerializer format : SettingSerializer.values()) {
            format.prepareFlat(module, saved).run();
            check(!picker.isModified(), "legacy fallback ID does not dirty a built-in row");
        }
        item.addProperty("displayName", "Named");
        SettingSerializer.CURRENT.prepareFlat(module, saved).run();
        check(picker.isModified() && SettingSerializer.writeFlat(module).equals(saved), "explicit preset name survives");
    }

    private static void field(ItemPickerSetting picker, String name, Object value) throws Exception {
        Field field = ItemPickerSetting.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(picker, value);
    }

    private static void hudDefaults() {
        var audio = AudioSubtitlesHud.getInstance();
        var packs = PackDisplayHud.getInstance();
        List<Setting> controls = List.of(audio.textShadow, audio.backgroundPreset, audio.customBackgroundColor,
                audio.backgroundOpacity, packs.cornerRounding);
        check(controls.stream().noneMatch(Setting::isModified), "inherited HUD defaults start clean");
        audio.textShadow.setValue(true);
        audio.backgroundPreset.restoreSelection("Unknown preset");
        audio.customBackgroundColor.setColor(0xFF123456);
        audio.backgroundOpacity.restoreValue(120f);
        packs.cornerRounding.restoreValue(-1f);
        check(controls.stream().allMatch(Setting::isModified) && audio.backgroundPreset.isSelected("Custom Color")
                && audio.backgroundOpacity.getValue() == 100f && packs.cornerRounding.getValue() == 0f, "HUD uses safe effective values");
        controls.forEach(Setting::reset);
        check(controls.stream().noneMatch(Setting::isModified) && !audio.textShadow.isValue()
                && audio.backgroundPreset.getSerializedSelection().equals("Custom Color") && audio.customBackgroundColor.getColor() == 0xFF000000
                && audio.backgroundOpacity.getSerializedValue() == 80f && packs.cornerRounding.getSerializedValue() == 4f,
                "HUD resets to its own declared defaults");
    }

    private static void rejected(Runnable action) {
        try {
            action.run();
            throw new AssertionError("accepted invalid input");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void check(boolean valid, String message) {
        checks++;
        if (!valid) throw new AssertionError(message);
    }
}
