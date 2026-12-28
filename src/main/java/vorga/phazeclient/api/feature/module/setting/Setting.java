package vorga.phazeclient.api.feature.module.setting;

import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.function.Supplier;

public class Setting {
    private final String configId;
    private final SettingPresentation presentation;
    @Getter
    private String moduleContext;
    @Getter @Setter
    private boolean saveToConfig = true;
    private static volatile Consumer<Setting> globalChangeListener;
    private static final SettingChanges<Setting> GLOBAL_CHANGES = new SettingChanges<>();
    private volatile SettingChanges<Setting> changes;

    @FunctionalInterface
    public interface Subscription extends AutoCloseable {
        @Override
        void close();
    }

    /** Legacy single slot. Passing null clears only this slot, never other owners' subscriptions. */
    public static void setGlobalChangeListener(Consumer<Setting> listener) {
        globalChangeListener = listener;
    }

    /** Observes writes, including changes to a preserved profile token with the same effective value. */
    public static Subscription subscribeGlobal(Consumer<Setting> listener) {
        return GLOBAL_CHANGES.subscribe(listener)::run;
    }

    /** Synchronous on the writer's thread. The caller owns the returned, idempotent handle. */
    public final synchronized Subscription subscribe(Consumer<Setting> listener) {
        if (changes == null) changes = new SettingChanges<>();
        return changes.subscribe(listener)::run;
    }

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
        this.presentation = new SettingPresentation(label == null || label.isBlank() ? configId : label, description);
    }

    /** Live presentation view. Reading it cannot mutate the stored value or profile identity. */
    public final SettingPresentation presentation() {
        return presentation;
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
        return presentation.getNameTranslationKey();
    }

    public final String getDescriptionTranslationKey() {
        return presentation.getDescriptionTranslationKey();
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

    protected final void setCaption(String key, String fallback) {
        if (moduleContext != null) throw new IllegalStateException("Caption already registered: " + configId);
        presentation.setCaption(key, fallback);
    }

    public final String getOptionLabel(String value) {
        return presentation.localizedOption(value);
    }

    public boolean isVisible() {
        return presentation.isVisible();
    }

    public void setVisible(Supplier<Boolean> visible) {
        presentation.setVisible(visible);
    }

    public Supplier<Boolean> getVisible() {
        return presentation.getVisible();
    }

    public boolean isFullWidth() {
        return presentation.isFullWidth();
    }

    public void setFullWidth(boolean fullWidth) {
        presentation.setFullWidth(fullWidth);
    }

    public final void setFullWidthWhen(BooleanSupplier condition) {
        presentation.setFullWidthWhen(condition);
    }

    protected final void setDescriptionFilter(UnaryOperator<String> filter) {
        presentation.setDescriptionFilter(filter);
    }

    public Setting fullWidth(boolean fullWidth) {
        setFullWidth(fullWidth);
        return this;
    }

    public String getNameKey() {
        return presentation.getLabel();
    }

    public String getDescriptionKey() {
        return presentation.getDescription();
    }

    public String getName() {
        return presentation.localizedName();
    }

    public String getRawName() {
        return presentation.getLabel();
    }

    public String getDescription() {
        return presentation.localizedDescription();
    }

    public String getRawDescription() {
        return presentation.getDescription() == null ? "" : presentation.getDescription();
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
        GLOBAL_CHANGES.publish(this);
        SettingChanges<Setting> local = changes;
        if (local != null) local.publish(this);
    }
}
