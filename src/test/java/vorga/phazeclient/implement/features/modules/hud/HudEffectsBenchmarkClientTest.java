package vorga.phazeclient.implement.features.modules.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GraphicsMode;
import net.minecraft.client.option.InactivityFpsLimit;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.rule.GameRules;
import org.lwjgl.opengl.GL11C;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.features.modules.other.HudOptimizer;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkData;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkData.Profile;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static vorga.phazeclient.testsupport.HudEffectsBenchmarkData.PREFIX;
import static vorga.phazeclient.testsupport.HudEffectsBenchmarkData.check;

/** Opt-in, sole-entrypoint fixture. It observes the game's own loop and never calls render itself. */
public final class HudEffectsBenchmarkClientTest implements FabricClientGameTest {
    private static final String SEED = "47450620261202";
    private static final String SCENE = "hud-effects-flat-platform-v1";
    private static final boolean WIDGETS_OFF = Boolean.getBoolean(PREFIX + "widgetsOff");

    @Override
    public void runTest(ClientGameTestContext context) {
        check(Boolean.getBoolean(PREFIX + "enabled"), "Dedicated HUD benchmark opt-in property is required");
        var entrypoints = FabricLoader.getInstance().getEntrypointContainers("fabric-client-gametest", FabricClientGameTest.class);
        check(entrypoints.size() == 1 && entrypoints.getFirst().getEntrypoint().getClass() == getClass(),
                "Benchmark requires exactly one gametest entrypoint; fix dedicated resource filtering first");
        check(!FabricLoader.getInstance().isModLoaded("sodium") && !FabricLoader.getInstance().isModLoaded("iris"),
                "Reference benchmark requires Fabric Indigo without Sodium/Iris");

        long warmup = HudEffectsBenchmarkData.durationNanos("warmupSeconds", 20);
        long sample = HudEffectsBenchmarkData.durationNanos("sampleSeconds", 20);
        long diagnostic = HudEffectsBenchmarkData.durationNanos("diagnosticSeconds", 5);
        int capacity = Integer.parseInt(System.getProperty(PREFIX + "maxFrames", "1000000"));
        check(capacity > 0 && capacity <= 16000000, "maxFrames must be in 1..16000000 (overflow invalidates a case)");
        String variant = label(System.getProperty(PREFIX + "variant", "unspecified"));
        String pair = label(System.getProperty(PREFIX + "pair", "unpaired"));
        String runId = UUID.randomUUID().toString();
        Path profilesDirectory = Path.of(required("profilesDir"));
        Path manifest = Path.of(required("manifest"));
        List<Profile> allProfiles;
        try {
            allProfiles = HudEffectsBenchmarkData.readProfiles(profilesDirectory, manifest);
        } catch (IOException e) {
            throw new AssertionError("Cannot verify the preserved primary profiles", e);
        }
        List<Profile> profiles = HudEffectsBenchmarkData.select(allProfiles, System.getProperty(PREFIX + "profiles"),
                System.getProperty(PREFIX + "orderSeed"));
        context.waitFor(client -> client.getOverlay() == null);
        try {
            context.runOnClient(client -> verifyIsolation(client, profilesDirectory));
        } catch (IOException e) {
            throw new AssertionError("Cannot verify benchmark sandbox isolation", e);
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("schemaVersion", 1);
        metadata.put("status", "preparing");
        metadata.put("variant", variant);
        metadata.put("pair", pair);
        metadata.put("runId", runId);
        metadata.put("startedUtc", Instant.now().toString());
        metadata.put("scene", SCENE);
        metadata.put("worldSeed", SEED);
        metadata.put("caseOrder", profiles.stream().map(Profile::filename).toList());
        metadata.put("orderSeed", System.getProperty(PREFIX + "orderSeed", "not shuffled"));
        metadata.put("fullPrimaryMatrix", profiles.size() == 18);
        metadata.put("measurement", "Consecutive MinecraftClient.render(Z)V TAIL timestamps; normal full client frames");
        metadata.put("fpsFormula", "1000 / meanFrameMs");
        metadata.put("fabricGametestTickSynchronization", true);
        metadata.put("hudWidgetsOffControl", WIDGETS_OFF);
        metadata.put("networkSynchronizerDisabled", System.getProperty("fabric.client.gametest.disableNetworkSynchronizer") != null);
        metadata.put("javaVersion", System.getProperty("java.version"));
        metadata.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        metadata.put("maxHeapBytes", Runtime.getRuntime().maxMemory());
        metadata.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        metadata.put("mods", FabricLoader.getInstance().getAllMods().stream()
                .map(mod -> mod.getMetadata().getId() + "@" + mod.getMetadata().getVersion().getFriendlyString()).sorted().toList());
        metadata.put("smokeDurations", warmup != 20_000_000_000L || sample != 20_000_000_000L || diagnostic != 5_000_000_000L);

        HudEffectsBenchmarkData.Report report;
        try {
            Path output = Files.createDirectories(Path.of(required("outputDir"))).toRealPath();
            check(!output.startsWith(profilesDirectory.toRealPath()), "Outputs must be separate from preserved profile inputs");
            report = new HudEffectsBenchmarkData.Report(output.resolve(variant + "-" + runId), metadata);
        } catch (IOException e) {
            throw new AssertionError("Cannot create benchmark output", e);
        }

        Saved saved = context.computeOnClient(Saved::capture);
        TestSingleplayerContext world = null;
        try {
            context.runOnClient(saved::prepareOptions);
            context.getInput().resizeWindow(1920, 1080);
            world = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(creator -> {
                creator.setWorldName("Phaze HUD effects benchmark");
                creator.setSeed(SEED);
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setDifficulty(Difficulty.PEACEFUL);
                creator.setGenerateStructures(false);
            }).create();
            prepareWorld(world);
            context.waitFor(client -> client.player != null && Math.abs(client.player.getY() - 81) < 0.02
                    && client.player.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.DIAMOND_HELMET)
                    && client.player.getInventory().getStack(9).isOf(Items.DIAMOND)
                    && client.player.hasStatusEffect(StatusEffects.SPEED));
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(client -> {
                client.setScreen(null);
                client.getToastManager().clear();
                client.inGameHud.getChatHud().clear(false);
                metadata.put("glVendor", GL11C.glGetString(GL11C.GL_VENDOR));
                metadata.put("glRenderer", GL11C.glGetString(GL11C.GL_RENDERER));
                metadata.put("glVersion", GL11C.glGetString(GL11C.GL_VERSION));
                metadata.put("resourcePacks", List.copyOf(client.getResourcePackManager().getEnabledIds()));
            });
            // Preparation is outside every timed window; warmup runs separately for every profile.
            context.waitTicks(40);
            report.status("running");
            for (int index = 0; index < profiles.size(); index++) {
                Profile profile = profiles.get(index);
                String scratchName = "hud-effects-bench-" + runId + "-" + index;
                Map<String, Object> result = context.computeOnClient(client -> loadProfile(client, profile, scratchName));
                result.put("requestedWarmupSeconds", warmup / 1e9);
                result.put("requestedSampleSeconds", sample / 1e9);
                result.put("requestedDiagnosticSeconds", diagnostic / 1e9);
                result.put("status", "sampling");
                // Journal a started case too, so an interrupted profile cannot look like a completed run.
                report.add(result);
                int expectedBatchHz = ((Number) result.get("expectedBatchRefreshHz")).intValue();
                HudEffectsBenchmarkProbe fps = new HudEffectsBenchmarkProbe(warmup, sample, capacity, false, expectedBatchHz);
                runWindow(context, fps, profile, scratchName, warmup + sample);
                result.putAll(fps.frames().statistics());
                context.runOnClient(client -> assertLoaded(client, profile, scratchName));
                result.put("status", "sampled_diagnostics_pending");
                report.flush();

                HudEffectsBenchmarkProbe diagnostics = new HudEffectsBenchmarkProbe(0, diagnostic, 0, true, expectedBatchHz);
                runWindow(context, diagnostics, profile, scratchName, diagnostic);
                @SuppressWarnings("unchecked")
                List<String> widgets = (List<String>) result.get("loadedEnabledWidgets");
                Map<String, Object> detail = diagnostics.diagnosticResult(widgets, 1920, 1080);
                result.put("diagnostics", detail);
                result.put("actualDiagnosticSeconds", detail.get("actualSeconds"));
                result.put("observedWidgetCount", detail.get("observedWidgetCount"));
                boolean visible = Boolean.TRUE.equals(detail.get("visibilityVerified"));
                result.put("status", visible ? "complete" : "invalid_widget_visibility");
                result.put("validForComparison", visible);
                report.flush();
                check(visible, "Source HUD widget missing/offscreen; inspect diagnostic journal, do not relocate or disable it");
                System.out.printf(Locale.ROOT, "HUD effects [%s] sha256=%s: %.3f ms mean, %.1f FPS, n=%d, %.3f s%n",
                        profile.filename(), profile.sha256(), result.get("meanFrameMs"), result.get("fps"),
                        result.get("sampleCount"), result.get("actualSampleSeconds"));
            }
            // Recheck all preserved input bytes without ever saving to those paths.
            HudEffectsBenchmarkData.readProfiles(profilesDirectory, manifest);
            report.status("complete");
        } catch (Exception | AssertionError failure) {
            try {
                // Deliberately omit exception messages/config trees, which may contain private settings.
                metadata.put("failureType", failure.getClass().getSimpleName());
                report.status("failed");
            } catch (IOException persistenceFailure) {
                failure.addSuppressed(persistenceFailure);
            }
            throw new AssertionError("HUD effects benchmark failed; completed case journals remain available", failure);
        } finally {
            context.runOnClient(client -> HudEffectsBenchmarkProbe.stopAll());
            try {
                if (world != null) world.close();
            } finally {
                try {
                    context.getInput().resizeWindow(saved.width, saved.height);
                } finally {
                    context.runOnClient(saved::restore);
                }
            }
        }
    }

