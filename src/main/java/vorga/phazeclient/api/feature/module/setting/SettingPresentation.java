package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.function.Supplier;

/** Per-control metadata. The locale and visibility can change while a screen is open. */
final class SettingPresentation {
    final String label;
    final String description;
    Supplier<Boolean> visible;
    boolean fullWidth;

    SettingPresentation(String label, String description) {
        this.label = label;
        this.description = description;
    }

    boolean isVisible() {
        return visible == null || visible.get();
    }

    String localizedName() {
        return LocalizationManager.getInstance().translate(label);
    }

    String localizedDescription() {
        if (description == null || description.isEmpty()) return "";
        return LocalizationManager.getInstance().translate(description);
    }
}
