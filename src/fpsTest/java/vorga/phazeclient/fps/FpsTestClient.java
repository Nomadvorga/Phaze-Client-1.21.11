package vorga.phazeclient.fps;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.NoticeScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.gen.GeneratorOptions;
import net.minecraft.world.gen.WorldPresets;
import net.minecraft.world.level.LevelInfo;
import net.minecraft.world.rule.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.hud.BenchmarkPanels;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** One run per launch. Only this distribution registers the entry point and frame hook. */
public final class FpsTestClient implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("PhazeFPS");
    private static final boolean SMOKE = FabricLoader.getInstance().isDevelopmentEnvironment() && Boolean.getBoolean("phaze.fps.smoke");
    private static final int WARMUP = SMOKE ? 300 : 3000;
    private static final int MEASURE = SMOKE ? 500 : 7000;
    private static final FrameSample SAMPLE = new FrameSample();
    private enum Stage { TITLE, LOADING, SETTLING, MEASURING, DONE }
    private Stage stage = Stage.TITLE;
    private final List<Scene> scenes = Scene.matrix();
    private final String world = "Phaze FPS " + UUID.randomUUID();
    private static IntegratedServer server;
    private boolean suspended;
    private boolean enteredFullscreen;
    private Boolean savedPauseOnLostFocus;
    private long stableSince;
    private CompletableFuture<Void> prepared;
    private long deadline, settle;
    private int index, panels, enabled, width, height, gui;
    private String profile;
    private boolean hidden;
    private Perspective perspective;
    private BenchmarkReport report;

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (stage != Stage.DONE && stage != Stage.TITLE) finish(client, "Игра закрыта", true);
        });
    }

    public static boolean fixedView(MinecraftClient client) {
        return server != null && client.getServer() == server && client.world != null;
    }

    public static void frame() {
        if (SAMPLE.active()) SAMPLE.frame(System.nanoTime());
    }

    private void tick(MinecraftClient client) {
        if (stage == Stage.DONE) return;
        try {
            if (stage == Stage.TITLE) {
                // A launch directly into a world/server never starts an automatic test.
                if (client.world != null || client.getServer() != null || client.getCurrentServerEntry() != null) {
                    stage = Stage.DONE;
                } else if (client.currentScreen instanceof TitleScreen && client.getOverlay() == null) {
                    create(client);
                }
                return;
            }
            long now = System.nanoTime();
            if (now > deadline) throw new IllegalStateException("Time limit exceeded in " + stage);
            if (stage == Stage.LOADING) {
                if (client.currentScreen instanceof TitleScreen) throw new IllegalStateException("World creation cancelled");
                if (client.world == null || client.player == null || client.currentScreen != null || client.getOverlay() != null) return;
                var local = client.getServer();
                if (!owns(local) || !client.isInSingleplayer()) {
                    stage = Stage.DONE;
                    return;
                }
                server = local;
                stage = Stage.SETTLING;
                // The unattended development run can lose focus as the display mode changes.
                // Real samples still require focus and restart after a pause.
                if (SMOKE) {
                    savedPauseOnLostFocus = client.options.pauseOnLostFocus;
                    client.options.pauseOnLostFocus = false;
                }
                // Window applies this request on swap. Leave the persisted fullscreen option alone.
                if (!client.getWindow().isFullscreen()) {
                    enteredFullscreen = true;
                    client.getWindow().toggleFullscreen();
                }
                prepared = CompletableFuture.runAsync(() -> {
                    if (!owns(local) || local.getPlayerManager().getPlayerList().size() != 1)
                        throw new IllegalStateException("Unexpected test world");
                    HudWorkload.prepareWorld(local);
                }, local);
                return;
            }
            if (client.getServer() != server || client.player == null || client.world == null) {
                finish(client, "Мир закрыт", true);
                return;
            }
            var window = client.getWindow();
            if (window.isMinimized() || !SMOKE && !client.isWindowFocused()) {
                if (!suspended) {
                    suspended = true;
                    SAMPLE.stop();
                    deadline = now + 300_000_000_000L;
                    window.setTitle("Phaze FPS Test · Пауза. Верните фокус окну игры");
                }
                return;
            }
            if (suspended) {
                suspended = false;
                // Vanilla may have paused singleplayer on focus loss.
                if (client.currentScreen instanceof GameMenuScreen) client.setScreen(null);
                if (stage == Stage.MEASURING) {
                    next(client);
                    return;
                }
                stableSince = settle = 0;
            }
            if (stage == Stage.SETTLING) {
                if (client.currentScreen != null) {
                    LOG.info("FPS setup interrupted by {} (focused={})", client.currentScreen.getClass().getName(), client.isWindowFocused());
                    finish(client, "Тест отменён", false);
                    return;
                }
                if (!window.isFullscreen()) {
                    finish(client, "Тест остановлен. Полноэкранный режим выключен или недоступен", false);
                    return;
                }
                if (!prepared.isDone()) return;
                prepared.join();
                if (!client.player.getInventory().getStack(9).isOf(Items.DIAMOND) || !client.player.hasStatusEffect(StatusEffects.SPEED)
                        || !positioned(client) || client.getOverlay() != null) return;
                int w = window.getFramebufferWidth(), h = window.getFramebufferHeight(), scale = window.getScaleFactor();
                if (stableSince == 0 || width != w || height != h || gui != scale || w <= 0 || h <= 0) {
                    width = w;
                    height = h;
                    gui = scale;
                    stableSince = now;
                    settle = 0;
                    return;
                }
                if (now - stableSince < 1_000_000_000L) return;
                if (settle == 0) settle = now;
                client.player.setYaw(0);
                client.player.setPitch(0);
                if (now - settle < (SMOKE ? 1L : 10L) * 1_000_000_000L) return;
                if (!client.worldRenderer.isTerrainRenderComplete() && now - settle < 30_000_000_000L) return;
                start(client);
                return;
            }
            Scene scene = scenes.get(index);
            if (scene.chat() ? !(client.currentScreen instanceof ChatScreen) : client.currentScreen != null) {
                finish(client, "Тест отменён при смене экрана", false);
                return;
            }
            if (!window.isFullscreen() || client.isPaused() || client.getOverlay() != null || client.options.hudHidden || !positioned(client)
                    || Math.abs(client.player.getYaw()) > .1f || Math.abs(client.player.getPitch()) > .1f
                    || client.options.getPerspective() != Perspective.FIRST_PERSON || width != window.getFramebufferWidth()
                    || height != window.getFramebufferHeight() || gui != window.getScaleFactor()) {
                finish(client, "Тест прерван из-за изменения камеры, экрана или размера окна", false);
                return;
            }
            if (SAMPLE.active()) return;
            var stats = SAMPLE.finish();
            int drawn = BenchmarkPanels.laidOut();
            if (!scene.off() && (drawn == 0 || !BatchedHudBuffer.INSTANCE.hasContent()
                    || scene.breakdown() && scene.chat() && drawn != panels))
                throw new IllegalStateException("Missing HUD presentation");
            report.add(scene, enabled, panels, drawn, stats);
            LOG.info("Scene {}/{} complete, {} frames, {} fps, {}/{} panels", index + 1, scenes.size(),
                    stats.frames(), Math.round(stats.fps()), drawn, panels);
            if (++index == scenes.size()) finish(client, "Тест завершён", false);
            else next(client);
        } catch (RuntimeException failure) {
            LOG.error("FPS test failed in {}", stage, failure);
            finish(client, "Ошибка теста. Подробности в latest.log", false);
        }
    }

    private boolean owns(IntegratedServer local) {
        return local != null && world.equals(local.getSaveProperties().getLevelName())
                && world.equals(local.getSavePath(WorldSavePath.ROOT).normalize().getFileName().toString());
    }

    private static boolean positioned(MinecraftClient client) {
        return client.player.squaredDistanceTo(.5, 81, .5) < .01;
    }

    private void create(MinecraftClient client) {
        stage = Stage.LOADING;
        deadline = System.nanoTime() + 300_000_000_000L;
        if (client.getLevelStorage().levelExists(world)) throw new IllegalStateException("World already exists");
        var data = DataConfiguration.SAFE_MODE;
        var info = new LevelInfo(world, GameMode.CREATIVE, false, Difficulty.PEACEFUL, false,
                new GameRules(data.enabledFeatures()), data);
        LOG.info("Creating a fresh local FPS test world");
        client.createIntegratedServerLoader().createAndStart(world, info, new GeneratorOptions(HudWorkload.SEED, false, false),
                registries -> registries.getOrThrow(RegistryKeys.WORLD_PRESET).getOrThrow(WorldPresets.FLAT)
                        .value().createDimensionsRegistryHolder(), client.currentScreen);
    }

    private void start(MinecraftClient client) {
        var configs = ConfigManager.getInstance();
        String original = configs.getCurrentConfigName();
        if (configs.createNewConfig() == null) throw new IllegalStateException("Cannot create scratch profile");
        profile = original;
        hidden = client.options.hudHidden;
        perspective = client.options.getPerspective();
        LOG.info("Fullscreen ready, {}x{}, GUI {}", width, height, gui);
        report = new BenchmarkReport(client);
        client.options.hudHidden = false;
        client.options.setPerspective(Perspective.FIRST_PERSON);
        // Set runtime limits directly so an options.txt write cannot save benchmark overrides.
        client.getWindow().setVsync(false);
        client.getInactivityFpsLimiter().setMaxFps(GameOptions.MAX_FPS_LIMIT);
        stage = Stage.MEASURING;
        next(client);
    }

    private void next(MinecraftClient client) {
        Scene scene = scenes.get(index);
        panels = scene.workload().configure(client).size();
        enabled = (int) Main.getInstance().getModuleProvider().getModules().stream()
                .filter(m -> HudWorkload.isHud(m) && m.isEnabled()).count();
        client.getWindow().setTitle("Phaze FPS Test  " + (index + 1) + "/" + scenes.size() + "  ·  "
                + scene.mode() + "  ·  " + scene.label() + "  " + scene.size() + "  ·  Esc — отмена");
        long now = System.nanoTime();
        deadline = now + 90_000_000_000L;
        SAMPLE.begin(now, WARMUP * 1_000_000L, MEASURE * 1_000_000L);
    }

    private void finish(MinecraftClient client, String status, boolean closing) {
        if (stage == Stage.DONE) return;
        stage = Stage.DONE;
        SAMPLE.stop();
        var ownedServer = server;
        server = null;
        try {
            restore(client, closing);
        } catch (RuntimeException failure) {
            LOG.error("Could not restore tester settings", failure);
        }
        String message = "";
        if (report == null) report = new BenchmarkReport("Измерения ещё не начались.");
        try {
            Path result = report.save(client.runDirectory.toPath(), status, WARMUP, MEASURE, SMOKE);
            message = result.toAbsolutePath().toString();
            LOG.info("{} — FPS report saved to {}", status, message);
        } catch (IOException | RuntimeException failure) {
            LOG.error("Failed to write FPS report", failure);
            message = "Не удалось сохранить файл. Подробности в latest.log";
        }
        if (closing || client.world != null && (ownedServer == null || client.getServer() != ownedServer)) return;
        if (ownedServer != null && client.getServer() == ownedServer) {
            client.disconnect(net.minecraft.client.world.ClientWorld.QUITTING_MULTIPLAYER_TEXT);
        }
        if (SMOKE || Boolean.getBoolean("phaze.fps.autoExit")) client.scheduleStop();
        else client.setScreen(new NoticeScreen(() -> client.setScreen(new TitleScreen()), Text.literal(status),
                Text.literal(message + "  Перед обычной игрой верните основную JAR Phaze и перезапустите Minecraft.")));
    }

    private void restore(MinecraftClient client, boolean closing) {
        if (savedPauseOnLostFocus != null) client.options.pauseOnLostFocus = savedPauseOnLostFocus;
        if (enteredFullscreen && client.getWindow().isFullscreen()) {
            client.getWindow().toggleFullscreen();
            LOG.info("Restoring windowed mode");
        }
        client.updateWindowTitle();
        if (profile == null) return;
        client.getWindow().setVsync(client.options.getEnableVsync().getValue());
        client.getInactivityFpsLimiter().setMaxFps(client.options.getMaxFps().getValue());
        client.options.hudHidden = hidden;
        client.options.setPerspective(perspective);
        if (!closing && !ConfigManager.getInstance().loadConfig(profile)) LOG.warn("Could not restore temporary profile");
    }
}
