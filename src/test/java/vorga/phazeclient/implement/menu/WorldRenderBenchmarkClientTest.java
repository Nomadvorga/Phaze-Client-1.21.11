package vorga.phazeclient.implement.menu;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.world.Difficulty;
import org.lwjgl.opengl.GL11C;
import vorga.phazeclient.benchmark.world.WorldRenderBenchmarkProbe;
import vorga.phazeclient.benchmark.world.WorldRenderBenchmarkScenes;
import vorga.phazeclient.benchmark.world.WorldRenderFrameSampler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class WorldRenderBenchmarkClientTest implements FabricClientGameTest {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private static final String PREFIX = "phaze.worldBench.";
    private static final String SEED = "47450620261202";

    @Override public void runTest(ClientGameTestContext context) {
        requireIsolation();
        double warmup = seconds("warmupSeconds", 20), sample = seconds("sampleSeconds", 20);
        double diagnostics = seconds("diagnosticsSeconds", 5);
        int capacity = Integer.getInteger(PREFIX + "maxFrames", 2_000_000);
        String buildSha = System.getProperty(PREFIX + "buildSha", "");
        if (!buildSha.matches("[a-fA-F0-9]{7,64}")) throw new AssertionError("supply phaze.worldBench.buildSha (7..64 hexadecimal characters)");
        String label = System.getProperty(PREFIX + "label", "run");
        if (!label.matches("[a-zA-Z0-9_-]{1,48}")) throw new AssertionError("invalid benchmark label");
        List<WorldRenderBenchmarkScenes.Case> cases = selectedCases(System.getProperty(PREFIX + "cases", ""));
        boolean matrix = cases.stream().anyMatch(WorldRenderBenchmarkScenes.Case::matrixCase);
        Map<String, Object> profile = profile();
        if (matrix) {
            profile.put("schema", "world-render-matrix-v2");
            profile.put("fixtureGrid", "1.85 x 1.35 blocks, alternate z+0.25, z=-10, arrows y=202.7, players/TNT y=201");
            profile.put("hitRange", "Line 60, Filled 120 alpha 128, Filled 180 alpha 255");
            profile.put("hitboxes", "native outline=1/3.5/6, fill=off/0.5/1, eye-line off/on/on");
            profile.put("cases", WorldRenderBenchmarkScenes.matrix());
        }
        String profileSha = sha256(JSON.toJson(profile).getBytes(StandardCharsets.UTF_8));
        String runId = label + "-" + Instant.now().toString().replace(':', '-');
        Path report = Path.of(System.getProperty(PREFIX + "reportDir", "build/reports/port-v1.2/world-render")).toAbsolutePath().resolve(runId);
        context.waitFor(client -> client.getOverlay() == null);
        context.getInput().resizeWindow(1920, 1080);
        Map<String, Object> metadata = context.computeOnClient(client -> metadata(buildSha, profileSha, label));
        metadata.put("profile", profile);
        metadata.put("networkSynchronizerDisabled", System.getProperty("fabric.client.gametest.disableNetworkSynchronizer") != null);
        metadata.put("requestedSeconds", Map.of("warmup", warmup, "sample", sample, "diagnostics", diagnostics));
        metadata.put("primaryCaseCount", matrix ? WorldRenderBenchmarkScenes.matrix().size() : WorldRenderBenchmarkScenes.cases().size()); metadata.put("selectedCases", cases);
        metadata.put("smokeDurations", matrix ? warmup < 2 || sample < 7 || diagnostics < 1 : warmup != 20 || sample != 20 || diagnostics != 5);
        metadata.put("normalLoopCaveat", "Fabric GameTest synchronizes client/server tasks once per tick; raw intervals include those waits. Keep identical in A/B.");
        List<Map<String, Object>> completed = new ArrayList<>();
        writeJson(report.resolve("metadata.json"), metadata);
        progress(report, metadata, completed, "running");
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Phaze isolated world render benchmark"); creator.setSeed(SEED);
            creator.setGameMode(WorldCreator.Mode.CREATIVE); creator.setDifficulty(Difficulty.PEACEFUL);
        }).create()) {
            WorldRenderBenchmarkScenes[] holder = new WorldRenderBenchmarkScenes[1];
            try {
                prepareWorld(world);
                context.runOnClient(client -> holder[0] = new WorldRenderBenchmarkScenes(client));
                world.getClientWorld().waitForChunksRender();
                context.waitTicks(5);
                context.runOnClient(client -> {
                    if (!WorldRenderBenchmarkProbe.installed) throw new AssertionError("benchmark-only ClientLoop mixin is not installed");
                });
                var shader = context.computeOnClient(client -> shaderState());
                metadata.put("shader", shader);
                writeJson(report.resolve("metadata.json"), metadata);
                for (WorldRenderBenchmarkScenes.Case scene : cases) {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("case", scene); result.put("buildSha", buildSha); result.put("profileSha256", profileSha);
                    try {
                        world.getServer().runOnServer(server -> {
                            for (var player : server.getPlayerManager().getPlayerList()) WorldRenderBenchmarkScenes.prepareServerPlayer(player, scene);
                        });
                        context.waitTicks(2);
                        context.runOnClient(client -> holder[0].setup(scene));
                        world.getClientWorld().waitForChunksRender();
                        if (scene.feature() == WorldRenderBenchmarkScenes.Feature.SHULKER) {
                            context.waitTicks(2);
                            double[] hover = context.computeOnClient(client -> holder[0].hoverPosition());
                            context.getInput().setCursorPos(hover[0], hover[1]);
                            context.waitTicks(2);
                            context.runOnClient(client -> holder[0].requireShulkerHover());
                        } else if (scene.feature() == WorldRenderBenchmarkScenes.Feature.INVENTORY_SCREEN) {
                            context.getInput().setCursorPos(8, 8);
                        }
                        WorldRenderFrameSampler sampler = new WorldRenderFrameSampler(warmup, sample, diagnostics, capacity);
                        context.runOnClient(client -> {
                            WorldRenderBenchmarkProbe.arm(sampler, holder[0].entityIds());
                            WorldRenderBenchmarkProbe.validateDiagnosticFrame = holder[0]::validate;
                        });
                        context.waitFor(client -> sampler.complete(), (int) Math.ceil((warmup + sample + diagnostics + 60) * 200));
                        Map<String, Object> proof = context.computeOnClient(client -> WorldRenderBenchmarkProbe.snapshot());
                        long[] raw = sampler.rawNanos();
                        WorldRenderFrameSampler.Statistics stats = WorldRenderFrameSampler.statistics(raw);
                        result.put("statistics", stats);
                        result.put("actualSeconds", Map.of("warmup", sampler.actualWarmupSeconds(), "sample", sampler.actualSampleSeconds(),
                                "diagnostics", sampler.actualDiagnosticsSeconds()));
                        result.put("sceneDetails", context.computeOnClient(client -> holder[0].sceneDetails()));
                        Map<?, ?> details = (Map<?, ?>) result.get("sceneDetails");
                        result.put("caseSettingsSha256", caseSettingsSha256(profile, scene, details.get("actualFeatureSettings")));
                        result.put("proof", proof);
                        result.put("rawFrameIntervalsNanos", scene.id() + "-raw.csv");
                        writeRaw(report.resolve(scene.id() + "-raw.csv"), raw);
                        context.takeScreenshot(TestScreenshotOptions.of(scene.id() + "-proof").withDestinationDir(report).disableCounterPrefix());
                        result.put("screenshot", scene.id() + "-proof.png");
                        context.runOnClient(client -> WorldRenderBenchmarkProbe.requireValid());
                        // Additional fixed-camera pairs only in explicit diagnostic runs, outside the FPS sample.
                        if (label.startsWith("edges") && scene.feature() == WorldRenderBenchmarkScenes.Feature.NAMETAGS
                                && scene.quality() != WorldRenderBenchmarkScenes.Quality.LOW) {
                            context.runOnClient(client -> {
                                WorldRenderBenchmarkProbe.sampler = null;
                                WorldRenderBenchmarkProbe.diagnostic = false;
                                vorga.phazeclient.implement.features.modules.hud.NametagHud.getInstance().backgroundBlurRadius.setValue(0);
                            });
                            context.waitTicks(2);
                            context.takeScreenshot(TestScreenshotOptions.of(scene.id() + "-plain").withDestinationDir(report).disableCounterPrefix());
                            context.runOnClient(client -> vorga.phazeclient.implement.features.modules.hud.NametagHud.getInstance().background.setValue(false));
                            context.waitTicks(2);
                            context.takeScreenshot(TestScreenshotOptions.of(scene.id() + "-transparent").withDestinationDir(report).disableCounterPrefix());
                            if (scene.entities() == 1 && scene.quality() == WorldRenderBenchmarkScenes.Quality.HIGH) {
                                checkLabels(context, report, scene.id(), !"off".equals(shader.get("name")));
                            }
                        }
                        result.put("status", "passed");
                    } catch (Throwable failure) {
                        result.put("status", "failed");
                        result.put("failureType", failure.getClass().getSimpleName());
                        result.put("proof", context.computeOnClient(client -> WorldRenderBenchmarkProbe.snapshot()));
                        writeJson(report.resolve(scene.id() + ".json"), result);
                        completed.add(result);
                        throw failure;
                    } finally {
                        context.runOnClient(client -> {
                            WorldRenderBenchmarkProbe.sampler = null;
                            WorldRenderBenchmarkProbe.diagnostic = false;
                        });
                    }
                    writeJson(report.resolve(scene.id() + ".json"), result);
                    completed.add(result); progress(report, metadata, completed, "running");
                }
            } finally {
                context.runOnClient(client -> {
                    WorldRenderBenchmarkProbe.stop();
                    if (holder[0] != null) holder[0].close();
                });
            }
        } catch (RuntimeException | Error failure) {
            try {
                progress(report, metadata, completed, "failed");
            } catch (RuntimeException | Error reporting) {
                failure.addSuppressed(reporting);
            }
            throw failure;
        }
        progress(report, metadata, completed, "complete");
        System.out.println("World render benchmark completed: " + completed.size() + " cases; profile SHA-256 " + profileSha);
    }

    private static void checkLabels(ClientGameTestContext context, Path report, String id, boolean shader) {
        boolean shadow = context.computeOnClient(client ->
                vorga.phazeclient.implement.features.modules.hud.NametagHud.getInstance().nametagTextShadow.isValue());
        try {
            for (String mode : List.of("badge", "badge-plain", "badge-blur", "accessory", "wall",
                    "code", "code-plain", "code-blur")) {
                context.runOnClient(client -> {
                    WorldRenderBenchmarkProbe.badgeFixture = true;
                    WorldRenderBenchmarkProbe.codeBadgeFixture = mode.startsWith("code");
                    WorldRenderBenchmarkProbe.depthWrites = 0;
                    WorldRenderBenchmarkProbe.depthFixture = mode.equals("accessory") ? 1 : mode.equals("wall") ? -1 : 0;
                    var nametag = vorga.phazeclient.implement.features.modules.hud.NametagHud.getInstance();
                    // Exercise cached font writers with and without a second quad for glyph shadows.
                    nametag.nametagTextShadow.setValue(!WorldRenderBenchmarkProbe.codeBadgeFixture);
                    nametag.background.setValue(!mode.equals("badge") && !mode.equals("code"));
                    nametag.backgroundBlurRadius.setValue(mode.endsWith("-blur") ? 32 : 0);
                });
                context.waitTicks(3);
                context.takeScreenshot(TestScreenshotOptions.of(id + "-" + mode).withDestinationDir(report).disableCounterPrefix());
                context.runOnClient(client -> {
                    if (WorldRenderBenchmarkProbe.depthFixture != 0 && WorldRenderBenchmarkProbe.depthWrites == 0)
                        throw new AssertionError("Missing test occluder: " + mode);
                });
            }
            LabelImageAssertions.verify(report, id, shader);
        } finally {
            context.runOnClient(client -> {
                vorga.phazeclient.implement.features.modules.hud.NametagHud.getInstance().nametagTextShadow.setValue(shadow);
                WorldRenderBenchmarkProbe.badgeFixture = WorldRenderBenchmarkProbe.codeBadgeFixture = false;
                WorldRenderBenchmarkProbe.depthFixture = 0;
            });
        }
    }

    private static void prepareWorld(TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> {
            var overworld = server.getOverworld();
            var rules = overworld.getGameRules();
            rules.setValue(net.minecraft.world.rule.GameRules.SEND_COMMAND_FEEDBACK, false, server);
            rules.setValue(net.minecraft.world.rule.GameRules.ADVANCE_TIME, false, server);
            rules.setValue(net.minecraft.world.rule.GameRules.ADVANCE_WEATHER, false, server);
            rules.setValue(net.minecraft.world.rule.GameRules.DO_MOB_SPAWNING, false, server);
            rules.setValue(net.minecraft.world.rule.GameRules.RANDOM_TICK_SPEED, 0, server);
            overworld.setTimeOfDay(6000);
            overworld.setWeather(1_000_000, 0, false, false);
            server.setDifficulty(Difficulty.PEACEFUL, true);
            server.getPlayerManager().setViewDistance(2);
            server.getPlayerManager().setSimulationDistance(5);
        });
        for (String command : new String[]{
                "difficulty peaceful", "gamemode creative @a", "tp @a 0.5 206 -18.5 0 14",
                "fill -30 200 -30 30 200 30 minecraft:smooth_stone", "kill @e[type=!minecraft:player]"
        }) world.getServer().runCommand(command);
    }

    public static String caseSettingsSha256(Map<String, Object> profile, WorldRenderBenchmarkScenes.Case scene,
                                            Object actualFeatureSettings) {
        // Profile and scene settings already preserve insertion order. Map.of can shuffle the envelope across JVMs.
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("profile", profile);
        document.put("case", scene);
        document.put("actualFeatureSettings", java.util.Objects.requireNonNull(actualFeatureSettings));
        return sha256(JSON.toJson(document).getBytes(StandardCharsets.UTF_8));
    }

    public static Map<String, Object> profile() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schema", "world-render-v1"); result.put("seed", SEED); result.put("worldType", "Fabric consistent-settings flat preset");
        result.put("framebuffer", List.of(1920, 1080)); result.put("guiScale", 2);
        result.put("viewDistance", 2); result.put("simulationDistance", 5);
        result.put("vsync", false); result.put("fpsLimit", "unlimited (vanilla option 260)");
        result.put("fov", 70); result.put("perspective", "first_person");
        result.put("camera", List.of(.5, 206, -18.5, 0, 14)); result.put("time", 6000);
        result.put("weather", "clear/frozen"); result.put("mode", "creative/peaceful");
        result.put("floor", "smooth_stone x/z -30..30 at y=200");
        result.put("armor", "diamond helmet/chestplate/leggings/boots; diamond sword; shield");
        result.put("fixtureGrid", "2.4 x 3.0 blocks; alternate column z+0.25; 1/5/10 columns; origin z=0; arrows y=202.7, players y=201");
        result.put("arrowLoop", "before each client tick reset launch state, velocity=(0,0.12,0.20); normal vanilla arrow tick and real module trajectory prediction");
        result.put("hitRange", "all players; no self; thick; radius=.85 thickness=.12 height=.04 segments=60 color=FF44DDFF");
        result.put("hitboxes", "native EntityHitboxDebugRenderer; white outline=1 fill=false opacity=.3 eye-line on redInReach=false");
        result.put("paperDoll", "standing diamond gear; head Static; x/y=24 scale=1.5; autohide off");
        result.put("inventoryHud", "x/y=22 scale=1.5 counts on; 27 visible slots from 36 main slots; InventoryHudTestWorkloads emptyMain/fullMain");
        result.put("inventoryFullModelGroups", 9);
        result.put("inventoryFullSignatures", List.of("stone x64", "oak_planks x32", "diamond x16", "golden_apple x8",
                "diamond_sword damage87 SharpnessIII", "diamond_pickaxe damage240 EfficiencyIV UnbreakingIII", "shield damage60", "clock", "compass"));
        result.put("shulker", "27 logical slots; distinct item types count=32+i; full enchanted uses real Unbreaking III");
        result.put("contents", List.of("stone", "granite", "diorite", "andesite", "deepslate", "cobblestone", "dirt",
                "coarse_dirt", "sand", "red_sand", "gravel", "oak_log", "spruce_log", "birch_log", "jungle_log", "acacia_log",
                "dark_oak_log", "oak_planks", "glass", "bricks", "iron_ingot", "gold_ingot", "diamond", "emerald", "redstone", "lapis_lazuli", "coal"));
        result.put("vanillaInventory", "actual InventoryScreen; test mixin suppresses creative-screen replacement only");
        result.put("cases", WorldRenderBenchmarkScenes.cases());
        return result;
    }

    public static List<WorldRenderBenchmarkScenes.Case> selectedCases(String filter) {
        filter = filter.trim();
        if (filter.isEmpty()) return WorldRenderBenchmarkScenes.cases();
        if (filter.equals("matrix")) return WorldRenderBenchmarkScenes.matrix();
        Set<String> ids = Arrays.stream(filter.split(",", -1)).map(String::trim).collect(Collectors.toSet());
        List<WorldRenderBenchmarkScenes.Case> selected = WorldRenderBenchmarkScenes.cases().stream().filter(c -> ids.contains(c.id())).toList();
        if (selected.isEmpty()) selected = WorldRenderBenchmarkScenes.matrix().stream().filter(c -> ids.contains(c.id())).toList();
        if (ids.contains("") || selected.size() != ids.size()) throw new IllegalArgumentException("unknown/empty world benchmark case selector");
        return selected;
    }

    private static void requireIsolation() {
        String value = System.getProperty(PREFIX + "isolatedRoot", "");
        if (value.isBlank()) throw new AssertionError("phaze.worldBench.isolatedRoot is required");
        Path root = Path.of(value).toAbsolutePath().normalize();
        for (Path path : List.of(FabricLoader.getInstance().getGameDir(), Path.of(System.getProperty("user.home")),
                Path.of(java.util.Objects.requireNonNull(System.getenv("APPDATA"), "isolated APPDATA is required")))) {
            if (!path.toAbsolutePath().normalize().startsWith(root)) throw new AssertionError("gameDir, user.home and APPDATA must be inside the isolated root");
        }
    }

    private static double seconds(String key, double fallback) {
        double result = Double.parseDouble(System.getProperty(PREFIX + key, Double.toString(fallback)));
        if (!Double.isFinite(result) || result <= 0 || result > 3600) throw new AssertionError("invalid positive phase seconds: " + key);
        return result;
    }

    // Query only after the world pipeline has been created. Loading Iris does not imply an active pack.
    private static Map<String, Object> shaderState() {
        String expected = System.getProperty(PREFIX + "expectedShader", "");
        Map<String, Object> state = new LinkedHashMap<>();
        String name = "off";
        try {
            if (FabricLoader.getInstance().isModLoaded("iris")) {
                var api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                Object iris = api.getMethod("getInstance").invoke(null);
                if ((boolean) api.getMethod("isShaderPackInUse").invoke(iris)) {
                    name = (String) Class.forName("net.irisshaders.iris.Iris").getMethod("getCurrentPackName").invoke(null);
                    Path folder = FabricLoader.getInstance().getGameDir().resolve("shaderpacks").toAbsolutePath().normalize();
                    Path pack = folder.resolve(name).normalize();
                    if (!folder.equals(pack.getParent()) || !Files.isRegularFile(pack))
                        throw new AssertionError("Benchmark requires a shader pack archive in shaderpacks/: " + name);
                    state.put("sha256", sha256(Files.readAllBytes(pack)));
                    var options = new java.util.Properties();
                    Path settings = pack.resolveSibling(name + ".txt");
                    if (Files.exists(settings)) try (var stream = Files.newInputStream(settings)) { options.load(stream); }
                    state.put("optionsSha256", sha256(JSON.toJson(new java.util.TreeMap<>(options)).getBytes(StandardCharsets.UTF_8)));
                }
            }
        } catch (ReflectiveOperationException | IOException failure) {
            throw new AssertionError("Cannot confirm the real shader pipeline", failure);
        }
        if (!expected.isBlank() && !expected.equals(name)) throw new AssertionError("Expected shader " + expected + ", got " + name);
        state.put("name", name);
        System.out.println("World benchmark shader: " + state);
        return state;
    }

    private static Map<String, Object> metadata(String buildSha, String profileSha, String label) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schema", "world-render-report-v1"); result.put("createdUtc", Instant.now().toString());
        result.put("buildSha", buildSha); result.put("profileSha256", profileSha); result.put("label", label);
        result.put("measurement", "consecutive MinecraftClient.render(boolean) HEAD timestamps from normal client loop; untrimmed nanoseconds");
        result.put("fpsFormula", "1000 / arithmetic mean raw full-game frame interval in milliseconds");
        result.put("percentiles", "nearest-rank p95/p99; even median midpoint");
        result.put("java", System.getProperty("java.version")); result.put("vm", System.getProperty("java.vm.name"));
        result.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        result.put("arch", System.getProperty("os.arch")); result.put("cpu", System.getenv("PROCESSOR_IDENTIFIER"));
        result.put("logicalProcessors", Runtime.getRuntime().availableProcessors()); result.put("maxHeapBytes", Runtime.getRuntime().maxMemory());
        result.put("gpuVendor", GL11C.glGetString(GL11C.GL_VENDOR)); result.put("gpuRenderer", GL11C.glGetString(GL11C.GL_RENDERER));
        result.put("glVersion", GL11C.glGetString(GL11C.GL_VERSION));
        result.put("mods", FabricLoader.getInstance().getAllMods().stream().map(mod -> mod.getMetadata().getId() + "@"
                + mod.getMetadata().getVersion().getFriendlyString()).sorted().toList());
        Map<String, String> classes = new LinkedHashMap<>();
        for (String name : List.of("vorga/phazeclient/implement/features/modules/trajectory/PredictionsRenderer.class",
                "vorga/phazeclient/implement/hitrange/HitRangeCircleRenderer.class", "vorga/phazeclient/implement/hud/PaperDollRenderer.class",
                "vorga/phazeclient/implement/hud/CustomHudRenderer.class", "vorga/phazeclient/implement/features/modules/inventory/ShulkerPreview.class")) {
            try (InputStream in = WorldRenderBenchmarkClientTest.class.getClassLoader().getResourceAsStream(name)) {
                classes.put(name, in == null ? "missing" : sha256(in.readAllBytes()));
            } catch (IOException e) { throw new AssertionError("cannot hash loaded benchmark target", e); }
        }
        result.put("targetClassSha256", classes);
        return result;
    }

    public static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static void progress(Path directory, Map<String, Object> metadata, List<Map<String, Object>> completed, String status) {
        writeJson(directory.resolve("progress.json"), Map.of("status", status, "metadata", metadata, "cases", completed));
        StringBuilder csv = new StringBuilder("case,status,build_sha,profile_sha256,fps,mean_ms,median_ms,p95_ms,p99_ms,max_ms,samples,duration_seconds\n");
        for (Map<String, Object> item : completed) {
            var scene = (WorldRenderBenchmarkScenes.Case) item.get("case");
            csv.append(scene.id()).append(',').append(item.get("status")).append(',').append(item.get("buildSha")).append(',').append(item.get("profileSha256"));
            var s = (WorldRenderFrameSampler.Statistics) item.get("statistics");
            if (s == null) csv.append(",,,,,,,,");
            else csv.append(String.format(Locale.ROOT, ",%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%d,%.9f",
                    s.fps(), s.meanMs(), s.medianMs(), s.p95Ms(), s.p99Ms(), s.maxMs(), s.samples(), s.durationSeconds()));
            csv.append('\n');
        }
        writeText(directory.resolve("summary.csv"), csv.toString());
    }

    public static void writeJson(Path path, Object value) { writeText(path, JSON.toJson(value) + "\n"); }
    private static void writeText(Path path, String text) {
        try {
            Files.createDirectories(path.getParent());
            Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temporary, text, StandardCharsets.UTF_8);
            try { Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) { throw new AssertionError("cannot persist world-render progress", e); }
    }

    private static void writeRaw(Path path, long[] raw) {
        try {
            Files.createDirectories(path.getParent());
            try (var out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                out.write("frame,interval_nanos\n");
                for (int i = 0; i < raw.length; i++) { out.write(Integer.toString(i)); out.write(','); out.write(Long.toString(raw[i])); out.newLine(); }
            }
        } catch (IOException e) { throw new AssertionError("cannot persist raw frames", e); }
    }
}
