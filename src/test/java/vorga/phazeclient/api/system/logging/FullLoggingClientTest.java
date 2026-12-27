package vorga.phazeclient.api.system.logging;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Difficulty;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.menu.MainMenuScreen;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.CheckboxComponent;

import java.nio.file.Files;
import java.nio.file.Path;

public final class FullLoggingClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        Path logs = context.computeOnClient(client -> client.runDirectory.toPath().resolve("Phaze/logs"));
        SavedState saved = context.computeOnClient(client -> new SavedState(
                fullLogs().isValue(), Theme.getInstance().hideAllOtherCosmetics.isValue(),
                FpsHud.getInstance().getHudX(), FpsHud.getInstance().getHudY()));
        try { runChecks(context, logs); }
        finally {
            context.runOnClient(client -> {
                Theme.getInstance().hideAllOtherCosmetics.setValue(saved.cosmetics());
                FpsHud.getInstance().setHudX(saved.hudX());
                FpsHud.getInstance().setHudY(saved.hudY());
                fullLogs().setValue(saved.logging());
                MenuScreen.INSTANCE.closeModuleDetail();
                client.setScreen(new TitleScreen());
            });
        }
        context.waitForScreen(TitleScreen.class);
        System.out.println("Full logging client checks PASSED");
    }

    private static BooleanSetting fullLogs() {
        return Theme.getInstance().settings().stream().filter(setting -> setting.getRawName().equals("Full Logs"))
                .map(BooleanSetting.class::cast).findFirst().orElseThrow(() -> new AssertionError("Full Logs setting must be registered"));
    }

    private static void runChecks(ClientGameTestContext context, Path logs) {
        String marker = "SMOKE_SESSION_" + java.util.UUID.randomUUID();
        var previousLogs = new java.util.HashSet<Path>();
        if (Files.isDirectory(logs)) {
            try (var files = Files.list(logs)) { files.forEach(previousLogs::add); }
            catch (java.io.IOException error) { throw new AssertionError("Could not list prior full logs", error); }
        }
        context.runOnClient(client -> {
            Theme settings = Theme.getInstance();
            if (fullLogs().isValue()) check(FullLog.isEnabled(), "Saved preference starts logging before test enables it");
            fullLogs().setValue(false);
            fullLogs().setValue(true);
            check(FullLog.isEnabled(), "Full Logs setting starts writer");
            FullLog.event(marker, "BEGIN");
            client.setScreen(new MainMenuScreen());
            client.currentScreen.children().stream()
                    .filter(child -> child instanceof ButtonWidget button && button.getMessage().getString().equals(Lang.translate("Singleplayer")))
                    .map(child -> (ButtonWidget) child).findFirst().orElseThrow().onPress(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
            MenuScreen.INSTANCE.openGui();
            MenuScreen.INSTANCE.openModuleDetail(settings);
        });
        BooleanSetting cosmetics = Theme.getInstance().hideAllOtherCosmetics;
        revealToggle(context, cosmetics);
        context.runOnClient(client -> {
            CheckboxComponent component = checkbox(cosmetics);
            boolean before = cosmetics.isValue();
            double x = component.x + component.width - 20;
            double y = component.y + component.height / 2;
            check(component.mouseClicked(x, y, 0), "Rendered Phaze toggle handles click");
            component.mouseReleased(x, y, 0);
            check(cosmetics.isValue() != before, "Click toggled the intended cosmetics setting");
            FpsHud.getInstance().setHudX(88.0F);
            FpsHud.getInstance().setHudY(99.0F);
            FullLog.error("SMOKE_EXPECTED_ERROR", new IllegalStateException("full-log-test-stack"));
            FullLog.event("VANILLA_SECTION_BEGIN", "marker");
            client.setScreen(new OptionsScreen(client.currentScreen, client.options));
        });
        context.getInput().pressMouse(0);
        context.getInput().releaseMouse(0);
        context.waitTicks(2);
        context.runOnClient(client -> {
            FullLog.event("VANILLA_SECTION_END", "marker");
            client.setScreen(new TitleScreen());
        });
        gameplay(context);
        context.runOnClient(client -> {
            long started = System.nanoTime();
            fullLogs().setValue(false);
            check(System.nanoTime() - started < 250_000_000L, "Disable never waits for disk drain on render thread");
            check(!FullLog.isEnabled(), "Full Logs setting stops writer");
        });
        FullLog.stop();
        try {
            StringBuilder text = new StringBuilder();
            try (var files = Files.list(logs)) {
                for (Path path : files.filter(path -> !previousLogs.contains(path) && path.getFileName().toString().startsWith("full-summary-"))
                        .sorted().toList()) {
                    String part = Files.readString(path);
                    check(part.endsWith("[MIXIN_IDS] END\n"), "Every real game part ends with dictionary");
                    text.append(part);
                }
            }
            String all = text.toString();
            check(all.contains("[" + marker + "]"), "Smoke session was written");
            String log = all.substring(all.indexOf("[" + marker + "]"));
            check(log.contains("CheckboxComponent") && log.contains("Hide All Other Cosmetics"), "GUI identifies exact component/setting");
            check(log.contains("CLICK_HANDLED") && log.contains(" x=") && log.contains(" y="), "GUI handled click has coordinates");
            check(log.contains("BUTTON_PRESS") && log.contains("label=" + Lang.translate("Singleplayer")), "Custom main menu button has label");
            check(log.contains("PHAZE_HUD_TRANSFORM") && log.contains("hudX=88.0") && log.contains("hudY=99.0"), "HUD movement captured");
            check(log.contains("SMOKE_EXPECTED_ERROR") && log.contains("full-log-test-stack") && log.contains("FullLoggingClientTest"), "Full error stack captured");
            check(all.contains("APPLIED_OK") && all.contains("tracedMethods="), "Real mixin lifecycle recorded");
            check(log.contains("[MIXIN_STATUS] status=OK") && log.contains("RETURN_OK="), "Runtime mixin summaries active");
            check(java.util.regex.Pattern.compile("\\[MIXIN_STATUS] status=OK mixin=\\d+ calls=").matcher(log).find(), "Real probes use numeric IDs");
            check(all.contains(" - vorga.phazeclient.mixins."), "Dictionary resolves real mixin names");
            for (String category : new String[]{"PLAYER_TICK", "CROSSHAIR", "BLOCK_ACTION", "INTERACT_ITEM",
                    "INVENTORY_ACTION", "GAMEPLAY_MOUSE", "PACKET_SEND", "PACKET_RECEIVE"})
                check(log.contains("[" + category + "]"), "Real gameplay category: " + category);
            String vanilla = log.substring(log.indexOf("[VANILLA_SECTION_BEGIN]"), log.indexOf("[VANILLA_SECTION_END]"));
            check(!vanilla.contains("SCREEN_CLICK") && !vanilla.contains("CLICK_DISPATCH") && !vanilla.contains("CLICK_HANDLED")
                    && !vanilla.contains("GAMEPLAY_MOUSE"), "Vanilla buttons do not produce Phaze GUI/gameplay clicks");
        } catch (Exception error) { throw new AssertionError("Could not inspect full logs", error); }
        idleToggles(context);
    }

    private static CheckboxComponent checkbox(BooleanSetting setting) {
        return (CheckboxComponent) MenuScreen.INSTANCE.getModuleDetailComponent().getSettingComponents().stream()
                .filter(row -> row.getSetting() == setting).findFirst().orElseThrow();
    }

    // Layout assigns bounds to off-screen rows too. Scroll the freshly opened panel until the
    // actual switch is in its interactive viewport, regardless of the current GUI scale.
    private static void revealToggle(ClientGameTestContext context, BooleanSetting setting) {
        context.waitFor(client -> client.currentScreen == MenuScreen.INSTANCE && checkbox(setting).width > 0);
        context.runOnClient(client -> {
            var panel = MenuScreen.INSTANCE.getModuleDetailComponent();
            var row = checkbox(setting);
            double centerX = panel.contentX() + panel.contentWidth() / 2;
            double centerY = panel.contentY() + panel.contentHeight() / 2;
            double distance = row.y + row.height / 2 - centerY;
            if (distance > 0) panel.mouseScrolled(centerX, centerY, -distance / 20.0);
        });
        context.waitFor(client -> {
            var row = checkbox(setting);
            return MenuScreen.INSTANCE.getModuleDetailComponent()
                    .isInteractiveHover(row.x + row.width - 20, row.y + row.height / 2);
        });
    }

    private static void idleToggles(ClientGameTestContext context) {
        long[] worst = {0};
        for (int cycle = 0; cycle < 3; cycle++) {
            context.runOnClient(client -> {
                fullLogs().setValue(true);
                MenuScreen.INSTANCE.openGui();
                MenuScreen.INSTANCE.openModuleDetail(Theme.getInstance());
            });
            revealToggle(context, fullLogs());
            context.waitTicks(50);
            context.runOnClient(client -> {
                CheckboxComponent component = checkbox(fullLogs());
                double x = component.x + component.width - 20;
                double y = component.y + component.height / 2;
                long started = System.nanoTime();
                check(component.mouseClicked(x, y, 0), "Full Logs checkbox handles real disable click");
                component.mouseReleased(x, y, 0);
                long elapsed = System.nanoTime() - started;
                worst[0] = Math.max(worst[0], elapsed);
                check(elapsed < 250_000_000L, "Idle disable does not join writer: " + elapsed / 1_000_000L + " ms");
                check(!fullLogs().isValue() && !FullLog.isEnabled(), "Checkbox disables immediately");
                client.setScreen(new TitleScreen());
            });
        }
        FullLog.stop();
        System.out.println("Full Logs idle checkbox toggles: max disable=" + worst[0] / 1_000_000.0 + " ms");
    }

    private record SavedState(boolean logging, boolean cosmetics, float hudX, float hudY) {}

    private static void gameplay(ClientGameTestContext context) {
        try (var world = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Phaze Full Logs");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setDifficulty(Difficulty.PEACEFUL);
        }).create()) {
            context.waitFor(client -> client.player != null && client.world != null);
            context.runOnClient(client -> {
                client.setScreen(null);
                client.interactionManager.attackBlock(client.player.getBlockPos().down(), Direction.UP);
                client.interactionManager.cancelBlockBreaking();
                client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
                client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId, 36, 0, SlotActionType.PICKUP, client.player);
            });
            context.getInput().pressMouse(0);
            context.getInput().releaseMouse(0);
            context.getInput().holdKey(options -> options.forwardKey);
            context.waitTicks(30);
            context.getInput().releaseKey(options -> options.forwardKey);
        }
    }

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
