package vorga.phazeclient.implement.features.modules.hud;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.input.MouseInput;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.util.hit.EntityHitResult;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import vorga.phazeclient.implement.features.modules.other.BetterF3;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.world.Difficulty;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.implement.features.modules.other.HealthIndicator;
import vorga.phazeclient.implement.features.modules.other.ShulkerPreview;
import vorga.phazeclient.implement.features.modules.other.TntCountdown;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import net.minecraft.util.Identifier;
import vorga.phazeclient.implement.features.modules.other.HudOptimizer;
import vorga.phazeclient.implement.features.modules.other.Waypoints;
import vorga.phazeclient.implement.messenger.ChatWorld;
import vorga.phazeclient.implement.waypoints.Waypoint;
import vorga.phazeclient.implement.waypoints.WaypointRenderer;
import vorga.phazeclient.implement.waypoints.WaypointStore;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class HudScaleClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        SavedState saved = context.computeOnClient(client -> {
            check(System.getProperty("fabric.client.gametest") != null && client.world == null
                            && client.runDirectory.toPath().toAbsolutePath().normalize().getParent().getFileName()
                            .equals(Path.of("build")), "HUD screenshots require an isolated build/ runner");
            return SavedState.capture(client);
        });
        TestSingleplayerContext world = null;
        try {
            context.runOnClient(client -> {
                Setting.setGlobalChangeListener(null);
                Module.setGlobalStateChangeListener(null);
                for (SavedHud savedHud : saved.huds()) {
                    savedHud.module().setStateSilent(false);
                    if (savedHud.module() instanceof RectHudModule hud) {
                        hud.setHudScale(100);
                        check(hud.getHudScale() == 3 && hud.getMaxHudScale() == 3,
                                hud.getName() + ": the actual HUD instance clamps its scale to 3x");
                    } else {
                        var armor = (ArmorHud) savedHud.module();
                        armor.setHudScale(100);
                        check(armor.getHudScale() == 3 && armor.getMaxHudScale() == 3, "Armor: shared 3x limit");
                    }
                }
                HudOptimizer.getInstance().setStateSilent(false);
                client.options.hudHidden = false;
                client.options.pauseOnLostFocus = false;
                client.options.getGuiScale().setValue(2);
                client.options.getViewDistance().setValue(2);
            });
            context.getInput().resizeWindow(1280, 720);
            world = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Phaze HUD 3x visual reference");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setDifficulty(Difficulty.PEACEFUL);
            }).create();
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(client -> {
                var settings = vorga.phazeclient.implement.menu.MenuUiSettings.getInstance();
                var limiter = client.getInactivityFpsLimiter();
                limiter.onInput();
                int original = settings.getGuiFpsLimit();
                int game = limiter.update();
                try {
                    client.setScreen(vorga.phazeclient.implement.menu.MenuScreen.INSTANCE);
                    for (int fps : new int[]{20, 45, 260}) {
                        settings.setGuiFpsLimit(fps);
                        check(limiter.update() == game, "In-world menus ignore main-menu limit: " + fps);
                    }
                    settings.setGuiFpsLimit(20);
                    client.setScreen(null);
                    check(limiter.update() == game, "Closing the menu restores game FPS");
                } finally {
                    settings.setGuiFpsLimit(original);
                    client.setScreen(null);
                }
            });
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                player.equipStack(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
                player.equipStack(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                player.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
                player.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                player.equipStack(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
                player.equipStack(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
                Item[] items = {Items.DIAMOND, Items.GOLD_INGOT, Items.IRON_INGOT, Items.GRASS_BLOCK,
                        Items.OAK_LOG, Items.STONE, Items.APPLE, Items.EMERALD, Items.REDSTONE};
                for (int slot = 9; slot < 36; slot++) {
                    player.getInventory().setStack(slot, new ItemStack(items[(slot - 9) % items.length], 64));
                }
                player.currentScreenHandler.sendContentUpdates();
            });
            context.waitFor(client -> client.player != null && client.getOverlay() == null
                    && client.player.getMainHandStack().isOf(Items.DIAMOND_SWORD)
                    && client.player.getOffHandStack().isOf(Items.SHIELD)
                    && client.player.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.DIAMOND_HELMET)
                    && client.player.getInventory().getStack(9).isOf(Items.DIAMOND));
            context.runOnClient(HudScaleClientTest::checkPlayerIndicators);
            context.runOnClient(client -> {
                client.setScreen(null);
                var armor = ArmorHud.getInstance();
                armor.setHudScale(8);
                check(armor.getHudScale() == 3 && armor.getRenderHudScale() == 6,
                        "Armor clamps large scales to 3x with two pixels per HUD unit");
                armor.setHudX(client.getWindow().getWidth() - 300);
                armor.setHudY(24);
                armor.setStateSilent(true);
                show(FpsHud.getInstance(), 24, 24);
                show(PackDisplayHud.getInstance(), 24, 160);
            });
            context.waitFor(client -> PackDisplayHud.getInstance().getPackIcon(client) != null);
            screenshot(context, "hud-3x-armor-text-pack");
            context.runOnClient(client -> {
                check(ArmorHud.getInstance().getHudLayoutHeight() == 6 * 16 * 6, "Six equipment rows at 3x");
                check(FpsHud.getInstance().getHudLayoutHeight() == 18 * 6, "Default text panel height at 3x");
                ArmorHud.getInstance().setStateSilent(false);
                FpsHud.getInstance().setStateSilent(false);
                PackDisplayHud.getInstance().setStateSilent(false);
                show(InventoryHud.getInstance(), 24, 24);
            });
            screenshot(context, "hud-3x-inventory");
            context.runOnClient(client -> {
                InventoryHud.getInstance().resetHudTransform();
                check(InventoryHud.getInstance().getHudScale() == 1, "Inventory default scale");
            });
            screenshot(context, "hud-default-inventory");
            world.getServer().runCommand("scoreboard objectives add hud_scale dummy \"HUD 3x\"");
            world.getServer().runCommand("scoreboard players set First hud_scale 363");
            world.getServer().runCommand("scoreboard players display name First hud_scale {text:'Wide bold scoreboard',bold:true}");
            world.getServer().runCommand("scoreboard players set Second hud_scale 528");
            world.getServer().runCommand("scoreboard objectives setdisplay sidebar hud_scale");
            context.waitFor(client -> {
                var objective = client.world.getScoreboard().getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
                return objective != null && objective.getName().equals("hud_scale")
                        && client.world.getScoreboard().getScoreboardEntries(objective).size() == 2;
            });
            context.runOnClient(client -> {
                InventoryHud.getInstance().setStateSilent(false);
                show(ScoreboardHud.getInstance(), 24, 24);
            });
            screenshot(context, "hud-3x-scoreboard");
            context.runOnClient(client -> ScoreboardHud.getInstance().resetHudTransform());
            screenshot(context, "hud-auto-scoreboard");
            context.runOnClient(client -> {
                check(!ScoreboardHud.getInstance().isPositionInitialized(), "Scoreboard keeps automatic placement");
                ScoreboardHud.getInstance().setStateSilent(false);
                ReachHud.getInstance().reverseOrder.setValue(true);
                show(ReachHud.getInstance(), 24, 24);
                show(KeystrokesHud.getInstance(), 24, 165);
                show(PotionHud.getInstance(), 660, 165);
                PotionHud.getInstance().setHudScale(1.37f);
                client.setScreen(new net.minecraft.client.gui.screen.ChatScreen("", false));
            });
            context.getInput().setCursorPos(742, 202);
            context.waitTicks(10);
            screenshot(context, "hud-reverse-keys-potion");
            context.runOnClient(client -> {
                ReachHud.getInstance().reverseOrder.setValue(false);
                for (RectHudModule hud : List.of(FpsHud.getInstance(), CpsHud.getInstance(), ReachHud.getInstance(),
                        PingHud.getInstance(), TpsHud.getInstance(), ServerAddressHud.getInstance(),
                        SprintHud.getInstance(), MovementSpeedHud.getInstance(), KeystrokesHud.getInstance(),
                        CoordinatesHud.getInstance(), PotionHud.getInstance(), TimeHud.getInstance(),
                        SessionTimeHud.getInstance(), MemoryHud.getInstance(), ComboCounterHud.getInstance(),
                        PackDisplayHud.getInstance(), DayCounterHud.getInstance(), InventoryHud.getInstance(),
                        vorga.phazeclient.implement.features.modules.other.HealthIndicator.getInstance(),
                        vorga.phazeclient.implement.features.modules.other.TrapTimer.getInstance())) {
                    hud.resetHudTransform();
                    hud.setStateSilent(true);
                }
                ArmorHud.getInstance().resetHudTransform();
                ArmorHud.getInstance().setStateSilent(true);
            });
            context.waitTicks(5);
            screenshot(context, "hud-default-layout");
            context.runOnClient(client -> {
                check(HudPlacement.forModule("cps_hud").offsetY() == 103, "Default CPS top margin");
                check(HudPlacement.forModule("movement_speed_hud").equals(new HudPlacement(0, 0, 70, 46)), "Speed origin");
                check(HudPlacement.forModule("session_time_hud").equals(new HudPlacement(0, 0, 90, 46)), "Session origin");
                RectHudModule previous = FpsHud.getInstance();
                for (var next : List.of(MovementSpeedHud.getInstance(), SessionTimeHud.getInstance(), ServerAddressHud.getInstance(),
                        PingHud.getInstance(), ReachHud.getInstance(), TpsHud.getInstance())) {
                    check(next.getHudY() >= previous.getHudY() + previous.getHudLayoutHeight(), next.getName() + " clears previous row");
                    previous = next;
                }
                var armor = ArmorHud.getInstance();
                check(armor.followsHudAnchor() && armor.getHudX() + armor.getHudLayoutWidth() == client.getWindow().getWidth() - 20
                        && armor.getHudY() + armor.getHudLayoutHeight() == client.getWindow().getHeight() - 20,
                        "Armor stays inset at bottom right after reset");
                armor.itemNames.setValue(true);
                PingHud.getInstance().signalBars.setValue(true);
                KeystrokesHud.getInstance().boxSize.setValue(21);
                CpsHud.getInstance().rightClickCps.setValue(true);
            });
            context.waitTicks(5);
            screenshot(context, "hud-expanded-layout");
            context.runOnClient(client -> {
                var ping = PingHud.getInstance();
                var keys = KeystrokesHud.getInstance();
                check(ArmorHud.getInstance().getHudLayoutHeight() == 6 * 18 * 2, "Names use two lines");
                check(ping.getHudLayoutHeight() == 56 && ReachHud.getInstance().getHudY() > ping.getHudY() + 56,
                        "Signal bars leave room for the next row");
                check(CpsHud.getInstance().getHudY() > keys.getHudY() + keys.getHudLayoutHeight(), "CPS clears larger keys");
                CpsHud.getInstance().rightClickCps.setValue(false);
                saved.huds().forEach(state -> state.module().setStateSilent(false));
                TitlesHud.getInstance().preview.setValue(true);
                checkColorPickers();
                checkMinimapMarkers(client);
                for (int seconds : new int[]{12, 30}) {
                    int cycle = seconds * 1000;
                    check(Cooldowns.previewProgress(0, seconds) == 1, "Preview starts full");
                    check(Cooldowns.previewProgress(cycle / 2, seconds) == .5f, "Preview counts down");
                    check(Cooldowns.previewProgress(cycle - 1, seconds) < .001f, "Preview reaches the end");
                    check(Cooldowns.previewProgress(cycle, seconds) == 1, "Preview loops without an empty frame");
                }
                var cooldowns = Cooldowns.getInstance();
                cooldowns.startColor.reset();
                cooldowns.endColor.reset();
                cooldowns.edgeColor.reset();
                boolean automatic = cooldowns.colorByCooldown.isValue();
                int manualColor = cooldowns.textColor.getColor();
                try {
                    cooldowns.colorByCooldown.setValue(true);
                    check(!cooldowns.textColor.isVisible(), "Automatic cooldown colors hide the manual picker");
                    cooldowns.colorByCooldown.setValue(false);
                    check(cooldowns.textColor.isVisible() && cooldowns.colorForProgress(.5f) == manualColor,
                            "Manual cooldown color survives automatic mode");
                } finally {
                    cooldowns.colorByCooldown.setValue(automatic);
                }
                for (RectHudModule panel : newPanels()) {
                    panel.resetHudTransform();
                    panel.setStateSilent(true);
                }
                ArmorHud.getInstance().itemNames.setValue(false);
                ArmorHud.getInstance().setStateSilent(true);
            });
            context.waitTicks(10);
            screenshot(context, "hud-new-panels");
            context.runOnClient(client -> {
                checkNewPanels();
                HudOptimizer.getInstance().setStateSilent(true);
            });
            context.waitTicks(10);
            screenshot(context, "hud-new-optimized");
            context.runOnClient(client -> {
                checkNewPanels();
                saved.huds().forEach(state -> state.module().setStateSilent(false));
                for (RectHudModule panel : List.of(MarkersHud.getInstance(), TeamViewHud.getInstance(),
                        PvpHealthHud.getInstance(), PvpMeleeHud.getInstance(), PvpProjectileHud.getInstance())) {
                    panel.resetHudTransform();
                    panel.setStateSilent(true);
                }
            });
            context.waitTicks(8);
            screenshot(context, "hud-stats-compact");
            var panels = List.<PvpStatsHud>of(PvpHealthHud.getInstance(), PvpMeleeHud.getInstance(), PvpProjectileHud.getInstance());
            var minimized = context.computeOnClient(client -> panels.stream().map(hud -> hud.minimize.isValue()).toList());
            try {
                context.runOnClient(client -> {
                    for (var panel : panels) {
                        check(panel.getHudLayoutWidth() == 36 && panel.getHudLayoutHeight() == 36, "18px compact icon");
                        panel.minimize.setValue(false);
                    }
                    check(TeamViewHud.getInstance().getHudLayoutHeight() > 0, "Preview roster");
                    check(MarkersHud.getInstance().getHudLayoutHeight() > 0, "Preview timer");
                });
                context.waitTicks(8);
                screenshot(context, "hud-stats-expanded");
                context.runOnClient(client -> {
                    float bottom = 0;
                    for (var panel : panels) {
                        check(panel.getHudY() >= bottom && panel.getHudLayoutHeight() == 112, "Expanded panel clears previous row");
                        checkStatsIcon(client, panel);
                        bottom = panel.getHudY() + panel.getHudLayoutHeight();
                    }
                    check(TeamViewHud.getInstance().getHudY() >= bottom, "Roster clears statistics");
                    var last = PvpProjectileHud.getInstance();
                    check(last.getHudX() + last.getHudLayoutWidth() < client.getWindow().getWidth() - 316, "Wide sidebar has its own space");
                    for (Module hud : List.of(ItemTrackerHud.getInstance(), MinimapHud.getInstance(), AudioSubtitlesHud.getInstance(),
                            TitlesHud.getInstance(), TotemCounterHud.getInstance(), HorseStatsHud.getInstance(), MarkersHud.getInstance(),
                            TeamViewHud.getInstance(), PvpHealthHud.getInstance(), PvpMeleeHud.getInstance(), PvpProjectileHud.getInstance())) {
                        Identifier id = Identifier.of("phaze", "textures/modules/" + hud.getIcon());
                        check(UiMsdfIconAtlas.ink(id) != UiMsdfIconAtlas.IconInk.FULL, "Missing menu icon " + id);
                    }
                    saved.huds().forEach(state -> state.module().setStateSilent(false));
                    client.setScreen(null);
                    MenuScreen.INSTANCE.openGui();
                    MenuScreen.INSTANCE.setCategory(ModuleCategory.SEARCH);
                    MenuScreen.INSTANCE.getSearchComponent().setText("Minimap");
                });
                context.waitTicks(16);
                screenshot(context, "hud-menu-minimap");
                checkDirection(context);
                checkDebugPanels(context);
                boolean wasEnabled = context.computeOnClient(client -> HorseStatsHud.getInstance().state);
                try {
                    for (boolean chest : new boolean[]{false, true}) {
                        context.runOnClient(client -> {
                            HorseStatsHud.getInstance().setStateSilent(true);
                            var inventory = client.player.getInventory();
                            var horse = chest ? new net.minecraft.entity.passive.DonkeyEntity(net.minecraft.entity.EntityType.DONKEY, client.world)
                                    : new net.minecraft.entity.passive.HorseEntity(net.minecraft.entity.EntityType.HORSE, client.world);
                            if (horse instanceof net.minecraft.entity.passive.DonkeyEntity donkey) donkey.setHasChest(true);
                            int columns = horse.getInventoryColumns();
                            var items = new net.minecraft.inventory.SimpleInventory(2 + columns * 3);
                            var handler = new net.minecraft.screen.HorseScreenHandler(1, inventory, items, horse, columns);
                            client.setScreen(new net.minecraft.client.gui.screen.ingame.HorseScreen(handler, inventory, horse, columns));
                        });
                        screenshot(context, chest ? "hud-donkey" : "hud-horse");
                    }
                } finally {
                    context.runOnClient(client -> HorseStatsHud.getInstance().setStateSilent(wasEnabled));
                }
            } finally {
                context.runOnClient(client -> {
                    for (int i = 0; i < panels.size(); i++) panels.get(i).minimize.setValue(minimized.get(i));
                    MenuScreen.INSTANCE.getSearchComponent().setText("");
                    MenuScreen.INSTANCE.setCategory(ModuleCategory.ALL);
                });
            }
        } finally {
            try {
                context.runOnClient(client -> client.setScreen(null));
                if (world != null) world.close();
            } finally {
                context.getInput().resizeWindow(saved.width(), saved.height());
                context.runOnClient(client -> saved.restore(client));
            }
        }
        System.out.println("HUD 3x real-client visual integration PASSED");
    }

    private static List<RectHudModule> newPanels() {
        return List.of(MinimapHud.getInstance(), ItemTrackerHud.getInstance(), AudioSubtitlesHud.getInstance(),
                TitlesHud.getInstance(), Cooldowns.getInstance(), TimeHud.getInstance(), TotemCounterHud.getInstance());
    }

    private static void checkDirection(ClientGameTestContext context) {
        DirectionHud hud = DirectionHud.getInstance();
        String previous = hud.style.getSelected();
        boolean keep = hud.showWithTab.isValue();
        float length = hud.hudLength.getValue();
        boolean savedPoints = Waypoints.getInstance().state;
        String worldKey = context.computeOnClient(client -> WaypointStore.currentWorldKey());
        Waypoint testPoint = context.computeOnClient(client -> WaypointStore.get().put(worldKey,
                new Waypoint(0, "Ridge", ChatWorld.dimension(), client.player.getX() - 24, client.player.getY(),
                        client.player.getZ() + 24, 0xFF24EDAA, true, false, false, true, System.currentTimeMillis(), 0)));
        check(testPoint != null, "Create temporary compass waypoint");
        try {
            context.runOnClient(client -> {
                client.setScreen(null);
                hud.resetHudTransform();
                hud.setStateSilent(true);
                hud.style.setSelected("Normal");
                hud.hudLength.setValue(448);
                check(hud.measure(client, true).width() == 448, "Maximum direction width");
                hud.hudLength.setValue(280);
                hud.showWithTab.setValue(false);
                var tab = client.inGameHud.getPlayerListHud();
                tab.setVisible(true);
                try {
                    check(hud.measure(client, false) == null, "Hide when the player list is visible");
                    check(hud.measure(client, true) != null, "Keep editing with Tab visible");
                    hud.showWithTab.setValue(true);
                    check(hud.measure(client, false) != null, "Show With Tab override");
                } finally { tab.setVisible(false); }
                hud.showWithTab.setValue(false);
                Waypoints.getInstance().setStateSilent(true);
                client.player.setYaw(-45);
                HudOptimizer.getInstance().setStateSilent(false);
            });
            int[][] sizes = {{280,29}, {65,12}, {24,24}, {128,128}};
            int index = 0;
            for (String mode : List.of("Normal", "Legacy", "Simple", "Compass")) {
                int[] size = sizes[index++];
                context.runOnClient(client -> {
                    hud.style.setSelected(mode);
                    hud.setHudScale(mode.equals("Normal") ? 1 : mode.equals("Compass") ? 2 : 3);
                    HudOptimizer.getInstance().setStateSilent(!mode.equals("Normal"));
                });
                context.waitTicks(7);
                screenshot(context, "hud-direction-" + mode.toLowerCase(java.util.Locale.ROOT));
                context.runOnClient(client -> {
                    float scale = hud.getRenderHudScale();
                    check(hud.getHudLayoutWidth() == size[0] * scale && hud.getHudLayoutHeight() == size[1] * scale, mode + " dimensions");
                    check(Math.abs(2 * hud.getHudX() + hud.getHudLayoutWidth() - client.getWindow().getWidth()) <= 1, mode + " centered");
                    check(hud.getHudY() == 34, mode + " top margin");
                    boolean[] found = {false};
                    WaypointRenderer.visitBearings(client.world, (x, z, color) -> {
                        if (color == testPoint.color() && x == testPoint.blockX() + .5 && z == testPoint.blockZ() + .5) found[0] = true;
                    }, null);
                    check(found[0], "Compass receives the visible waypoint");
                });
            }
            context.runOnClient(client -> {
                hud.style.setSelected("Normal");
                hud.hudLength.setValue(168);
                hud.setHudScale(3);
                DayCounterHud.getInstance().resetHudTransform();
                DayCounterHud.getInstance().setStateSilent(true);
            });
            context.waitTicks(8);
            screenshot(context, "hud-direction-optimized");
            context.runOnClient(client -> {
                check(hud.getHudLayoutWidth() == 1008, "Narrowest strip at 3x");
                check(hud.getHudY() - hud.topInset() * 6 > DayCounterHud.getInstance().anchoredBottom(), "Degree readout clears the day counter");
                MinimapHud.getInstance().setStateSilent(true);
                MinimapHud.getInstance().openFullView(client);
            });
            context.waitTicks(6);
            context.runOnClient(client -> {
                Screen screen = client.currentScreen;
                int side = Math.min(screen.width - 12, screen.height - 36);
                double scale = side / 384.0;
                double x = screen.width / 2.0 - 24 * scale, y = 6 + side / 2.0 + 24 * scale;
                var left = new MouseInput(0, 0);
                var drop = new Click(x + 16 * scale, y, left);
                check(screen.mouseClicked(new Click(x, y, left), false), "Grab waypoint in Full View");
                check(screen.mouseDragged(drop, 16 * scale, 0), "Drag waypoint");
                check(screen.mouseReleased(drop), "Release waypoint");
                var moved = WaypointStore.get().find(worldKey, testPoint.id());
                check(moved != null && Math.abs(moved.x() - testPoint.x() - 16) < .001
                        && Math.abs(moved.z() - testPoint.z()) < .001, "Full View updates world coordinates");
            });
            screenshot(context, "hud-map-waypoint");
        } finally {
            context.runOnClient(client -> {
                client.setScreen(null);
                MinimapHud.getInstance().setStateSilent(false);
                WaypointStore.get().remove(worldKey, testPoint.id());
                Waypoints.getInstance().setStateSilent(savedPoints);
                hud.style.setSelected(previous);
                hud.hudLength.setValue(length);
                hud.showWithTab.setValue(keep);
                hud.setStateSilent(false);
                DayCounterHud.getInstance().setStateSilent(false);
            });
        }
    }

    private static void checkDebugPanels(ClientGameTestContext context) {
        var debug = BetterF3.getInstance();
        boolean enabled = debug.state;
        boolean open = context.computeOnClient(client -> client.debugHudEntryList.isF3Enabled());
        try {
            context.runOnClient(client -> {
                debug.setStateSilent(true);
                if (!open) client.debugHudEntryList.toggleF3Enabled();
            });
            context.waitTicks(10);
            screenshot(context, "hud-debug-panels");
            context.runOnClient(client -> client.debugHudEntryList.toggleF3Enabled());
            context.waitTicks(4);
        } finally {
            context.runOnClient(client -> {
                if (open != client.debugHudEntryList.isF3Enabled()) client.debugHudEntryList.toggleF3Enabled();
                debug.setStateSilent(enabled);
            });
        }
    }

    private static void checkStatsIcon(MinecraftClient client, PvpStatsHud panel) {
        var align = panel.alignment.getSelected();
        boolean auto = panel.autoAlign.isValue(), icon = panel.displayIcon.isValue();
        try {
            panel.autoAlign.setValue(false);
            panel.displayIcon.setValue(true);
            for (String side : List.of("Left", "Right")) {
                panel.alignment.setSelected(side);
                var bounds = panel.measure(client, true);
                int tileX = side.equals("Left") ? 0 : bounds.width() - 18;
                check(panel.attachedIconSize() == 18 && panel.iconX() == tileX, "Square icon on " + side);
                float scale = panel.getRenderHudScale();
                float middle = (tileX + 9) * scale;
                check(panel.containsPoint(middle, 17 * scale) && !panel.containsPoint(middle, 18 * scale), "No hover below icon");
                check(panel.containsPoint((panel.listX() + 3) * scale, 24 * scale), "List stays interactive");
            }
            panel.displayIcon.setValue(false);
            panel.measure(client, true);
            check(panel.attachedIconSize() == 0 && panel.listX() == 0, "No empty tile when icon is off");
        } finally {
            panel.alignment.setSelected(align);
            panel.autoAlign.setValue(auto);
            panel.displayIcon.setValue(icon);
            panel.measure(client, true);
        }
    }

    private static void checkMinimapMarkers(MinecraftClient client) {
        for (int dy = -22; dy <= 22; dy++) {
            float expected = Math.max(0, 20 - Math.abs(dy)) / 20f;
            check(Math.abs(MinimapHud.markerOpacity(dy) - expected) < .00001f, "Head opacity at height " + dy);
        }
        var faces = new MinimapFaces();
        var creeper = new net.minecraft.entity.mob.CreeperEntity(net.minecraft.entity.EntityType.CREEPER, client.world);
        var face = faces.get(client, creeper);
        check(face != null && face.texture() != null, "Creeper face resolved from game model");
        check(faces.get(client, creeper) == face, "Reuse face within one tick");
        faces.clear();
        check(faces.get(client, creeper) != face, "Map reset clears face cache");
    }

    private static void checkColorPickers() {
        var armor = ArmorHud.getInstance();
        var tps = TpsHud.getInstance();
        var health = HealthIndicator.getInstance();
        var box = ShulkerPreview.getInstance();
        var tnt = TntCountdown.getInstance();
        var memory = MemoryHud.getInstance();
        var totems = TotemCounterHud.getInstance();
        checkPicker(armor.colorByDurability, armor.textColor);
        checkPicker(tps.colorByTps, tps.textColor);
        checkPicker(health.colorByHp, health.textColor);
        checkPicker(box.colorByShulker, box.textColor);
        checkPicker(tnt.dynamicColor, tnt.staticColor);
        checkPicker(memory.colorBasedOnUsage, memory.textColor);
        checkPicker(totems.countColor, totems.textColor);
        var potion = PotionHud.getInstance();
        var ping = PingHud.getInstance();
        boolean minimal = potion.minimal.isValue(), names = potion.showNames.isValue();
        boolean effects = potion.effectColors.isValue(), override = ping.overridePingTextColor.isValue();
        try {
            potion.minimal.setValue(false);
            potion.showNames.setValue(true);
            potion.effectColors.setValue(false);
            checkPicker(potion.colorByType, potion.textColor);
            potion.effectColors.setValue(true);
            check(!potion.textColor.isVisible(), "Effect colors hide manual text color");
            ping.overridePingTextColor.setValue(false);
            checkPicker(ping.dynamicPingColor, ping.pingNumberColor);
            check(!ping.textColor.isVisible(), "No override hides ping text color");
            ping.overridePingTextColor.setValue(true);
            check(ping.textColor.isVisible() && !ping.dynamicPingColor.isVisible()
                    && !ping.pingNumberColor.isVisible(), "Ping override has one color picker");
        } finally {
            potion.minimal.setValue(minimal);
            potion.showNames.setValue(names);
            potion.effectColors.setValue(effects);
            ping.overridePingTextColor.setValue(override);
        }
    }

    private static void checkPicker(BooleanSetting automatic, ColorSetting manual) {
        boolean saved = automatic.isValue();
        int color = manual.getColor();
        try {
            automatic.setValue(true);
            check(!manual.isVisible(), automatic.getName() + " hides manual color");
            automatic.setValue(false);
            check(manual.isVisible() && manual.getColor() == color, automatic.getName() + " restores manual color");
        } finally {
            automatic.setValue(saved);
        }
    }

    private static void checkNewPanels() {
        for (RectHudModule panel : newPanels()) {
            check(panel.getHudLayoutWidth() > 0 && panel.getHudLayoutHeight() > 0, panel.getName() + " has bounds");
        }
        TimeHud time = TimeHud.getInstance();
        check(time.getHudX() + time.getHudLayoutWidth() < MinimapHud.getInstance().getHudX(), "Clock clears map");
        AudioSubtitlesHud captions = AudioSubtitlesHud.getInstance();
        check(captions.getHudY() + captions.getHudLayoutHeight() < ArmorHud.getInstance().getHudY(), "Captions clear armor");
    }

    private static void checkPlayerIndicators(MinecraftClient client) {
        var player = client.player;
        var target = new OtherClientPlayerEntity(client.world, new GameProfile(UUID.randomUUID(), "HudTarget"));
        target.setId(-700001);
        target.setPosition(player.getX() + 2, player.getY(), player.getZ());
        var oldHit = client.crosshairTarget;
        var reach = ReachHud.getInstance();
        var counter = TotemCounterHud.getInstance();
        boolean oldHighlight = reach.highlightAttackablePlayers.isValue();
        try {
            reach.setStateSilent(true);
            client.crosshairTarget = new EntityHitResult(target);
            reach.highlightAttackablePlayers.setValue(true);
            check(reach.playerTint(client, target.getId(), -1) != -1, "Reach tints a nearby target");
            check(reach.playerTint(client, player.getId(), -1) == -1, "Reach leaves other players unchanged");
            target.setPosition(player.getX() + 20, player.getY(), player.getZ());
            check(reach.playerTint(client, target.getId(), -1) == -1, "Reach rejects distant targets");

            counter.setStateSilent(true);
            var entry = client.getNetworkHandler().getPlayerListEntry(player.getUuid());
            var tab = client.inGameHud.getPlayerListHud();
            String before = tab.getPlayerName(entry).getString();
            counter.recordPop(client, player.getUuid());
            String after = tab.getPlayerName(entry).getString();
            // The player's badge, if present, precedes both the count and the name.
            check(after.length() == before.length() + 5 && after.replace("-1 | ", "").equals(before),
                    "Tab shows a single activation: [" + before + "] -> [" + after + "]");
            counter.clearCounters();
            check(tab.getPlayerName(entry).getString().equals(before), "Reset restores the original Tab name");
        } finally {
            client.crosshairTarget = oldHit;
            reach.highlightAttackablePlayers.setValue(oldHighlight);
            reach.setStateSilent(false);
            counter.setStateSilent(false);
        }
    }

    private static void show(RectHudModule hud, float x, float y) {
        hud.setHudScale(8);
        check(hud.getHudScale() == 3, hud.getName() + ": renderer/config input clamps to 3x");
        hud.setHudX(x);
        hud.setHudY(y);
        hud.setStateSilent(true);
    }

    private static void screenshot(ClientGameTestContext context, String name) {
        context.runOnClient(client -> {
            client.getToastManager().clear();
            client.inGameHud.getChatHud().clear(false);
            for (int i = 0; i < 5; i++) client.gameRenderer.render(RenderTickCounter.ZERO, true);
        });
        System.out.println("HUD 3x screenshot: " + context.takeScreenshot(name));
    }

    private record SavedHud(Module module, boolean enabled, float x, float y, float scale, int width, int height, boolean anchored) {
        static SavedHud capture(Module module) {
            if (module instanceof RectHudModule hud) {
                return new SavedHud(module, module.state, hud.getHudX(), hud.getHudY(), hud.getHudScale(),
                        hud.getHudRefWidth(), hud.getHudRefHeight(), hud.followsHudAnchor());
            }
            var armor = (ArmorHud) module;
            return new SavedHud(module, module.state, armor.getHudX(), armor.getHudY(), armor.getHudScale(),
                    armor.getHudRefWidth(), armor.getHudRefHeight(), armor.followsHudAnchor());
        }

        void restore() {
            if (module instanceof RectHudModule hud) {
                hud.setHudPosition(x, y, width, height);
                hud.setHudScale(scale);
                if (anchored) hud.restoreHudAnchor();
            } else {
                var armor = (ArmorHud) module;
                armor.setHudPosition(x, y, width, height);
                armor.setHudScale(scale);
                if (anchored) armor.restoreHudAnchor();
            }
            module.setStateSilent(enabled);
        }
    }

    private record SavedState(Screen screen, int width, int height, int guiScale, int viewDistance, boolean hidden,
                              boolean pauseOnLostFocus, boolean optimizer, List<SavedHud> huds,
                              boolean reverse, boolean scoreboardManual, boolean names, boolean bars, float boxSize, boolean titlePreview,
                              int ringStart, int ringEnd, int ringEdge,
                              Consumer<Setting> settings, Consumer<Module> modules) {
        static SavedState capture(MinecraftClient client) {
            List<SavedHud> huds = new ArrayList<>();
            for (Module module : Main.getInstance().getModuleProvider().getModules()) {
                if (module instanceof RectHudModule || module instanceof ArmorHud) huds.add(SavedHud.capture(module));
            }
            return new SavedState(client.currentScreen, client.getWindow().getWidth(), client.getWindow().getHeight(),
                    client.options.getGuiScale().getValue(), client.options.getViewDistance().getValue(),
                    client.options.hudHidden, client.options.pauseOnLostFocus, HudOptimizer.getInstance().state, huds,
                    ReachHud.getInstance().reverseOrder.isValue(), ScoreboardHud.getInstance().isPositionInitialized(),
                    ArmorHud.getInstance().itemNames.isValue(), PingHud.getInstance().signalBars.isValue(),
                    KeystrokesHud.getInstance().boxSize.getValue(), TitlesHud.getInstance().preview.isValue(),
                    Cooldowns.getInstance().startColor.getColor(), Cooldowns.getInstance().endColor.getColor(),
                    Cooldowns.getInstance().edgeColor.getColor(),
                    listener(Setting.class, "globalChangeListener"), listener(Module.class, "globalStateChangeListener"));
        }

        void restore(MinecraftClient client) {
            try {
                huds.forEach(SavedHud::restore);
                Cooldowns.getInstance().startColor.setColor(ringStart);
                Cooldowns.getInstance().endColor.setColor(ringEnd);
                Cooldowns.getInstance().edgeColor.setColor(ringEdge);
                TitlesHud.getInstance().preview.setValue(titlePreview);
                ArmorHud.getInstance().itemNames.setValue(names);
                PingHud.getInstance().signalBars.setValue(bars);
                KeystrokesHud.getInstance().boxSize.setValue(boxSize);
                ReachHud.getInstance().reverseOrder.setValue(reverse);
                ScoreboardHud.getInstance().setPositionInitialized(scoreboardManual);
                HudOptimizer.getInstance().setStateSilent(optimizer);
                client.options.getGuiScale().setValue(guiScale);
                client.options.getViewDistance().setValue(viewDistance);
                client.options.hudHidden = hidden;
                client.options.pauseOnLostFocus = pauseOnLostFocus;
                client.setScreen(screen);
            } finally {
                Setting.setGlobalChangeListener(settings);
                Module.setGlobalStateChangeListener(modules);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> Consumer<T> listener(Class<?> owner, String name) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return (Consumer<T>) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Could not preserve " + owner.getSimpleName() + "." + name, e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
