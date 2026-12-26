package vorga.phazeclient.api.feature.module.setting;

import lombok.Getter;
import lombok.Setter;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;

import java.util.function.Consumer;
import java.util.function.Supplier;

@Getter
public class Setting {

    private final String nameKey;
    private final String descriptionKey;
    private String configId;

    /** Existing unambiguous protocol keys remain stable. Override once before registration, e.g. to rename a UI label. */
    public final void configId(String id) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Empty setting ID");
        if (configId != null || moduleContext != null) throw new IllegalStateException("Setting ID already bound: " + nameKey);
        configId = id;
    }

    public final String getConfigId() {
        return configId == null ? nameKey : configId;
    }

    @Setter
    private String moduleContext;
    @Setter
    private Supplier<Boolean> visible;
    @Setter
    private static Consumer<Setting> globalChangeListener;
    @Setter
    private boolean saveToConfig = true;
    @Setter
    private boolean fullWidth = false;

    // A shared token keeps a conditional pair together without referring to the other setting.
    @Getter(lombok.AccessLevel.NONE)
    private transient Object rowPair;

    void pairWith(Setting other) {
        rowPair = other.rowPair = new Object();
    }

    public boolean sharesHudRowWith(Setting next) {
        if (rowPair != null || next.rowPair != null) return rowPair == next.rowPair;
        return this instanceof BooleanSetting && next instanceof BooleanSetting;
    }

    public Setting(String nameKey) {
        this.nameKey = nameKey;
        this.descriptionKey = null;
    }

    public Setting(String nameKey, String descriptionKey) {
        this.nameKey = nameKey;
        this.descriptionKey = descriptionKey;
    }

    public boolean isVisible() {
        return visible == null || visible.get();
    }

    public String getName() {
        return vorga.phazeclient.base.util.Lang.translate(nameKey);
    }

    public String getRawName() {
        return nameKey;
    }

    public String getDescription() {
        if (descriptionKey == null || descriptionKey.isEmpty()) {
            return "";
        }
        return vorga.phazeclient.base.util.Lang.translate(descriptionKey);
    }

    public String getRawDescription() {
        return descriptionKey == null ? "" : descriptionKey;
    }

    @Deprecated
    public String getLocalizedName() {
        return getName();
    }

    @Deprecated
    public String getLocalizedDescription() {
        return getDescription();
    }

    public boolean isModified() {
        return false;
    }

    public void reset() {
    }

    public Setting fullWidth(boolean fullWidth) {
        this.fullWidth = fullWidth;
        return this;
    }

    protected void notifyChange() {
        if (vorga.phazeclient.api.system.logging.FullLog.isEnabled()) {
            vorga.phazeclient.api.system.logging.FullLogRuntime.settingChanged(this);
        }
        if (globalChangeListener != null) {
            globalChangeListener.accept(this);
        }
    }
}
