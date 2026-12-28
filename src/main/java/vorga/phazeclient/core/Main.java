package vorga.phazeclient.core;

import lombok.Getter;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.system.discord.DiscordManager;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.config.MenuPreferences;
import vorga.phazeclient.implement.menu.MenuUiSettings;
import vorga.phazeclient.implement.features.modules.client.Theme;

import java.util.Objects;

@Getter
public final class Main implements ModInitializer {
    private static volatile Main instance;
    private final ShutdownSteps shutdown = new ShutdownSteps();
    private final ScissorManager scissorManager = new ScissorManager();
    private final ModuleProvider moduleProvider = new ModuleProvider();
    private ConfigManager configManager;
    @Getter(lombok.AccessLevel.NONE)
    private Runnable clientCleanup;
    private final DiscordManager discordManager = new DiscordManager();

    public static Main getInstance() {
        Main current = instance;
        if (current == null) throw new IllegalStateException("Phaze accessed before Fabric initialization");
        return current;
    }

    private static synchronized boolean claim(Main owner) {
        if (instance == owner) return false;
        if (instance != null) throw new IllegalStateException("Duplicate Phaze entry point");
        // Only the accepted entry point can start profile I/O. Publish its dependencies together.
        owner.configManager = ConfigManager.open(MinecraftClient.getInstance(), owner.moduleProvider, menuPreferences());
        BuiltinModules.registerAll(owner.moduleProvider);
        owner.moduleProvider.seal(ClientModulePolicy.create());
        instance = owner;
        return true;
    }

    public static MenuPreferences menuPreferences() {
        return MenuUiSettings.getInstance();
    }

    public static Main getExistingInstance() {
        return instance;
    }

    public void registerClientCleanup(Runnable cleanup) {
        if (clientCleanup != null) throw new IllegalStateException("Client cleanup already registered");
        clientCleanup = Objects.requireNonNull(cleanup, "cleanup");
    }

    @Override
    public void onInitialize() {
        if (!claim(this)) return;
        HolyWorldFeatureControlService.getInstance().init();

        // Wiring events does not consume settings. Give the startup reader this time too.
        registerLifecycle();
        configManager.loadCurrentConfig();

        vorga.phazeclient.api.system.logging.FullLogRuntime.setEnabled(moduleProvider.get(Theme.class).fullLogs.isValue());
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                vorga.phazeclient.api.system.logging.FullLogRuntime::tick
        );

        vorga.phazeclient.api.feature.module.setting.Setting.setGlobalChangeListener(
                setting -> {
                    configManager.markDirty();
                    if (moduleProvider.get(setting.getModuleContext()) instanceof vorga.phazeclient.implement.features.modules.hud.RectHudModule) {
                        vorga.phazeclient.implement.hud.CustomHudRenderer.settingsChanged();
                    }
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
        discordManager.init();
        RemoteRulesService.getInstance().start();
        vorga.phazeclient.base.util.MessengerService.getInstance().start();
    }

    private void registerLifecycle() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> configManager.finishPendingOnExit(), "phaze-config-shutdown"));

        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(
                client -> shutdown.stop(
                        () -> configManager.beginShutdown(),
                        () -> {
                            ShutdownSteps.run("full log", () -> vorga.phazeclient.api.system.logging.FullLog.stop());
                            if (clientCleanup != null) clientCleanup.run();
                        },
                        () -> configManager.saveOnShutdown())
        );

        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> {
                    moduleProvider.resetConnectionState();
                    RemoteRulesService.getInstance().onJoin();
                    discordManager.onWorldJoin();
                }
        );
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    moduleProvider.resetConnectionState();
                    RemoteRulesService.getInstance().onDisconnect();
                    discordManager.onWorldDisconnect();
                }
        );
    }
}
