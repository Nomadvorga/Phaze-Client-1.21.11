package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Per-control metadata. The locale and visibility can change while a screen is open. */
final class SettingPresentation {
    private static final Pattern SEPARATORS = Pattern.compile("[^a-z0-9]+");
    final String label;
    final String description;
    String nameTranslationKey;
    String descriptionTranslationKey;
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
        String id = segment(configId);
        String path = parent + "." + id;
        if (nameTranslationKey != null || id.isEmpty()) return path;
        LocalizationManager catalog = LocalizationManager.getInstance();
        // A separate fallback caption may belong to an extension with an unrelated but similar ID.
        boolean useShared = configId.equals(label);
        nameTranslationKey = resolve(catalog, path, id, ".name", useShared);
        if (nameTranslationKey == null && useShared && catalog.hasKey("setting." + id)) {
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

    // Resolve fixed profile tokens once at registration. Dynamic provider names are literal user data.
    void bindOptions(String path, List<String> values) {
        if (values == null || values.isEmpty()) return;
        LocalizationManager catalog = LocalizationManager.getInstance();
        for (String value : values) {
            if (optionKeys.containsKey(value)) continue;
            String id = segment(value);
            if (id.isEmpty()) continue;
            String scoped = path + ".option." + id;
            if (catalog.hasKey(scoped)) setOptionKey(value, scoped);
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

    boolean isVisible() {
        return visible == null || visible.get();
    }

    String localizedName() {
        LocalizationManager manager = LocalizationManager.getInstance();
        return nameTranslationKey == null ? manager.translate(label) : manager.getOrDefault(nameTranslationKey, label);
    }

    String localizedDescription() {
        if (description == null || description.isEmpty()) return "";
        LocalizationManager manager = LocalizationManager.getInstance();
        return descriptionTranslationKey == null ? manager.translate(description)
                : manager.getOrDefault(descriptionTranslationKey, description);
    }
}
