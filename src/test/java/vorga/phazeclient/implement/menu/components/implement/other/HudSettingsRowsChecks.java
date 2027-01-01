package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.SettingRepository;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.DiscordTemplateSetting;
import vorga.phazeclient.api.feature.module.setting.SettingLayout;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingComponents;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;
import vorga.phazeclient.implement.features.modules.hud.Consumable;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;

import java.util.ArrayList;
import java.util.List;

public final class HudSettingsRowsChecks {
    public static void main(String[] args) {
        checkRepository();
        checkConsumable();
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

    private static void checkConsumable() {
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        Consumable consumable = Consumable.getInstance();
        boolean wasGrouped = consumable.grouped.isValue();
        try {
            for (boolean enabled : new boolean[]{false, true}) {
                consumable.grouped.setValue(enabled);
                List<Setting> settings = consumable.settings();
                check(settings.containsAll(List.of(consumable.grouped, consumable.itemTypes, consumable.extraItems,
                        consumable.layout, consumable.renderIcon, consumable.textSide, consumable.showCount,
                        consumable.showZero, consumable.background, consumable.textColor)), "Consumable shared settings remain");
                check(consumable.grouped.isVisible(), "Consumable Grouped toggle remains visible");
                check(settings.stream().noneMatch(setting -> setting.getRawName().equals("Item Counters")
                        || setting.getRawName().endsWith(" Counter")), "Consumable has no per-item counter overrides");
                pair(consumable.settingLayout(), controls(settings), consumable.grouped, consumable.layout);
            }
        } finally {
            consumable.grouped.setValue(wasGrouped);
        }
    }

    private static void checkRepository() {
        var repository = new SettingRepository();
        var rows = repository.settings();
        var group = new GroupSetting("Group", "");
        var children = group.getSubSettings();
        var toggle = new BooleanSetting("Enabled", "");
        var template = new DiscordTemplateSetting("Template", "Label", "");
        group.settings(toggle, template);
        repository.setup(group);
        check(rows == repository.settings() && rows.equals(List.of(group)), "Live module view");
        check(children == group.getSubSettings() && children.equals(List.of(toggle, template)), "Live group view");
        for (List<Setting> view : List.of(rows, children)) {
            try {
                view.remove(0);
                throw new AssertionError("Menu code modified the registration order");
            } catch (UnsupportedOperationException expected) {
                check(!view.isEmpty(), "Rejected edits preserve the list");
            }
        }
        var controls = controls(children);
        check(controls.get(0).getSetting() == toggle && controls.get(1).getSetting() == template,
                "One control per setting in declaration order, including derived text settings");
    }

    private static List<AbstractSettingComponent> controls(List<Setting> settings) {
        List<AbstractSettingComponent> rows = new ArrayList<>();
        SettingComponents.addAll(settings, rows);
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
