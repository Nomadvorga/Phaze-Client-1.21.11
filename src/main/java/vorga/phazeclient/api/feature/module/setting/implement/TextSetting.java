package vorga.phazeclient.api.feature.module.setting.implement;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import vorga.phazeclient.api.feature.module.setting.Setting;

import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.List;

@Getter
@Setter
@Accessors(chain = true)
public class TextSetting extends Setting {
    private String text;
    private String defaultText;
    private boolean nameOverride;
    private String legacyDefault;

    public void setSerializedText(String value) {
        setText(legacyDefault != null && legacyDefault.equals(value) ? defaultText : value);
    }

    private int min = 0;
    private int max = Integer.MAX_VALUE;
    private Consumer<String> onChangeCallback;

    public TextSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public TextSetting(String configId, String label, String description) {
        super(configId, label, description);
    }

    public TextSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }

    public TextSetting onChange(Consumer<String> callback) {
        this.onChangeCallback = callback;
        return this;
    }

    public List<String> getTabCompletions() {
        return List.of();
    }

    public TextSetting setText(String text) {
        if (defaultText == null) {
            defaultText = text;
        }
        boolean changed = this.text == null ? text != null : !this.text.equals(text);
        this.text = text;
        notifyChange();
        if (changed && onChangeCallback != null) {
            onChangeCallback.accept(text);
        }
        return this;
    }

    @Override
    public boolean isModified() {
        if (defaultText == null) {
            return false;
        }
        if (text == null) {
            return defaultText != null;
        }
        return !text.equals(defaultText);
    }

    @Override
    public void reset() {
        if (defaultText != null) {

            setText(defaultText);
        }
    }
}
