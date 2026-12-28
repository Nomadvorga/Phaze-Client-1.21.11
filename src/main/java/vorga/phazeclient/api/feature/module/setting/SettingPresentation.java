package vorga.phazeclient.api.feature.module.setting;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/** Per-control metadata. The locale and visibility can change while a screen is open. */
public final class SettingPresentation {
    private static final Pattern SEPARATORS = Pattern.compile("[^a-z0-9]+");
    @Getter private final String label;
    @Getter private final String description;
    @Getter private String nameTranslationKey;
    @Getter private String descriptionTranslationKey;
    private Map<String, String> optionKeys = Map.of();
    @Getter @Setter(AccessLevel.PACKAGE) private Supplier<Boolean> visible;
    private boolean fullWidth;
    @Setter(AccessLevel.PACKAGE) private BooleanSupplier fullWidthWhen;
    @Setter(AccessLevel.PACKAGE) private UnaryOperator<String> descriptionFilter;
    @Getter private String caption = "";
    @Getter private String captionKey;

    SettingPresentation(String label, String description) {
        this.label = label;
        this.description = description;
    }

    void setLocalizationKeys(String nameKey, String descriptionKey) {
        nameTranslationKey = nameKey;
        descriptionTranslationKey = descriptionKey == null || descriptionKey.isBlank() ? null : descriptionKey;
    }

    /** Only the catalog path is normalized. The profile keeps the exact original ID. */
    private static String segment(String configId) {
        String id = SEPARATORS.matcher(configId.toLowerCase(Locale.ROOT)).replaceAll("_");
        if (id.equals("_")) return "";
        return id.substring(id.startsWith("_") ? 1 : 0, id.length() - (id.endsWith("_") ? 1 : 0));
    }

    /** Resolve stable IDs once. Locale changes only select the translated values. */
    String bind(String parent, String configId) {
        String id = segment(configId);
        String path = parent + "." + id;
        if (nameTranslationKey != null || id.isEmpty()) return path;
        LocalizationManager catalog = LocalizationManager.getInstance();
        // Match the historical token, never the editable caption. A different-case extension ID
        // must not accidentally inherit the label or hint of a built-in setting.
        boolean useShared = catalog.matchesEnglish("setting." + id, configId)
                || catalog.matchesEnglish("control.shared." + id + ".name", configId);
        nameTranslationKey = resolve(catalog, path, id, ".name", useShared);
        if (nameTranslationKey == null && catalog.matchesEnglish("setting." + id, configId)) {
            nameTranslationKey = "setting." + id;
        }
        if (description != null && !description.isEmpty()) {
            descriptionTranslationKey = resolve(catalog, path, id, ".description", useShared);
        }
        return path;
    }

    private static String resolve(LocalizationManager catalog, String path, String id, String suffix, boolean useShared) {
        String scoped = path + suffix;
        if (catalog.hasKey(scoped)) return scoped;
        if (!useShared) return null;
        String shared = "control.shared." + id + suffix;
        return catalog.hasKey(shared) ? shared : null;
    }

    void setOptionKey(String value, String key) {
        if (optionKeys.isEmpty()) optionKeys = new HashMap<>();
        optionKeys.put(value, key);
    }

    void retainOptionKeys(Set<String> tokens) {
        if (!optionKeys.isEmpty()) optionKeys.keySet().retainAll(tokens);
    }

    // Resolve fixed profile tokens once at registration. Dynamic provider names are literal user data.
    void bindOptions(String path, List<String> values) {
        if (values == null || values.isEmpty()) return;
        LocalizationManager catalog = LocalizationManager.getInstance();
        for (String value : values) {
            if (optionKeys.containsKey(value)) continue;
            String id = segment(value);
            if (id.isEmpty()) continue;
            String scoped = path + ".option." + id;
            if (catalog.matchesEnglish(scoped, value)) setOptionKey(value, scoped);
            else if (catalog.matchesEnglish("choice." + id, value)) setOptionKey(value, "choice." + id);
            else if (catalog.matchesEnglish("setting." + id, value)) setOptionKey(value, "setting." + id);
        }
    }

    public String optionKey(String value) {
        return value == null ? null : optionKeys.get(value);
    }

    public String localizedOption(String value) {
        return LocalizationManager.getInstance().getOrDefault(optionKey(value), value);
    }

    void setCaption(String key, String fallback) {
        captionKey = key;
        caption = fallback == null ? "" : fallback;
    }

    /** Secondary text (button or item row). User-provided text without a key is literal. */
    public String localizedCaption() {
        return LocalizationManager.getInstance().getOrDefault(captionKey, caption);
    }

    public boolean isVisible() {
        return visible == null || visible.get();
    }

    void setFullWidth(boolean fullWidth) {
        this.fullWidth = fullWidth;
        fullWidthWhen = null;
    }

    public boolean isFullWidth() {
        return fullWidthWhen != null ? fullWidthWhen.getAsBoolean() : fullWidth;
    }

    public String localizedName() {
        return LocalizationManager.getInstance().getOrDefault(nameTranslationKey, label);
    }

    public String localizedDescription() {
        String hint = LocalizationManager.getInstance().getOrDefault(descriptionTranslationKey, description == null ? "" : description);
        return descriptionFilter == null ? hint : descriptionFilter.apply(hint);
    }
}
