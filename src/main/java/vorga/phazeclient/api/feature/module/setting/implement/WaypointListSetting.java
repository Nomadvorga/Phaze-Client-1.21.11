package vorga.phazeclient.api.feature.module.setting.implement;

import vorga.phazeclient.api.feature.module.setting.Setting;

public class WaypointListSetting extends Setting {
    public WaypointListSetting(String name, String description) {
        super(name, description);
        setSaveToConfig(false);
        fullWidth(true);
    }
}
