package vorga.phazeclient.core.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.SpecialGuiElementRegistry;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resource.ResourceType;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.system.discord.DiscordManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.core.ReloadSteps;
import vorga.phazeclient.core.ShutdownSteps;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuPanoramaRenderer;
import vorga.phazeclient.implement.menu.MenuPanoramaRegistry;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.implement.features.modules.graphics.MotionBlur;
import vorga.phazeclient.implement.features.modules.graphics.ColorCorrection;

public class ClientMain implements ClientModInitializer {
    private static final ShutdownSteps SHUTDOWN = new ShutdownSteps();
    private static final java.util.concurrent.atomic.AtomicBoolean INITIALIZED = new java.util.concurrent.atomic.AtomicBoolean();

    private static final KeyBinding.Category PHAZE_CATEGORY =
            KeyBinding.Category.create(Identifier.of("phaze", "phaze"));

    private static final KeyBinding OPEN_MENU_KEY = KeyBindingHelper.registerKeyBinding(
            new KeyBinding(
                    "key.phaze.open_menu",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_RIGHT_SHIFT,
                    PHAZE_CATEGORY
            )
    );

    private static final KeyBinding GROUP_PING_KEY = KeyBindingHelper.registerKeyBinding(
            new KeyBinding(
                    "key.phaze.group_ping",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_G,
                    PHAZE_CATEGORY
            )
    );

    @Override
    public void onInitializeClient() {
        if (!INITIALIZED.compareAndSet(false, true)) return;
        MenuPanoramaRegistry.reload();
        vorga.phazeclient.implement.update.UpdateService.checkAsync();
        vorga.phazeclient.implement.messenger.MessengerToasts.install();
        SpecialGuiElementRegistry.register(context ->
                new vorga.phazeclient.implement.cosmetics.CosmeticGuiElementRenderer(
                        context.vertexConsumers()));
        SpecialGuiElementRegistry.register(context ->
                new vorga.phazeclient.implement.hud.PaperDollGuiElementRenderer(context.vertexConsumers()));
        Main main = Main.getInstance();
        ModuleProvider modules = main.getModuleProvider();
        vorga.phazeclient.implement.hud.CustomHudRenderer.initializePanels(modules.getModules());
        ClientTickEvents.END_CLIENT_TICK.register(client -> onClientTick(client, modules));
        main.registerClientCleanup(() -> stopServices(modules, main.getDiscordManager()));
        ClientLifecycleEvents.CLIENT_STOPPING.register(this::closeResources);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientRenderResources.disconnect(client));
        // Preserve the depth seen by vanilla labels before accessories write to the world target.
        net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents.END_MAIN.register(
                context -> vorga.phazeclient.api.system.render.WorldOverlayRenderer.captureLabelDepth());
        net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents.END_MAIN.register(CosmeticsRenderer::drawTrails);

        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public void reload(ResourceManager manager) {
                // Resolve singletons inside each step so initialization failures are isolated too.
                ReloadSteps.run(
                        () -> vorga.phazeclient.base.util.ClientItemNames.reload(manager),
                        () -> MotionBlur.getInstance().shader.reload(),
                        () -> ColorCorrection.getInstance().shader.reload(),
                        MsdfFonts::onResourcesReloaded,
                        UiMsdfIconAtlas::onResourcesReloaded,
                        MenuPanoramaRenderer::onResourcesReloaded,
                        vorga.phazeclient.implement.hud.HudTextDraw::invalidateWidths,
                        () -> vorga.phazeclient.implement.features.modules.hud.PackDisplayHud.getInstance().onResourcesReloaded(MinecraftClient.getInstance()),
                        () -> vorga.phazeclient.implement.features.modules.hud.BossBarHud.getInstance().invalidateNameWidths(),
                        () -> ClientRenderResources.clear(MinecraftClient.getInstance())
                );
            }

            @Override
            public Identifier getFabricId() {
                return Identifier.of("phazeclient", "shader_reloader");
            }
        });
    }

    private void onClientTick(MinecraftClient client, ModuleProvider modules) {
        if (!client.isWindowFocused()) {
            modules.releaseInputs();
        }
        vorga.phazeclient.implement.hud.CustomHudRenderer.tickPanels(client);
        vorga.phazeclient.implement.features.modules.hud.ComboCounterHud.getInstance().expireIfIdle();
        vorga.phazeclient.implement.cosmetics.CosmeticsSyncService.getInstance().tick(client);
        while (OPEN_MENU_KEY.wasPressed()) {
            if (client.currentScreen instanceof MenuScreen) {
                client.setScreen(null);
            } else {
                MenuScreen.INSTANCE.openGui();
            }
        }
        vorga.phazeclient.implement.messenger.ChatWorld.tick(client, GROUP_PING_KEY);

    }

    private static void stopServices(ModuleProvider modules, DiscordManager discord) {
        ShutdownSteps.run("statistics", () -> {
            for (var module : modules.getModules()) {
                if (module instanceof vorga.phazeclient.implement.features.modules.hud.PvpStatsHud panel)
                    ShutdownSteps.run(panel.getIdentifier(), panel::saveHistory);
            }
        });
        ShutdownSteps.run("waypoints", () -> vorga.phazeclient.implement.waypoints.WaypointStore.flushPending());
        ShutdownSteps.run("profile sharing", () -> vorga.phazeclient.implement.menu.components.implement.other.ConfigShareApi.shutdown());
        ShutdownSteps.run("messenger", () -> vorga.phazeclient.base.util.MessengerService.getInstance().stop());
        ShutdownSteps.run("remote rules", () -> vorga.phazeclient.base.util.RemoteRulesService.getInstance().stop());
        ShutdownSteps.run("Discord", discord::stopRPC);
    }

    private void closeResources(MinecraftClient client) {
        SHUTDOWN.once(() -> {
            ShutdownSteps.run("render resources", () -> ClientRenderResources.close(client));
            ShutdownSteps.run("loading screen", () -> vorga.phazeclient.implement.menu.loading.BootstrapLoadingRenderer.close());
        });
    }
}
