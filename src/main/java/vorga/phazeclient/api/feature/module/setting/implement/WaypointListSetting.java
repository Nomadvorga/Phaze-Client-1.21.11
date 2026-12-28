package vorga.phazeclient.api.feature.module.setting.implement;

import vorga.phazeclient.api.feature.module.setting.Setting;

public class WaypointListSetting extends Setting {
    public WaypointListSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public WaypointListSetting(String configId, String label, String description) {
        super(configId, label, description);
        setSaveToConfig(false);
        fullWidth(true);
    }
}
