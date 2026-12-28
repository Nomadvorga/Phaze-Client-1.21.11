package vorga.phazeclient.api.feature.module.setting;

import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class Setting {
    private final String configId;
    private final SettingPresentation presentation;
    @Getter
    private String moduleContext;
    @Getter @Setter
    private boolean saveToConfig = true;
    @Setter
    private static volatile Consumer<Setting> globalChangeListener;

    public Setting(String configId) {
        this(configId, null);
    }

    /** Historical profile IDs also provide fallback text. Edit visible strings in the catalogs. */
    public Setting(String configId, String description) {
        this(configId, configId, description);
    }

    /** A label change or a translation must never change the key in a saved profile. */
    public Setting(String configId, String label, String description) {
        if (configId == null || configId.isBlank()) throw new IllegalArgumentException("Empty setting ID");
        this.configId = configId;
        this.presentation = new SettingPresentation(label, description);
    }

    public final String getConfigId() {
        return configId;
    }

    public final void setModuleContext(String moduleContext) {
        checkModuleContext(moduleContext);
        this.moduleContext = moduleContext;
    }

    final void checkModuleContext(String moduleContext) {
        if (this.moduleContext != null && !this.moduleContext.equals(moduleContext)) {
            throw new IllegalStateException("Setting already bound to " + this.moduleContext + "/" + configId);
        }
    }

    /** Assign stable resource IDs for visible text without changing the profile ID or fallback label. */
    public final void setLocalizationKeys(String nameKey, String descriptionKey) {
        if (moduleContext != null) {
            throw new IllegalStateException("Cannot change localization keys after registration: " + moduleContext + "/" + configId);
        }
        if (nameKey == null || nameKey.isBlank()) throw new IllegalArgumentException("Empty setting name translation ID");
        presentation.setLocalizationKeys(nameKey, descriptionKey);
    }

    public final String getNameTranslationKey() {
        return presentation.nameTranslationKey;
    }

    public final String getDescriptionTranslationKey() {
        return presentation.descriptionTranslationKey;
    }

    final String bindPresentation(String parent) {
        String path = presentation.bind(parent, configId);
        presentation.bindOptions(path, fixedChoices());
        return path;
    }

    /** Choices are indexed by the exact token persisted in profiles. */
    protected List<String> fixedChoices() {
        return List.of();
    }

    /** Validate declaration tokens only. A profile may contain repeated or unavailable values. */
    protected final void prepareFixedChoices(List<String> choices) {
        if (moduleContext != null) throw new IllegalStateException("Choices already registered: " + configId);
        Set<String> tokens = Set.copyOf(choices);
        if (tokens.size() != choices.size()) throw new IllegalArgumentException("Duplicate option in " + configId);
        presentation.retainOptionKeys(tokens);
    }

    public final void setOptionLocalizationKey(String value, String key) {
        if (moduleContext != null) throw new IllegalStateException("Option keys already registered: " + configId);
        if (key == null || key.isBlank() || !fixedChoices().contains(value)) {
            throw new IllegalArgumentException("Unknown option or empty translation key: " + configId + "/" + value);
        }
        presentation.setOptionKey(value, key);
    }

    public final String getOptionTranslationKey(String value) {
        return presentation.optionKey(value);
    }

    protected final String rowCaption(String key, String fallback) {
        return presentation.rowCaption(key, fallback);
    }

    public final String getOptionLabel(String value) {
        return presentation.localizedOption(value);
    }

    public boolean isVisible() {
        return presentation.isVisible();
    }

    public void setVisible(Supplier<Boolean> visible) {
        presentation.visible = visible;
    }

    public Supplier<Boolean> getVisible() {
        return presentation.visible;
    }

    public boolean isFullWidth() {
        return presentation.fullWidth;
    }

    public void setFullWidth(boolean fullWidth) {
        presentation.fullWidth = fullWidth;
    }

    public Setting fullWidth(boolean fullWidth) {
        setFullWidth(fullWidth);
        return this;
    }

    public String getNameKey() {
        return presentation.label;
    }

    public String getDescriptionKey() {
        return presentation.description;
    }

    public String getName() {
        return presentation.localizedName();
    }

    public String getRawName() {
        return presentation.label;
    }

    public String getDescription() {
        return presentation.localizedDescription();
    }

    public String getRawDescription() {
        return presentation.description == null ? "" : presentation.description;
    }

    @Deprecated
    public String getLocalizedName() {
        return getName();
    }

    @Deprecated
    public String getLocalizedDescription() {
        return getDescription();
    }

    /** Called once settings have been declared, before user changes or profile loads. */
    public void captureDefault() {
    }

    public boolean isModified() {
        return false;
    }

    public void reset() {
    }

    protected void notifyChange() {
        Consumer<Setting> listener = globalChangeListener;
        if (listener != null) listener.accept(this);
    }
}
