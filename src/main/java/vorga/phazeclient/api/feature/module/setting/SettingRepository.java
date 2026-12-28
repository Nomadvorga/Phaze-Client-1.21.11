package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.feature.module.setting.implement.ButtonSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiColorSetting;
import vorga.phazeclient.base.trait.Setupable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

public class SettingRepository implements Setupable {
    private final List<Setting> settings = new ArrayList<>();
    private final List<Setting> view = Collections.unmodifiableList(settings);
    private final SettingLayout layout = new SettingLayout();
    private final String moduleId;

    public SettingRepository() {
        this(null);
    }

    protected SettingRepository(String moduleId) {
        this.moduleId = moduleId;
    }

    protected final String settingOwner() {
        return moduleId;
    }

    public final SettingLayout settingLayout() {
        return layout;
    }

    @Override
    public final void setup(Setting... additions) {
        if (moduleId != null) {
            // Validate the whole batch before capturing a default or sealing any group.
            // Flat profiles store module state and key alongside the root settings.
            Set<String> ids = new HashSet<>(List.of("enabled", "bind"));
            Set<Setting> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Setting setting : settings) validate(setting, ids, seen);
            for (Setting setting : additions) validate(setting, ids, seen);
            String path = "control." + moduleId;
            for (Setting setting : additions) bind(setting, path);
        }
        Collections.addAll(settings, additions);
    }

    private void validate(Setting setting, Set<String> siblings, Set<Setting> seen) {
        validateOwner(setting, seen);
        if (persisted(setting) && !siblings.add(setting.getConfigId())) {
            throw new IllegalStateException("Duplicate setting ID in " + moduleId + ": " + setting.getConfigId());
        }
        if (setting instanceof GroupSetting group) {
            Set<String> children = new HashSet<>();
            if (group.isSaveToConfig()) children.add("state");
            for (Setting child : group.getSubSettings()) validate(child, children, seen);
        } else if (setting instanceof MultiColorSetting palette) {
            // Colors are bound during default capture, but stored by position in an array.
            for (Setting color : palette.getColors()) validateOwner(color, seen);
        }
    }

    private void validateOwner(Setting setting, Set<Setting> seen) {
        setting.checkModuleContext(moduleId);
        if (!seen.add(setting)) {
            throw new IllegalStateException("Repeated or cyclic setting in " + moduleId + ": " + setting.getConfigId());
        }
    }

    private static boolean persisted(Setting setting) {
        return setting.isSaveToConfig() && !(setting instanceof ButtonSetting);
    }

    private void bind(Setting setting, String parent) {
        String path = setting.bindPresentation(parent);
        setting.setModuleContext(moduleId);
        setting.captureDefault();
        if (setting instanceof GroupSetting group) {
            for (Setting child : group.getSubSettings()) bind(child, path);
        }
    }

    /** Subclasses may refine the inherited controls while constructing a module. */
    protected final void removeSetting(Setting setting) {
        settings.remove(setting);
    }

    protected final void clearSettings() {
        // Row declarations can still apply to inherited controls registered again by the subclass.
        settings.clear();
    }

    /** Bind adjacent controls. When either disappears the other gets the complete row. */
    protected final void pair(Setting left, Setting right) {
        layout.pair(left, right);
    }

    /** Stable, case-sensitive lookup. Never consults UI captions or the active locale. */
    public final Setting getByConfigId(String id) {
        Setting fallback = null;
        for (Setting setting : settings) {
            if (!setting.getConfigId().equals(id)) continue;
            if (persisted(setting)) return setting;
            if (fallback == null) fallback = setting;
        }
        return fallback;
    }

    public Setting get(String name) {
        Setting exact = getByConfigId(name);
        if (exact != null) return exact;
        // Preserve older lookups by English label, including non-persisted section titles.
        for (Setting setting : settings) {
            if (setting.getNameKey().equalsIgnoreCase(name)) return setting;
        }
        return null;
    }

    public final List<Setting> settings() {
        return view;
    }
}
