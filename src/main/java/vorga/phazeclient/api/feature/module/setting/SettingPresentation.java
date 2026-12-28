package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Per-control metadata. The locale and visibility can change while a screen is open. */
final class SettingPresentation {
    private static final Pattern SEPARATORS = Pattern.compile("[^a-z0-9]+");
    final String label;
    final String description;
    String nameTranslationKey;
    String descriptionTranslationKey;
    private boolean registered;
    private Map<String, String> optionKeys = Map.of();
    Supplier<Boolean> visible;
    boolean fullWidth;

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
        registered = true;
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

    String optionKey(String value) {
        return value == null ? null : optionKeys.get(value);
    }

    String localizedOption(String value) {
        return LocalizationManager.getInstance().getOrDefault(optionKey(value), value);
    }

    String rowCaption(String key, String fallback) {
        LocalizationManager manager = LocalizationManager.getInstance();
        if (key != null) return manager.getOrDefault(key, fallback);
        return label.equals(fallback) ? localizedName() : manager.translate(fallback);
    }

    boolean isVisible() {
        return visible == null || visible.get();
    }

    String localizedName() {
        LocalizationManager manager = LocalizationManager.getInstance();
        if (!registered && nameTranslationKey == null) return manager.translate(label);
        return manager.getOrDefault(nameTranslationKey, label);
    }

    String localizedDescription() {
        if (description == null || description.isEmpty()) return "";
        LocalizationManager manager = LocalizationManager.getInstance();
        if (!registered && descriptionTranslationKey == null) return manager.translate(description);
        return manager.getOrDefault(descriptionTranslationKey, description);
    }
}
