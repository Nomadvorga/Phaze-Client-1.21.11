package vorga.phazeclient.api.feature.module;

import lombok.Getter;

import java.util.Locale;

@Getter
public enum ModuleCategory {
    OTHER("category.other"),
    UTILITIES("category.utilities"),
    HUD("category.hud"),
    SEARCH("category.search"),
    ALL("category.all");
    private final String localizationKey;
    ModuleCategory(String localizationKey) {
        this.localizationKey = localizationKey;
    }
    public String getLocalizedName() {
        return name();
    }
    public String getReadableName() {
        return getLocalizedName();
    }
    public String getIdentifier() {
        return this.name().toLowerCase(Locale.ROOT);
    }
}
