package vorga.phazeclient.test;

import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.Click;
import net.minecraft.client.input.MouseInput;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.menu.MenuScreen;

import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.HashSet;
import java.util.stream.Collectors;

public final class PortSmokeClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        context.runOnClient(client -> {
            verifyModSet();
            org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().audit();
            RuntimeMixinChecks.verify();
            Main owner = Main.getInstance();
            owner.onInitialize(); // Re-entry must not register new listeners or load a profile twice.
            try {
                new Main().onInitialize();
                throw new AssertionError("A duplicate Fabric entry point replaced the original owner");
            } catch (IllegalStateException expected) {
                if (Main.getExistingInstance() != owner || !"Duplicate Phaze entry point".equals(expected.getMessage())) throw expected;
            }
            verifyCatalog();
            PortGpuCaptureChecks.verify(client);
            client.options.pauseOnLostFocus = false;
            client.options.getViewDistance().setValue(2);
            MenuScreen.INSTANCE.openGui();
            MenuScreen.INSTANCE.openModuleDetail(Theme.getInstance());
        });
        context.waitTicks(20);
        System.out.println("Port smoke GUI screenshot: " + context.takeScreenshot("port-menu"));
        for (int scale : new int[]{2, 3, 4}) {
            context.runOnClient(client -> {
                client.options.getGuiScale().setValue(scale);
                client.onResolutionChanged();
            });
            context.waitTicks(5);
            System.out.println("Port smoke scaled GUI screenshot: " + context.takeScreenshot("port-menu-scale-" + scale));
        }
        verifyMenuDrag(context);
        verifyMenuResize(context);
        context.runOnClient(client -> {
            MenuScreen.INSTANCE.closeModuleDetail();
            client.setScreen(null);
        });
        // Fabric advances the integrated server with the client. Keep the loading screen cheap on Mesa.
        context.getInput().resizeWindow(480, 270);
        try (var world = context.worldBuilder().create()) {
            context.getInput().resizeWindow(1280, 720);
            context.waitFor(client -> client.player != null && client.world != null && client.getOverlay() == null);
            verifyPetVisibility(context);
            context.runOnClient(PortSmokeClientTest::verifyVisualWeather);
            context.runOnClient(vorga.phazeclient.implement.features.modules.chat.MentionHighlightChecks::run);
            context.runOnClient(client -> {
                Set<String> visuals = Set.of("glint_colorizer", "low_health_warning", "predictions",
                        "oldanimations", "hit_range", "hitboxcustomizer", "bossbar_tweaker", "paper_doll",
                        "nametag_hud", "animations", "chunk_animator", "block_overlay",
                        "three_d_skins", "color_correction", "motion_blur");
                for (var module : Main.getInstance().getModuleProvider().getModules()) {
                    if (visuals.contains(module.getIdentifier())) module.setStateSilent(true);
                }
            });
            world.getServer().runCommand("item replace entity @a weapon.mainhand with minecraft:diamond_sword");
            world.getServer().runCommand("enchant @a minecraft:sharpness 1");
            world.getServer().runCommand("item replace entity @a armor.chest with minecraft:diamond_chestplate");
            world.getServer().runCommand("execute at @a run summon minecraft:villager ~3 ~ ~ {NoAI:1b}");
            world.getServer().runCommand("scoreboard objectives add phaze_port dummy");
            world.getServer().runCommand("scoreboard players set RenderSmoke phaze_port 7");
            world.getServer().runCommand("scoreboard objectives setdisplay sidebar phaze_port");
            world.getServer().runCommand("bossbar add phaze:port_smoke \"Phaze render smoke\"");
            world.getServer().runCommand("bossbar set phaze:port_smoke players @a");
            world.getServer().runCommand("effect give @a minecraft:speed 60 0 true");
            context.waitFor(client -> client.player != null
                    && client.player.getMainHandStack().isOf(net.minecraft.item.Items.DIAMOND_SWORD)
                    && client.player.getMainHandStack().hasEnchantments()
                    && client.player.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.SPEED));
            context.waitTicks(80);
            System.out.println("Port smoke world screenshot: " + context.takeScreenshot("port-world"));
            context.runOnClient(client -> {
                var overlay = vorga.phazeclient.implement.features.modules.world.BlockOverlay.getInstance();
                overlay.outlineColor.setColor(0xFFFF0000);
                overlay.style.setSelected("Filled");
                overlay.fillColor.setColor(0x6000FF00);
            });
            world.getServer().runCommand("execute at @a run setblock ~ ~1 ~2 minecraft:stone");
            world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 0 5");
            context.waitFor(client -> client.player != null && client.world != null
                    && Math.abs(client.player.getPitch() - 5) < 0.01f
                    && client.world.getBlockState(client.player.getBlockPos().add(0, 1, 2))
                            .isOf(net.minecraft.block.Blocks.STONE));
            context.waitTicks(20);
            System.out.println("Port smoke block overlay screenshot: " + context.takeScreenshot("port-block-overlay"));
            context.getInput().pressKey(GLFW.GLFW_KEY_F5);
            context.getInput().pressKey(GLFW.GLFW_KEY_F5);
            world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 180 0");
            context.waitFor(client -> client.player != null
                    && Math.abs(Math.abs(client.player.getYaw()) - 180) < 0.01f);
            context.waitTicks(20);
            System.out.println("Port smoke 3d skins screenshot: " + context.takeScreenshot("port-3d-skins"));
            context.getInput().pressKey(GLFW.GLFW_KEY_F5);
            context.waitTicks(5);
            context.getInput().pressKey(options -> options.inventoryKey);
            context.waitTicks(10);
            System.out.println("Port smoke inventory screenshot: " + context.takeScreenshot("port-inventory"));
            context.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
            world.getServer().runCommand("item replace entity @a weapon.mainhand with minecraft:ender_pearl");
            context.waitFor(client -> client.player != null
                    && client.player.getMainHandStack().isOf(net.minecraft.item.Items.ENDER_PEARL));
            context.waitTicks(20);
            System.out.println("Port smoke prediction screenshot: " + context.takeScreenshot("port-predictions"));
            context.getInput().pressKey(options -> options.chatKey);
            context.waitTicks(10);
            System.out.println("Port smoke HUD editor screenshot: " + context.takeScreenshot("port-hud-editor"));
            context.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
            context.getInput().pressKey(GLFW.GLFW_KEY_TAB);
            context.waitTicks(5);
            System.out.println("Port smoke animated tab screenshot: " + context.takeScreenshot("port-tab"));
            context.getInput().releaseKey(GLFW.GLFW_KEY_TAB);
            context.waitTicks(5);
            context.getInput().pressKey(GLFW.GLFW_KEY_F5);
            context.waitTicks(20);
            context.runOnClient(client -> {
                MenuScreen.INSTANCE.openGui();
                MenuScreen.INSTANCE.openCosmeticsView();
            });
            context.waitTicks(20);
            System.out.println("Port smoke cosmetics screenshot: " + context.takeScreenshot("port-cosmetics"));
            context.runOnClient(client -> {
                MenuScreen.INSTANCE.closeCosmeticsView();
                client.setScreen(null);
            });
            int reloads = Integer.getInteger("phaze.port.reloadCycles", 1);
            if (reloads < 1 || reloads > 100) throw new IllegalArgumentException("Invalid reload count: " + reloads);
            PortPostEffectChecks effects = context.computeOnClient(client -> new PortPostEffectChecks());
            for (int i = 0; i < reloads; i++) {
                var reload = context.computeOnClient(client -> client.reloadResources());
                context.waitFor(client -> reload.isDone() && client.getOverlay() == null, 1200);
                reload.join(); // completed above, propagate resource failures instead of passing on a hidden overlay
                context.waitTicks(30);
                context.runOnClient(PortGpuCaptureChecks::verify);
                context.runOnClient(vorga.phazeclient.api.system.render.PortDepthCycles::verify);
                int completed = i + 1;
                context.runOnClient(client -> effects.verify(completed));
                System.out.println("Verified resource reload " + (i + 1) + "/" + reloads);
            }
        }
        System.out.println("Phaze 1.21.11 port smoke PASSED (not a visual equivalence or FPS benchmark)");
    }

    private static void verifyMenuDrag(ClientGameTestContext context) {
        var menu = MenuScreen.INSTANCE;
        var settings = vorga.phazeclient.implement.menu.MenuUiSettings.getInstance();
        float previousZoom = settings.getGuiScale();
        int previousX = menu.getCustomX(), previousY = menu.getCustomY();
        context.getInput().resizeWindow(1920, 1080);
        try {
            for (float zoom : new float[]{.9F, 1F, 1.5F}) {
                context.runOnClient(client -> {
                    menu.setCustomX(-1);
                    menu.setCustomY(-1);
                    settings.setGuiScale(zoom);
                });
                context.waitTicks(5);
                context.runOnClient(client -> {
                    double scale = menu.getOverlayRenderScale();
                    int x = menu.x, y = menu.y;
                    double mx = scale * (x + menu.width * .5);
                    double my = scale * (y + menu.height * .5 + (3 - menu.height * .5) * zoom);
                    var left = new MouseInput(0, 0);
                    var move = new Click(mx + 17 * scale, my - 12 * scale, left);
                    menu.mouseClicked(new Click(mx, my, left), false);
                    try {
                        menu.mouseDragged(new Click(mx + 60 * scale, my, new MouseInput(1, 0)), 60 * scale, 0);
                        if (menu.x != x || menu.y != y) throw new AssertionError("Secondary drag moved menu");
                        menu.mouseDragged(move, 17 * scale, -12 * scale);
                        if (menu.x != x + 17 || menu.y != y - 12)
                            throw new AssertionError("Header drag drift at " + zoom + ", delta=" + (menu.x - x) + "," + (menu.y - y));
                    } finally {
                        menu.mouseReleased(move);
                    }
                });
            }
            System.out.println("Menu drag passed at 90%, 100% and 150% zoom");
        } finally {
            context.runOnClient(client -> {
                settings.setGuiScale(previousZoom);
                menu.setCustomX(previousX);
                menu.setCustomY(previousY);
            });
            context.getInput().resizeWindow(1280, 720);
            context.waitTicks(5);
        }
    }

    private static void verifyMenuResize(ClientGameTestContext context) {
        var menu = MenuScreen.INSTANCE;
        var settings = vorga.phazeclient.implement.menu.MenuUiSettings.getInstance();
        float previousZoom = settings.getGuiScale();
        int previousX = menu.getCustomX(), previousY = menu.getCustomY();
        var picker = new vorga.phazeclient.implement.menu.components.implement.window.implement.settings.color.ColorWindow(
                new vorga.phazeclient.api.feature.module.setting.implement.ColorSetting("Resize", "").value(0xFFAACCFF));
        try {
            context.runOnClient(client -> {
                picker.position(menu.getOverlayViewportWidth() - 176, menu.getOverlayViewportHeight() - 176).size(176, 176);
                vorga.phazeclient.implement.menu.components.implement.window.WindowManager.INSTANCE.add(picker);
                menu.setCustomX(menu.getOverlayViewportWidth() - menu.width);
                menu.setCustomY(menu.getOverlayViewportHeight() - menu.height);
                settings.setGuiScale(1.5F);
            });
            context.getInput().resizeWindow(640, 360);
            context.waitTicks(8);
            context.runOnClient(client -> {
                double cx = menu.x + menu.width * .5, cy = menu.y + menu.height * .5;
                int w = menu.getOverlayViewportWidth(), h = menu.getOverlayViewportHeight();
                if (cx - menu.width * .75 < -.01 || cx + menu.width * .75 > w + .01
                        || cy - menu.height * .75 < -.01 || cy + menu.height * .75 > h + .01)
                    throw new AssertionError("Zoomed menu clipped after resize");
                if (cx + (picker.x - cx) * 1.5 < -.01 || cx + (picker.x + picker.width - cx) * 1.5 > w + .01
                        || cy + (picker.y - cy) * 1.5 < -.01 || cy + (picker.y + picker.height - cy) * 1.5 > h + .01)
                    throw new AssertionError("Open color picker clipped after resize");
                if (!vorga.phazeclient.implement.menu.components.implement.window.WindowManager.INSTANCE.getWindows().contains(picker))
                    throw new AssertionError("Resize closed the color picker");
            });
            System.out.println("Port resize screenshot: " + context.takeScreenshot("port-menu-640-zoom-1.5"));
        } finally {
            context.runOnClient(client -> {
                settings.setGuiScale(previousZoom);
                menu.setCustomX(previousX);
                menu.setCustomY(previousY);
                vorga.phazeclient.implement.menu.components.implement.window.WindowManager.INSTANCE.clear();
            });
            context.getInput().resizeWindow(1280, 720);
            context.waitTicks(8);
        }
    }

    private static void verifyPetVisibility(ClientGameTestContext context) {
        var settings = Theme.getInstance();
        var state = vorga.phazeclient.implement.cosmetics.CosmeticsState.getInstance();
        String id = "tiny_fluffy_cloud_dragon_pet";
        boolean previous = settings.hideMyPets.isValue();
        String oldPet = state.getSelectedPet();
        boolean equipped = state.isPetEquipped();
        try {
            context.runOnClient(client -> state.setEquipped(id, true));
            for (var perspective : net.minecraft.client.option.Perspective.values()) {
                for (boolean hide : new boolean[]{true, false}) {
                    context.runOnClient(client -> {
                        settings.hideMyPets.setValue(hide);
                        client.options.setPerspective(perspective);
                    });
                    context.waitTicks(6);
                    context.runOnClient(client -> {
                        try {
                            var field = vorga.phazeclient.implement.cosmetics.CosmeticsRenderer.class.getDeclaredField("LOCAL_PET");
                            field.setAccessible(true);
                            var pet = field.get(null);
                            var active = pet.getClass().getDeclaredField("active");
                            active.setAccessible(true);
                            if ((active.get(pet) == null) != (hide && perspective.isFirstPerson()) || !state.isEquipped(id))
                                throw new AssertionError("Wrong pet state " + perspective + " hide=" + hide);
                        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                    });
                }
            }
            System.out.println("Pet visibility passed in all six perspective/setting combinations");
        } finally {
            context.runOnClient(client -> {
                client.options.setPerspective(net.minecraft.client.option.Perspective.FIRST_PERSON);
                settings.hideMyPets.setValue(previous);
                state.setEquipped(id,false);
                if (equipped) state.setEquipped(oldPet,true);
            });
        }
    }

    private static void verifyVisualWeather(net.minecraft.client.MinecraftClient client) {
        var weather = vorga.phazeclient.implement.features.modules.world.WeatherChanger.getInstance();
        boolean enabled = weather.isEnabled();
        String selected = weather.weatherType.getSelected();
        float rainDensity = weather.rainDensity.getValue(), snowDensity = weather.snowDensity.getValue();
        float thunderStrength = weather.thunderStrength.getValue();
        float rain = client.world.getRainGradient(1), thunder = client.world.getThunderGradient(1);
        boolean raining = client.world.isRaining(), thundering = client.world.isThundering();
        try {
            weather.rainDensity.setValue(42);
            weather.snowDensity.setValue(64);
            weather.thunderStrength.setValue(73);
            weather.setStateSilent(true);
            for (String mode : new String[]{"Clear", "Rain", "Snow", "Thunder"}) {
                weather.weatherType.setSelected(mode);
                float expectedRain = switch (mode) { case "Rain" -> .42f; case "Snow" -> .64f; case "Thunder" -> 1; default -> 0; };
                if (Math.abs(weather.visualRain(rain) - expectedRain) > .0001
                        || Math.abs(weather.visualThunder(thunder) - (mode.equals("Thunder") ? .73f : 0)) > .0001)
                    throw new AssertionError("Wrong visual weather: " + mode);
                if (client.world.getRainGradient(1) != rain || client.world.getThunderGradient(1) != thunder
                        || client.world.isRaining() != raining || client.world.isThundering() != thundering)
                    throw new AssertionError("Visual weather changed world weather: " + mode);
            }
            weather.setStateSilent(false);
            if (weather.visualRain(rain) != rain || weather.visualThunder(thunder) != thunder)
                throw new AssertionError("Disabled weather override changed vanilla gradients");
            System.out.println("Visual weather modes preserve world rain and thunder");
        } finally {
            weather.weatherType.setSelected(selected);
            weather.rainDensity.setValue(rainDensity);
            weather.snowDensity.setValue(snowDensity);
            weather.thunderStrength.setValue(thunderStrength);
            weather.setStateSilent(enabled);
        }
    }

    private static void verifyModSet() {
        String expected = System.getProperty("phaze.port.expectedMods");
        if (expected == null) return; // Local, open-ended run with -PportCompatMods.
        Set<String> required = expected.equals("base") ? Set.of() : Set.of(expected.split(","));
        Set<String> loaded = Set.of("sodium", "iris", "immediatelyfast", "exordium").stream()
                .filter(FabricLoader.getInstance()::isModLoaded).collect(Collectors.toSet());
        if (!required.equals(loaded)) throw new AssertionError("Expected " + required + ", loaded " + loaded);
        System.out.println("Verified optional mods: " + expected);
    }

    private static void verifyCatalog() {
        var modules = Main.getInstance().getModuleProvider().getModules();
        var registered = modules.stream().collect(Collectors.toMap(
                module -> module.getIdentifier(), module -> module.getCategory().name()));
        try (var input = PortSmokeClientTest.class.getResourceAsStream("/phaze/module-manifest.json")) {
            if (input == null) throw new AssertionError("Missing signed module catalog");
            var catalog = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            String version = FabricLoader.getInstance().getModContainer("phaze").orElseThrow()
                    .getMetadata().getVersion().getFriendlyString();
            if (!version.equals(catalog.get("clientVersion").getAsString())) {
                throw new AssertionError("Module catalog version differs from loaded client " + version);
            }
            Set<String> expected = new HashSet<>();
            for (var entry : catalog.getAsJsonArray("modules")) {
                String id = entry.getAsJsonObject().get("id").getAsString();
                if (!expected.add(id)) throw new AssertionError("Duplicate signed module: " + id);
                if (!registered.containsKey(id)) throw new AssertionError("Signed module is not registered: " + id);
                String category = entry.getAsJsonObject().get("category").getAsString();
                if (!category.equals(registered.get(id))) throw new AssertionError("Wrong module category: " + id);
            }
            if (expected.isEmpty() || !registered.keySet().equals(expected)) {
                throw new AssertionError("Runtime module catalog differs from the signed catalog");
            }
            System.out.println("Port catalog verified: " + expected.size() + " modules and categories for " + version);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read signed module catalog", exception);
        }
    }
}