    private static void runWindow(ClientGameTestContext context, HudEffectsBenchmarkProbe probe, Profile profile,
                                  String scratchName, long requestedNanos) {
        long wallStart = System.nanoTime();
        context.runOnClient(client -> probe.start());
        try {
            context.waitFor(client -> {
                assertScene(client, profile.scale());
                check(ConfigManager.getInstance().getCurrentConfigName().equals(scratchName), "Active profile changed");
                check(System.nanoTime() - wallStart < requestedNanos + 60_000_000_000L, "Frame window stalled");
                return probe.finished();
            }, ClientGameTestContext.NO_TIMEOUT);
            context.runOnClient(client -> probe.verify());
        } finally {
            context.runOnClient(client -> probe.stop());
        }
    }

    private static Map<String, Object> loadProfile(MinecraftClient client, Profile profile, String scratchName) throws IOException {
        ConfigManager manager = ConfigManager.getInstance();
        Path target = manager.getConfigFile(scratchName).toPath();
        check(target.toAbsolutePath().normalize().startsWith(client.runDirectory.toPath().toRealPath()), "Unsafe config target");
        check(!Files.exists(target.resolveSibling(target.getFileName() + ".bak")), "Benchmark must never load a backup");
        Files.write(target, profile.bytes(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        check(HudEffectsBenchmarkData.sha256(Files.readAllBytes(target)).equals(profile.sha256()), "Scratch profile hash mismatch");
        manager.loadConfig(scratchName);
        List<String> disabledNonHud = new ArrayList<>();
        for (Module module : Main.getInstance().getModuleProvider().getModules()) {
            if ((!isWidget(module) && module != HudOptimizer.getInstance()) || module instanceof PaperDoll) {
                if (module.state) disabledNonHud.add(module.getName());
                module.setStateSilent(false);
                check(!module.state, "Could not disable non-HUD/PlayerModel/FakeFPS module");
            }
        }
        client.setScreen(null);
        client.getToastManager().clear();
        client.getInactivityFpsLimiter().onInput();
        BatchedHudBuffer.INSTANCE.invalidate();
        assertLoaded(client, profile, scratchName, false);
        if (WIDGETS_OFF) {
            for (Module module : Main.getInstance().getModuleProvider().getModules())
                if (isWidget(module)) module.setStateSilent(false);
            BatchedHudBuffer.INSTANCE.invalidate();
        }
        assertLoaded(client, profile, scratchName);
        List<String> source = sourceWidgets(profile);
        List<String> loaded = enabledWidgets();
        List<String> registry = Main.getInstance().getModuleProvider().getModules().stream().map(Module::getName).toList();
        List<String> absent = source.stream().filter(name -> !registry.contains(name)).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("profileFilename", profile.filename());
        result.put("profileSha256", profile.sha256());
        result.put("effect", profile.effect());
        result.put("hudScale", profile.scale());
        result.put("sourceEnabledWidgets", source);
        result.put("sourceEnabledWidgetCount", source.size());
        result.put("loadedEnabledWidgets", loaded);
        result.put("loadedEnabledWidgetCount", loaded.size());
        result.put("sourceWidgetsAbsentFromCurrentRegistry", absent);
        result.put("profileSettingsVerified", true);
        result.put("hudWidgetsOffControl", WIDGETS_OFF);
        result.put("validForComparison", false);
        result.put("explicitlyDisabledNonHudOrPlayerModel", disabledNonHud);
        result.put("framebufferWidth", client.getWindow().getFramebufferWidth());
        result.put("framebufferHeight", client.getWindow().getFramebufferHeight());
        result.put("guiScale", client.options.getGuiScale().getValue());
        result.put("contentRefreshHz", 10);
        // Verify the actual native cadence independently of the source's 10 Hz content setting.
        boolean legacyGradients = FpsHud.getInstance().backgroundPreset.getList().contains("Gradient");
        boolean liveBackground = Main.getInstance().getModuleProvider().getModules().stream()
                .filter(Module::isEnabled).anyMatch(module -> {
                    boolean blur = module instanceof RectHudModule rect ? rect.hasActiveBackgroundBlur()
                            : module instanceof ArmorHud armor && armor.hasActiveBackgroundBlur();
                    if (blur) return true;
                    boolean gradient = legacyGradients && (module instanceof RectHudModule rect
                            ? rect.background.isValue() && "Gradient".equals(rect.backgroundPreset.getSelected())
                            : module instanceof ArmorHud armor && armor.background.isValue()
                                    && "Gradient".equals(armor.backgroundPreset.getSelected()));
                    return gradient && module.settings().stream().anyMatch(setting ->
                            "Gradient Speed".equals(setting.getNameKey())
                                    && setting instanceof vorga.phazeclient.api.feature.module.setting.implement.ValueSetting speed
                                    && speed.getValue() > 0);
                });
        result.put("expectedBatchRefreshHz", WIDGETS_OFF ? 0 : liveBackground ? 120 : 10);
        result.put("blurBackgroundHz", 120);
        result.put("hudBackgroundModel", legacyGradients ? "legacy-gradient" : "solid");
        result.put("cornerRadiusMultiplier", legacyGradients ? 1.0 : 0.5);
        result.put("viewDistance", 2);
        result.put("simulationDistance", 5);
        result.put("vsync", false);
        result.put("unlimitedFpsSentinel", 260);
        result.put("fov", client.options.getFov().getValue());
        result.put("graphicsPreset", client.options.getPreset().getValue().toString());
        result.put("camera", Map.of("x", 0.5, "y", 81, "z", 0.5, "yaw", 0, "pitch", 0));
        return result;
    }

    private static void assertLoaded(MinecraftClient client, Profile profile, String scratchName) {
        assertLoaded(client, profile, scratchName, WIDGETS_OFF);
    }

    private static void assertLoaded(MinecraftClient client, Profile profile, String scratchName, boolean widgetsOff) {
        assertScene(client, profile.scale());
        ConfigManager manager = ConfigManager.getInstance();
        check(manager.getCurrentConfigName().equals(scratchName), "Exact scratch profile did not load");
        JsonObject actual = snapshot(manager).getAsJsonObject("modules");
        JsonObject source = profile.config().getAsJsonObject("modules");
        for (Module module : Main.getInstance().getModuleProvider().getModules()) {
            if (module == HudOptimizer.getInstance()) {
                check(module.isEnabled(), "HUDOptimizer must remain enabled");
            } else if (!isWidget(module) || module instanceof PaperDoll) {
                check(!module.state, "Non-HUD/PlayerModel/FakeFPS module was enabled");
                continue;
            }
            JsonObject expected = source.has(module.getName()) ? source.getAsJsonObject(module.getName()) : null;
            boolean enabled = (module == HudOptimizer.getInstance() || !widgetsOff)
                    && expected != null && expected.has("enabled") && expected.get("enabled").getAsBoolean();
            check(module.state == enabled && module.isEnabled() == enabled, "Source widget state mismatch: " + module.getName());
            if (!enabled) continue;
            JsonObject loaded = actual.getAsJsonObject(module.getName());
            if (module != HudOptimizer.getInstance())
                check(loaded.get("hud_scale").getAsFloat() == profile.scale(), "HUD scale mismatch: " + module.getName());
            JsonObject settings = loaded.getAsJsonObject("settings");
            boolean legacyGradients = module instanceof RectHudModule rect ? rect.backgroundPreset.getList().contains("Gradient")
                    : module instanceof ArmorHud armor && armor.backgroundPreset.getList().contains("Gradient");
            JsonObject expectedSettings = expected.getAsJsonObject("settings").deepCopy();
            if (!legacyGradients && expectedSettings.has("Background Preset")
                    && "Gradient".equals(expectedSettings.get("Background Preset").getAsString())) {
                expectedSettings.addProperty("Background Preset", "Custom Color");
                expectedSettings.add("Custom Background Color", expectedSettings.get("Gradient Start Color"));
            }
            for (var setting : expectedSettings.entrySet()) {
                if (!legacyGradients && setting.getKey().startsWith("Gradient ")) continue;
                check(settings.has(setting.getKey()) && equalSetting(setting.getValue(), settings.get(setting.getKey())),
                        "Source HUD setting failed to load: " + module.getName() + " / " + setting.getKey());
            }
        }
    }

    private static boolean equalSetting(JsonElement expected, JsonElement actual) {
        if (expected.isJsonPrimitive() && actual.isJsonPrimitive() && expected.getAsJsonPrimitive().isNumber()
                && actual.getAsJsonPrimitive().isNumber()) return Math.abs(expected.getAsDouble() - actual.getAsDouble()) < 0.0001;
        return expected.equals(actual);
    }

    private static void assertScene(MinecraftClient client, int hudScale) {
        check(client.world != null && client.player != null && client.currentScreen == null && client.getOverlay() == null
                && !client.isPaused() && !client.options.hudHidden, "Expected a normal unpaused world");
        check(client.getWindow().getFramebufferWidth() == 1920 && client.getWindow().getFramebufferHeight() == 1080
                && client.options.getGuiScale().getValue() == 2, "Expected 1920x1080 framebuffer, GUI scale 2");
        check(!client.options.getEnableVsync().getValue() && client.options.getMaxFps().getValue() == 260
                && client.getInactivityFpsLimiter().update() == 260, "Expected VSync off and unlimited ordinary frames");
        check(client.options.getViewDistance().getValue() == 2 && client.options.getSimulationDistance().getValue() == 5,
                "World distances changed");
        check(client.world.getTimeOfDay() == 6000 && !client.world.isRaining() && !client.world.isThundering(),
                "Fixed world time/weather changed");
        check(Math.abs(client.player.getX() - 0.5) < 0.02 && Math.abs(client.player.getY() - 81) < 0.02
                && Math.abs(client.player.getZ() - 0.5) < 0.02 && Math.abs(client.player.getYaw()) < 0.02
                && Math.abs(client.player.getPitch()) < 0.02, "Fixed camera/player position changed");
        for (Module module : Main.getInstance().getModuleProvider().getModules()) {
            if (module.isEnabled() && isWidget(module)) {
                float scale = module instanceof RectHudModule rect ? rect.getHudScale() : ((ArmorHud) module).getHudScale();
                check(scale == hudScale, "Source HUD scale changed during window");
            }
        }
    }

    private static List<String> sourceWidgets(Profile profile) {
        return profile.config().getAsJsonObject("modules").entrySet().stream()
                .filter(e -> e.getKey().endsWith("_hud") && e.getValue().getAsJsonObject().has("enabled")
                        && e.getValue().getAsJsonObject().get("enabled").getAsBoolean())
                .map(Map.Entry::getKey).toList();
    }

    private static List<String> enabledWidgets() {
        return Main.getInstance().getModuleProvider().getModules().stream()
                .filter(module -> isWidget(module) && module.isEnabled()).map(Module::getName).toList();
    }

    private static boolean isWidget(Module module) { return module instanceof RectHudModule || module instanceof ArmorHud; }

    private static void prepareWorld(TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> {
            var level = server.getOverworld();
            level.getGameRules().setValue(GameRules.ADVANCE_TIME, false, server);
            level.getGameRules().setValue(GameRules.ADVANCE_WEATHER, false, server);
            level.getGameRules().setValue(GameRules.DO_MOB_SPAWNING, false, server);
            level.setTimeOfDay(6000);
            level.setWeather(0, 0, false, false);
            for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++)
                level.setBlockState(new BlockPos(x, 80, z), ((x + z) % 2 == 0 ? Blocks.STONE : Blocks.STONE_BRICKS).getDefaultState());
            for (int x = -6; x <= 6; x++) for (int y = 81; y <= 85; y++)
                level.setBlockState(new BlockPos(x, y, 4), (x % 2 == 0 ? Blocks.OAK_PLANKS : Blocks.STONE_BRICKS).getDefaultState());
            var player = server.getPlayerManager().getPlayerList().getFirst();
            player.teleport(level, 0.5, 81, 0.5, Set.of(), 0, 0, false);
            player.clearStatusEffects();
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, -1, 1, false, false, true));
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, -1, 0, false, false, true));
            player.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            player.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            player.equipStack(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            player.equipStack(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            Item[] items = {Items.DIAMOND, Items.GOLD_INGOT, Items.IRON_INGOT, Items.GRASS_BLOCK, Items.OAK_LOG,
                    Items.STONE, Items.APPLE, Items.EMERALD, Items.REDSTONE};
            for (int slot = 0; slot < 36; slot++) player.getInventory().setStack(slot, new ItemStack(items[slot % items.length], 64));
            player.getInventory().setSelectedSlot(0);
            player.setExperienceLevel(30);
            player.setHealth(20);
            player.getHungerManager().setFoodLevel(20);
            player.currentScreenHandler.sendContentUpdates();
        });
    }

    private static void verifyIsolation(MinecraftClient client, Path source) throws IOException {
        check(System.getProperty("fabric.client.gametest") != null && client.world == null, "Requires isolated gametest startup");
        Path sandbox = Path.of(required("sandbox")).toRealPath();
        check(sandbox.getFileName().toString().startsWith("hud-effects-bench"), "Use a dedicated hud-effects-bench* sandbox");
        check(client.runDirectory.toPath().toRealPath().equals(sandbox)
                && Path.of(System.getProperty("user.home")).toRealPath().equals(sandbox)
                && System.getenv("APPDATA") != null && Path.of(System.getenv("APPDATA")).toRealPath().equals(sandbox),
                "runDirectory, APPDATA, user.home and explicit sandbox must be the same isolated directory");
        check(!sandbox.toString().toLowerCase(Locale.ROOT).contains("prismlauncher")
                && !sandbox.toString().toLowerCase(Locale.ROOT).contains(".minecraft"), "Original launcher storage is forbidden");
        check(!source.toRealPath().startsWith(sandbox), "Preserved profile inputs must be outside the writable sandbox");
        check(ConfigManager.getInstance().getConfigsDir().toPath().toRealPath().startsWith(sandbox), "Unsafe ConfigManager directory");
    }

    private static String required(String property) {
        String value = System.getProperty(PREFIX + property);
        check(value != null && !value.isBlank(), "Required benchmark property missing: " + property);
        return value;
    }

    private static String label(String value) {
        check(value.matches("[A-Za-z0-9._-]{1,80}"), "Run labels must use 1..80 ASCII letters/digits/dot/underscore/hyphen");
        return value;
    }

    private static JsonObject snapshot(ConfigManager manager) {
        try {
            Method method = ConfigManager.class.getDeclaredMethod("buildCurrentConfigJson");
            method.setAccessible(true);
            return (JsonObject) method.invoke(manager);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot verify loaded HUD settings", e);
        }
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot preserve fixture state", e);
        }
    }

    /** Existing listeners/autosave are restored; every config read/write stays in the disposable sandbox. */
    private static final class Saved {
        private final List<Runnable> optionRestores = new ArrayList<>();
        private final String configName;
        private final boolean autosave;
        private final Consumer<Setting> settingsListener;
        private final Consumer<Module> modulesListener;
        private final int width, height;
        private final boolean hidden, pause;
        private final Perspective perspective;

        @SuppressWarnings("unchecked")
        private Saved(MinecraftClient client) throws IllegalAccessException {
            ConfigManager manager = ConfigManager.getInstance();
            configName = manager.getCurrentConfigName();
            autosave = field(ConfigManager.class, "autoSaveEnabled").getBoolean(manager);
            settingsListener = (Consumer<Setting>) field(Setting.class, "globalChangeListener").get(null);
            modulesListener = (Consumer<Module>) field(Module.class, "globalStateChangeListener").get(null);
            width = client.getWindow().getWidth(); height = client.getWindow().getHeight();
            hidden = client.options.hudHidden; pause = client.options.pauseOnLostFocus;
            perspective = client.options.getPerspective();
        }

        static Saved capture(MinecraftClient client) {
            try { return new Saved(client); }
            catch (IllegalAccessException e) { throw new AssertionError("Cannot suspend fixture autosave", e); }
        }

        private <T> void option(SimpleOption<T> option, T value) {
            T previous = option.getValue();
            optionRestores.add(() -> option.setValue(previous));
            option.setValue(value);
        }

        void prepareOptions(MinecraftClient client) {
            ConfigManager manager = ConfigManager.getInstance();
            // These writes occur inside the runTest try/finally, after isolation was verified.
            manager.flushNow();
            manager.saveConfig(configName);
            try {
                field(ConfigManager.class, "autoSaveEnabled").setBoolean(manager, false);
                field(ConfigManager.class, "dirtyAt").setLong(manager, 0);
            } catch (IllegalAccessException e) {
                throw new AssertionError("Cannot suspend fixture autosave", e);
            }
            Setting.setGlobalChangeListener(null);
            Module.setGlobalStateChangeListener(null);
            client.options.hudHidden = false;
            client.options.pauseOnLostFocus = false;
            option(client.options.getPreset(), GraphicsMode.FANCY);
            option(client.options.getGuiScale(), 2);
            option(client.options.getViewDistance(), 2);
            option(client.options.getSimulationDistance(), 5);
            option(client.options.getEnableVsync(), false);
            option(client.options.getMaxFps(), 260); // Vanilla's ordinary Unlimited sentinel, not a 260 FPS cap.
            option(client.options.getInactivityFpsLimit(), InactivityFpsLimit.MINIMIZED);
            option(client.options.getFov(), 70);
            option(client.options.getBobView(), false);
            option(client.options.getCloudRenderMode(), CloudRenderMode.OFF);
            client.options.setPerspective(Perspective.FIRST_PERSON);
        }

        void restore(MinecraftClient client) {
            ConfigManager manager = ConfigManager.getInstance();
            try {
                manager.loadConfig(configName);
                optionRestores.forEach(Runnable::run);
                client.options.hudHidden = hidden;
                client.options.pauseOnLostFocus = pause;
                client.options.setPerspective(perspective);
            } finally {
                Setting.setGlobalChangeListener(settingsListener);
                Module.setGlobalStateChangeListener(modulesListener);
                try { field(ConfigManager.class, "autoSaveEnabled").setBoolean(manager, autosave); }
                catch (IllegalAccessException e) { throw new AssertionError("Cannot restore autosave", e); }
            }
        }
    }
}
