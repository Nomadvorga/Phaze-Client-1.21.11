package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.SettingLayout;
import vorga.phazeclient.api.feature.module.setting.SettingComponentAdder;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;

import java.util.ArrayList;
import java.util.List;

public final class HudSettingsRowsChecks {
    public static void main(String[] args) {
        KeystrokesHud keys = KeystrokesHud.getInstance();
        ComboCounterHud combo = ComboCounterHud.getInstance();
        List<AbstractSettingComponent> rows = controls(keys.settings());
        List<AbstractSettingComponent> panel = controls(combo.settings());
        int cps = index(rows, keys.leftCps) - 1;
        check(rows.get(cps).getSetting() instanceof SectionSetting section && section.getRawName().equals("CPS"), "CPS header");
        check(keys.mainSection.getRawName().equals("General") && keys.settings().subList(index(rows, keys.mainSection) + 1,
                index(rows, keys.borderColor) + 1).stream().noneMatch(SectionSetting.class::isInstance), "Border group in General");
        try {
            keys.background.setValue(true);
            combo.background.setValue(true);
            for (boolean enabled : new boolean[]{false, true, false}) {
                keys.border.setValue(enabled);
                pair(keys.settingLayout(), rows, keys.border, enabled ? keys.innerBorder : null);
                check(keys.innerBorder.isVisible() == enabled && keys.borderThickness.isVisible() == enabled
                        && keys.borderColor.isVisible() == enabled, "Border visibility");
                if (enabled) pair(keys.settingLayout(), rows, keys.borderThickness, keys.borderColor);

                keys.clicks.setValue(enabled);
                check(ModuleDetailComponent.hasVisibleRows(rows, cps) == enabled, "Empty CPS section");
                if (enabled) pair(keys.settingLayout(), rows, keys.leftCps, keys.rightCps);
                keys.jump.setValue(enabled);
                pair(keys.settingLayout(), rows, keys.boxSize, enabled ? keys.spaceThickness : null);
                keys.animation.animate.setValue(enabled);
                pair(keys.settingLayout(), rows, keys.animation.animate, enabled ? keys.animation.type : null);
                combo.fixedWidth.setValue(enabled);
                pair(combo.settingLayout(), panel, combo.fixedWidth, enabled ? combo.panelWidth : null);
            }
        } finally {
            for (Setting setting : List.of(keys.background, keys.border, keys.clicks, keys.jump, keys.animation.animate,
                    combo.background, combo.fixedWidth)) setting.reset();
        }
        BooleanSetting first = new BooleanSetting("First", "");
        BooleanSetting second = new BooleanSetting("Second", "");
        BooleanSetting last = new BooleanSetting("Last", "");
        List<AbstractSettingComponent> sample = controls(List.of(first, new BooleanSetting("Hidden", "").visible(() -> false),
                second, last, new SectionSetting("Next"), new BooleanSetting("Other", "")));
        SettingLayout layout = new SettingLayout();
        check(!layout.usesPairedRows() && !layout.shareRow(first, second), "Ordinary modules keep their original rows");
        layout.enablePairedRows();
        pair(layout, sample, first, second);
        pair(layout, sample, last, null);
    }

    private static List<AbstractSettingComponent> controls(List<Setting> settings) {
        List<AbstractSettingComponent> rows = new ArrayList<>();
        new SettingComponentAdder().addSettingComponent(settings, rows);
        check(rows.size() == settings.size(), "Missing setting component");
        return rows;
    }

    private static int index(List<AbstractSettingComponent> rows, Setting setting) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).getSetting() == setting) return i;
        throw new AssertionError(setting.getRawName());
    }

    private static void pair(SettingLayout layout, List<AbstractSettingComponent> rows, Setting left, Setting right) {
        int expected = right == null ? -1 : index(rows, right);
        check(left.isVisible() && ModuleDetailComponent.hudRowPartner(layout, rows, index(rows, left)) == expected,
                "Unexpected row partner for " + left.getRawName());
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
