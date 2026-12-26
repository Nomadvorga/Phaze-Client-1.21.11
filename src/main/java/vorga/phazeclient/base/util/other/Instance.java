package vorga.phazeclient.base.util.other;

import lombok.experimental.UtilityClass;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.core.Main;

@UtilityClass
public class Instance {
    public <T extends Module> T get(Class<T> clazz) {
        return Main.getInstance().getModuleProvider().get(clazz);
    }

    public <T extends Module> T get(String module) {
        return Main.getInstance().getModuleProvider().get(module);
    }
}
