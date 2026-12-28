package vorga.phazeclient.core.client;

import net.fabricmc.api.ClientModInitializer;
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
    private KeyBinding openMenuKey;
    private KeyBinding groupPingKey;

    @Override
    public void onInitializeClient() {
        Main main = Main.getInstance();
        main.initializeClient(() -> initialize(main));
    }

    private void initialize(Main main) {
        ModuleProvider modules = main.getModuleProvider();
        main.registerClientCleanup(() -> closeResources(modules));
        var category = KeyBinding.Category.create(Identifier.of("phaze", "phaze"));
        openMenuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.phaze.open_menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, category));
        groupPingKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.phaze.group_ping", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, category));
        MenuPanoramaRegistry.reload();
        vorga.phazeclient.implement.update.UpdateService.checkAsync();
        vorga.phazeclient.implement.messenger.MessengerToasts.install();
        SpecialGuiElementRegistry.register(context ->
                new vorga.phazeclient.implement.cosmetics.CosmeticGuiElementRenderer(
                        context.vertexConsumers()));
        SpecialGuiElementRegistry.register(context ->
                new vorga.phazeclient.implement.hud.PaperDollGuiElementRenderer(context.vertexConsumers()));
        vorga.phazeclient.implement.hud.CustomHudRenderer.initializePanels(modules.getModules());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (main.isActive()) onClientTick(client, modules);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (main.isActive()) ClientRenderResources.disconnect(client);
        });
        // Preserve the depth seen by vanilla labels before accessories write to the world target.
        net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents.END_MAIN.register(
                context -> {
                    if (main.isActive()) vorga.phazeclient.api.system.render.WorldOverlayRenderer.captureLabelDepth();
                });
        net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents.END_MAIN.register(context -> {
            if (main.isActive()) CosmeticsRenderer.drawTrails(context);
        });

        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public void reload(ResourceManager manager) {
                if (!main.isActive()) return;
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
        while (openMenuKey.wasPressed()) {
            if (client.currentScreen instanceof MenuScreen) {
                client.setScreen(null);
            } else {
                MenuScreen.INSTANCE.openGui();
            }
        }
        vorga.phazeclient.implement.messenger.ChatWorld.tick(client, groupPingKey);

    }

    private static void closeResources(ModuleProvider modules) {
        ShutdownSteps.run("updates", () -> vorga.phazeclient.implement.update.UpdateService.getInstance().stop());
        ShutdownSteps.run("pack previews", () -> vorga.phazeclient.implement.features.modules.packs.PackPreviewRenderer.shutdown());
        ShutdownSteps.run("statistics", () -> {
            for (var module : modules.getModules()) {
                if (module instanceof vorga.phazeclient.implement.features.modules.hud.PvpStatsHud panel)
                    ShutdownSteps.run(panel.getIdentifier(), panel::saveHistory);
            }
        });
        ShutdownSteps.run("render resources", () -> ClientRenderResources.close(MinecraftClient.getInstance()));
        ShutdownSteps.run("loading screen", () -> vorga.phazeclient.implement.menu.loading.BootstrapLoadingRenderer.close());
    }
}
