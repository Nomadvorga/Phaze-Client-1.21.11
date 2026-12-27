package vorga.phazeclient.core.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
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
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuPanoramaRenderer;
import vorga.phazeclient.implement.menu.MenuPanoramaRegistry;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.implement.features.modules.graphics.MotionBlur;
import vorga.phazeclient.implement.features.modules.graphics.ColorCorrection;

public class ClientMain implements ClientModInitializer {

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
        MenuPanoramaRegistry.ensureDirectoryExists();
        vorga.phazeclient.implement.update.UpdateService.checkAsync();
        vorga.phazeclient.implement.messenger.MessengerToasts.install();
        SpecialGuiElementRegistry.register(context ->
                new vorga.phazeclient.implement.cosmetics.CosmeticGuiElementRenderer(
                        context.vertexConsumers()));
        SpecialGuiElementRegistry.register(context ->
                new vorga.phazeclient.implement.hud.PaperDollGuiElementRenderer(context.vertexConsumers()));
        vorga.phazeclient.implement.hud.CustomHudRenderer.initializePanels(
                vorga.phazeclient.core.Main.getInstance().getModuleProvider().getModules());
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(this::onClientStopping);
        net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents.END_MAIN.register(CosmeticsRenderer::drawTrails);

        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public void reload(ResourceManager manager) {
                vorga.phazeclient.base.util.ClientItemNames.reload(manager);
                MotionBlur.getInstance().shader.reload();
                ColorCorrection.getInstance().shader.reload();
                MsdfFonts.onResourcesReloaded();
                UiMsdfIconAtlas.onResourcesReloaded();
                MenuPanoramaRenderer.onResourcesReloaded();
                vorga.phazeclient.implement.hud.HudTextDraw.invalidateWidths();
                vorga.phazeclient.implement.features.modules.hud.PackDisplayHud.getInstance().onResourcesReloaded(MinecraftClient.getInstance());
                vorga.phazeclient.implement.features.modules.hud.BossBarHud.getInstance().invalidateNameWidths();
                ClientRenderResources.clear(MinecraftClient.getInstance());
            }

            @Override
            public Identifier getFabricId() {
                return Identifier.of("phazeclient", "shader_reloader");
            }
        });
    }

    private void onClientTick(MinecraftClient client) {
        if (!client.isWindowFocused()) {
            vorga.phazeclient.implement.features.modules.camera.Zoom.getInstance().deactivate();
            vorga.phazeclient.implement.features.modules.camera.FreeLook.getInstance().deactivate();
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

    private void onClientStopping(MinecraftClient client) {
        for (var module : vorga.phazeclient.core.Main.getInstance().getModuleProvider().getModules()) {
            if (module instanceof vorga.phazeclient.implement.features.modules.hud.PvpStatsHud panel) panel.saveHistory();
        }
        vorga.phazeclient.core.Main.getInstance().getConfigManager().saveOnShutdown();
        vorga.phazeclient.implement.waypoints.WaypointStore.flushPending();
        ClientRenderResources.close(client);
        vorga.phazeclient.base.util.MessengerService.getInstance().stop();
        vorga.phazeclient.base.util.RemoteRulesService.getInstance().stop();
        vorga.phazeclient.core.Main.getInstance().getDiscordManager().stopRPC();
        vorga.phazeclient.implement.menu.loading.BootstrapLoadingRenderer.close();
    }
}
