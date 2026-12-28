package vorga.phazeclient.core;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.system.discord.DiscordManager;
import vorga.phazeclient.api.system.logging.FullLog;
import vorga.phazeclient.api.system.logging.FullLogRuntime;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.implement.cosmetics.CosmeticsSyncService;

import java.util.function.Consumer;

/** Permanent Fabric listeners become inert as soon as shutdown or rollback begins. */
record ClientEvents(ClientLifetime lifetime, ModuleProvider modules, Runnable dirty, Runnable flush,
                    Consumer<Setting> settingsObserver, DiscordManager discord, RemoteRulesService rules,
                    HolyWorldFeatureControlService features) {
    void register() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> lifetime.stop());
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> join(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> disconnect());
    }

    private void tick(MinecraftClient client) {
        if (!lifetime.active()) return;
        FullLogRuntime.tick(client);
        flush.run();
    }

    void settingChanged(Setting setting) {
        if (!lifetime.active()) return;
        dirty.run();
        settingsObserver.accept(setting);
        if (FullLog.isEnabled()) FullLogRuntime.settingChanged(setting);
    }

    private void join(MinecraftClient client) {
        if (!lifetime.active()) return;
        features.onJoin(client);
        modules.resetConnectionState();
        rules.onJoin();
        discord.onWorldJoin();
    }

    private void disconnect() {
        if (!lifetime.active()) return;
        features.resetCache();
        modules.resetConnectionState();
        rules.onDisconnect();
        CosmeticsSyncService.getInstance().onDisconnect();
        discord.onWorldDisconnect();
    }
}
