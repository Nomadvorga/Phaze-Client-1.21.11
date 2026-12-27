package vorga.phazeclient.core;

import lombok.Getter;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.system.discord.DiscordManager;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.config.MenuPreferences;
import vorga.phazeclient.implement.menu.MenuUiSettings;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.TpsHud;
import vorga.phazeclient.implement.features.modules.chat.AutoGG;
import vorga.phazeclient.implement.features.modules.input.AutoRespawn;
import vorga.phazeclient.implement.features.modules.camera.FreeLook;
import vorga.phazeclient.implement.features.modules.chat.Translator;
import vorga.phazeclient.implement.features.modules.camera.Zoom;

@Getter
public class Main implements ModInitializer {
    private static Main instance;
    private final ScissorManager scissorManager = new ScissorManager();
    private final ModuleProvider moduleProvider = new ModuleProvider();
    private final ConfigManager configManager = ConfigManager.getInstance();
    private final DiscordManager discordManager = new DiscordManager();

    public Main() {
        instance = this;
    }

    public static Main getInstance() {
        if (instance == null) {
            instance = new Main();
        }
        return instance;
    }

    public static MenuPreferences menuPreferences() {
        return MenuUiSettings.getInstance();
    }

    public static Main getExistingInstance() {
        return instance;
    }

    private static void resetConnectionState() {
        TpsHud.getInstance().resetSamples();
        AutoRespawn.getInstance().deactivate();
        AutoGG.getInstance().deactivate();
        Translator.getInstance().deactivate();
        Zoom.getInstance().deactivate();
        FreeLook.getInstance().deactivate();
    }

    @Override
    public void onInitialize() {
        HolyWorldFeatureControlService.getInstance().init();

        BuiltinModules.registerAll(moduleProvider);
        configManager.loadCurrentConfig();

        vorga.phazeclient.api.system.logging.FullLogRuntime.setEnabled(Theme.getInstance().fullLogs.isValue());
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                vorga.phazeclient.api.system.logging.FullLogRuntime::tick
        );

        vorga.phazeclient.api.feature.module.setting.Setting.setGlobalChangeListener(
                setting -> {
                    configManager.markDirty();
                    if (vorga.phazeclient.api.system.logging.FullLog.isEnabled()) {
                        vorga.phazeclient.api.system.logging.FullLogRuntime.settingChanged(setting);
                    }
                }
        );
        vorga.phazeclient.api.feature.module.Module.setGlobalStateChangeListener(
                module -> configManager.requestAutoSave()
        );
        configManager.enableAutoSave();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                client -> configManager.flushIfDirty()
        );
        Runtime.getRuntime().addShutdownHook(new Thread(() -> configManager.saveOnShutdown(), "phaze-config-shutdown"));

        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(
                client -> configManager.saveOnShutdown()
        );
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(
                client -> vorga.phazeclient.api.system.logging.FullLog.stop()
        );

        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> {
                    resetConnectionState();
                    RemoteRulesService.getInstance().onJoin();
                    discordManager.onWorldJoin();
                }
        );
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    resetConnectionState();
                    RemoteRulesService.getInstance().onDisconnect();
                    discordManager.onWorldDisconnect();
                }
        );
        discordManager.init();

        RemoteRulesService.getInstance().start();

        vorga.phazeclient.base.util.MessengerService.getInstance().start();
    }
}
