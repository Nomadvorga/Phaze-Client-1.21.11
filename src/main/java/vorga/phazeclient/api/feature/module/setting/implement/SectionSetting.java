package vorga.phazeclient.api.feature.module.setting.implement;

import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.function.Supplier;

public class SectionSetting extends Setting {
    public SectionSetting(String configId) {
        this(configId, configId);
    }

    public SectionSetting(String configId, String label) {
        super(configId, label, null);
        setSaveToConfig(false);
        setFullWidth(true);
    }

    public SectionSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }

    @Override
    public boolean isModified() {
        return false;
    }
}
