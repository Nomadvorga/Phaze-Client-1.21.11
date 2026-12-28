package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.function.Supplier;

/** Per-control metadata. The locale and visibility can change while a screen is open. */
final class SettingPresentation {
    final String label;
    final String description;
    String nameTranslationKey;
    String descriptionTranslationKey;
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
