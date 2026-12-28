package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.function.Supplier;

@Getter
@Setter
@Accessors(chain = true)
public class ButtonSetting extends Setting {
    private Runnable runnable;

    public ButtonSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public ButtonSetting(String configId, String label, String description) {
        super(configId, label, description);
        setSaveToConfig(false);
    }

    public ButtonSetting setButtonName(String label) {
        return buttonCaption(null, label);
    }

    public ButtonSetting buttonCaption(String key, String label) {
        setCaption(key, label);
        return this;
    }

    public String getButtonName() {
        return presentation().getCaption();
    }

    public ButtonSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }

    @Override
    public boolean isModified() {
        return false;
    }

    @Override
    public void reset() {
    }
}
