package vorga.phazeclient.core;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.system.discord.DiscordManager;
import vorga.phazeclient.api.system.logging.FullLogRuntime;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.PhazeHttpTransport;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.SkinAvatarService;
import vorga.phazeclient.core.client.HudSettingsObserver;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.cosmetics.CosmeticsSyncService;
import vorga.phazeclient.implement.features.modules.chat.ScreenshotClipboard;
import vorga.phazeclient.implement.features.modules.chat.Translator;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.menu.components.implement.other.ConfigShareApi;
import vorga.phazeclient.implement.waypoints.WaypointStore;

/** Composition root. Every service is owned here even if Fabric never calls the client initializer. */
record ClientServices(ClientLifetime lifetime, ModuleProvider modules, ConfigManager profiles, DiscordManager discord) {
    void start(Runnable flush, Runnable autoSave) {
        lifetime.onClose("HTTP transport", () -> PhazeHttpTransport.shutdown());
        lifetime.onClose("waypoints", () -> WaypointStore.shutdown());
        lifetime.onClose("profile sharing", () -> ConfigShareApi.shutdown());
        lifetime.onClose("translation", () -> Translator.getInstance().shutdown());
        lifetime.onClose("clipboard", () -> ScreenshotClipboard.shutdown());
        // Messenger preloads can start before the render owner has been installed.
        lifetime.onClose("avatar downloads", () -> SkinAvatarService.getInstance().stopDownloads());
        lifetime.onClose("cosmetic sync", () -> CosmeticsSyncService.getInstance().stop());

        var features = HolyWorldFeatureControlService.getInstance();
        lifetime.onClose("feature rules", features::stop);
        features.init();

        var rules = RemoteRulesService.getInstance();
        var hud = new HudSettingsObserver(modules);
        var events = new ClientEvents(lifetime, modules, profiles::markDirty, flush, hud::changed,
                discord, rules, features);
        events.register();
        profiles.loadCurrentConfig();
        FullLogRuntime.setEnabled(modules.get(Theme.class).fullLogs.isValue());

        subscribeSettings(lifetime, events);
        lifetime.onClose("module listener", () -> Module.setGlobalStateChangeListener(null));
        Module.setGlobalStateChangeListener(module -> {
            if (lifetime.active()) autoSave.run();
        });
        profiles.enableAutoSave();

        lifetime.onClose("Discord", discord::stopRPC);
        discord.init();
        lifetime.onClose("remote rules", rules::stop);
        rules.start();
        var messenger = MessengerService.getInstance();
        lifetime.onClose("messenger", messenger::stop);
        messenger.start();
    }

    static void subscribeSettings(ClientLifetime lifetime, ClientEvents events) {
        Setting.Subscription settings = Setting.subscribeGlobal(events::settingChanged);
        lifetime.onClose("settings listener", settings::close);
    }
}
