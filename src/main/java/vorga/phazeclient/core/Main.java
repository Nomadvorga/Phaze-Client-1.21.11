package vorga.phazeclient.core;

import net.fabricmc.api.ModInitializer;
import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.system.discord.DiscordManager;
import vorga.phazeclient.api.system.logging.FullLog;
import vorga.phazeclient.api.system.logging.FullLogRuntime;
import vorga.phazeclient.api.system.logging.FullLogConsole;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.config.MenuPreferences;
import vorga.phazeclient.implement.menu.MenuUiSettings;

import java.util.Objects;

public final class Main implements ModInitializer {
    private static volatile Main instance;
    private static boolean claimed;
    private final ShutdownSteps shutdown = new ShutdownSteps();
    private final ClientLifetime lifetime = new ClientLifetime(this::saveAndStop);
    private final ScissorManager scissorManager = new ScissorManager();
    private final ModuleProvider moduleProvider = new ModuleProvider();
    private final DiscordManager discordManager = new DiscordManager();
    private ConfigManager configManager;
    private Runnable clientCleanup;

    public static Main getInstance() {
        Main current = instance;
        if (current == null) throw new IllegalStateException("Phaze accessed before Fabric initialization");
        return current;
    }

    public static Main getExistingInstance() {
        return instance;
    }

    public static MenuPreferences menuPreferences() {
        return MenuUiSettings.getInstance();
    }

    public ScissorManager getScissorManager() { return scissorManager; }
    public ModuleProvider getModuleProvider() { return moduleProvider; }
    public ConfigManager getConfigManager() { return configManager; }
    public DiscordManager getDiscordManager() { return discordManager; }
    public boolean isActive() { return lifetime.active(); }

    private static synchronized boolean claim(Main owner) {
        if (instance == owner) return false;
        // Fabric registrations cannot be undone or repeated after a failed initialization.
        if (claimed) throw new IllegalStateException("Duplicate Phaze entry point");
        claimed = true;
        return true;
    }

    @Override
    public void onInitialize() {
        if (!claim(this)) return;
        lifetime.start(() -> {
            lifetime.afterProfiles("entry point", () -> instance = null);
            lifetime.afterProfiles("log hooks", () -> FullLogConsole.shutdown());
            lifetime.afterProfiles("full log", () -> FullLog.stop());
            lifetime.afterProfiles("log listeners", () -> FullLogRuntime.setEnabled(false));
            // Overlap profile reads with module registration. Publish only the sealed dependencies.
            configManager = ConfigManager.open(MinecraftClient.getInstance(), moduleProvider, menuPreferences());
            lifetime.afterProfiles("profile I/O", configManager::close);
            BuiltinModules.registerAll(moduleProvider);
            moduleProvider.seal(ClientModulePolicy.create());
            instance = this;
            Thread hook = new Thread(() -> configManager.finishPendingOnExit(), "phaze-config-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);
            lifetime.afterProfiles("profile exit hook", () -> Runtime.getRuntime().removeShutdownHook(hook));
            new ClientServices(lifetime, moduleProvider, configManager, discordManager).start(
                    () -> configManager.flushIfDirty(), () -> configManager.requestAutoSave());
        });
    }

    private void saveAndStop(Runnable services) {
        shutdown.stop(() -> configManager.beginShutdown(), services, () -> configManager.saveOnShutdown());
    }

    public synchronized void registerClientCleanup(Runnable cleanup) {
        if (clientCleanup != null) throw new IllegalStateException("Client cleanup already registered");
        clientCleanup = Objects.requireNonNull(cleanup, "cleanup");
    }

    public void initializeClient(Runnable setup) {
        lifetime.startClient(() -> {
            lifetime.onClose("client resources", () -> {
                if (clientCleanup != null) clientCleanup.run();
            });
            setup.run();
        });
    }
}
