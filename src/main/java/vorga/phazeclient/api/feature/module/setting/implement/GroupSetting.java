package vorga.phazeclient.api.feature.module.setting.implement;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import vorga.phazeclient.api.feature.module.setting.Setting;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
@Getter
@Setter
@Accessors(chain = true)
public class GroupSetting extends Setting {
    private boolean value;
    private Boolean defaultValue;
    private boolean checkbox = true;
    @Getter(AccessLevel.NONE)
    private final List<Setting> children = new ArrayList<>();
    private final List<Setting> subSettings = Collections.unmodifiableList(children);
    private boolean colorPickerStyleWindow = false;
    private float popupWidth = 148.0F;
    private float popupMaxHeight = 190.0F;
    public GroupSetting(String configId, String description) {
        this(configId, configId, description);
    }

    public GroupSetting(String configId, String label, String description) {
        super(configId, label, description);
    }
    public GroupSetting(String configId, String description, boolean checkbox) {
        this(configId, configId, description, checkbox);
    }

    public GroupSetting(String configId, String label, String description, boolean checkbox) {
        this(configId, label, description);
        this.checkbox = checkbox;
    }
    public GroupSetting settings(Setting... setting) {
        if (getModuleContext() != null) throw new IllegalStateException("Cannot add children after registration: " + getNameKey());
        Collections.addAll(children, setting);
        return this;
    }
    public GroupSetting visible(Supplier<Boolean> visible) {
        setVisible(visible);
        return this;
    }
    public GroupSetting colorPickerStyleWindow(boolean colorPickerStyleWindow) {
        this.colorPickerStyleWindow = colorPickerStyleWindow;
        return this;
    }
    public GroupSetting popupWidth(float popupWidth) {
        this.popupWidth = popupWidth;
        return this;
    }
    public GroupSetting popupMaxHeight(float popupMaxHeight) {
        this.popupMaxHeight = popupMaxHeight;
        return this;
    }
    @Override
    public String getName() {
        return getNameKey();
    }
    @Override
    public String getDescription() {
        String descriptionKey = getDescriptionKey();
        if (descriptionKey == null || descriptionKey.isEmpty()) {
            return "";
        }
        return descriptionKey;
    }
    @Override
    public String getLocalizedName() {
        return super.getName();
    }
    @Override
    public String getLocalizedDescription() {
        return super.getDescription();
    }
    public GroupSetting setValue(boolean value) {
        if (defaultValue == null) {
            defaultValue = value;
        }
        this.value = value;
        notifyChange();
        return this;
    }
    @Override
    public void captureDefault() {
        if (defaultValue == null) defaultValue = value;
    }

    @Override
    public boolean isModified() {
        if (defaultValue != null && this.value != defaultValue) {
            return true;
        }
        for (Setting subSetting : subSettings) {
            if (subSetting.isModified()) {
                return true;
            }
        }
        return false;
    }
    @Override
    public void reset() {
        if (defaultValue != null) {
            setValue(defaultValue);
        }
        for (Setting subSetting : subSettings) {
            subSetting.reset();
        }
    }
}
