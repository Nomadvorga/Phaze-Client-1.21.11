package vorga.phazeclient.api.feature.module.setting;

import vorga.phazeclient.api.feature.module.setting.implement.ButtonSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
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
            Set<String> ids = new HashSet<>();
            for (Setting setting : settings) reserveId(ids, setting);
            Set<GroupSetting> parents = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Setting setting : additions) validate(setting, ids, parents);
            String path = "control." + moduleId;
            for (Setting setting : additions) bind(setting, path);
        }
        Collections.addAll(settings, additions);
    }

    private void validate(Setting setting, Set<String> siblings, Set<GroupSetting> parents) {
        if (setting.getModuleContext() != null && !moduleId.equals(setting.getModuleContext())) {
            throw new IllegalStateException("Setting already bound to " + setting.getModuleContext() + "/" + setting.getConfigId());
        }
        reserveId(siblings, setting);
        if (setting instanceof GroupSetting group) {
            if (!parents.add(group)) throw new IllegalStateException("Cyclic setting group: " + group.getConfigId());
            Set<String> children = new HashSet<>();
            for (Setting child : group.getSubSettings()) validate(child, children, parents);
            parents.remove(group);
        }
    }

    private void reserveId(Set<String> ids, Setting setting) {
        if (setting.isSaveToConfig() && !(setting instanceof ButtonSetting) && !ids.add(setting.getConfigId())) {
            throw new IllegalStateException("Duplicate setting ID in " + moduleId + ": " + setting.getConfigId());
        }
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
        for (Setting setting : settings) {
            if (setting.getConfigId().equals(id)) return setting;
        }
        return null;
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
