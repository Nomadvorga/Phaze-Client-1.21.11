package vorga.phazeclient.core.client;

import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.hud.CustomHudRenderer;

/** Resolves the setting by its registered module, including inherited HUD settings. */
public record HudSettingsObserver(ModuleProvider modules, Runnable invalidate) {
    public HudSettingsObserver(ModuleProvider modules) {
        this(modules, CustomHudRenderer::settingsChanged);
    }

    public void changed(Setting setting) {
        if (modules.get(setting.getModuleContext()) instanceof RectHudModule) {
            invalidate.run();
        }
    }
}
