package vorga.phazeclient.implement.menu.components.implement.settings;

import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.implement.menu.components.implement.settings.multiselect.MultiSelectComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.select.SelectComponent;

import java.util.List;

/** The menu owns the mapping from module settings to visual controls. */
public final class SettingComponents {
    private SettingComponents() {}

    public static void addAll(List<Setting> settings, List<AbstractSettingComponent> components) {
        for (Setting setting : settings) components.add(create(setting));
    }

    private static AbstractSettingComponent create(Setting setting) {
        return switch (setting) {
            case BooleanSetting value -> new CheckboxComponent(value);
            case BindSetting value -> new BindComponent(value);
            case ColorSetting value -> new ColorComponent(value);
            case TextSetting value -> new TextComponent(value);
            case ValueSetting value -> new ValueComponent(value);
            case GroupSetting value -> new GroupComponent(value);
            case ButtonSetting value -> new SButtonComponent(value);
            case ItemPickerSetting value -> new ItemPickerComponent(value);
            case SelectSetting value -> new SelectComponent(value);
            case MultiSelectSetting value -> new MultiSelectComponent(value);
            case MultiColorSetting value -> new MultiColorComponent(value);
            case SectionSetting value -> new SectionComponent(value);
            case WaypointListSetting value -> new WaypointListComponent(value);
            default -> throw new IllegalArgumentException("Missing menu control for " + setting.getClass().getName());
        };
    }
}
