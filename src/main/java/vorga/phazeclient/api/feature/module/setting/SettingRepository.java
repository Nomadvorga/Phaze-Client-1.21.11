package vorga.phazeclient.api.feature.module.setting;

import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import vorga.phazeclient.base.trait.Setupable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class SettingRepository implements Setupable {
    List<Setting> settings = new ArrayList<>();
    List<Setting> view = Collections.unmodifiableList(settings);

    SettingLayout layout = new SettingLayout();

    public final SettingLayout settingLayout() {
        return layout;
    }

    @Override
    public void setup(Setting... setting) {
        Collections.addAll(settings, setting);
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

    public Setting get(String name) {
        return settings.stream()
                .filter(setting -> setting.getNameKey().equalsIgnoreCase(name))
                .findFirst()
                .orElse(null);
    }

    public final List<Setting> settings() {
        return view;
    }
}
