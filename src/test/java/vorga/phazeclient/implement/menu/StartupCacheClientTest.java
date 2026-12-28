package vorga.phazeclient.implement.menu;

import com.mojang.blaze3d.textures.GpuTexture;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screen.SplashOverlay;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.resource.ResourceReload;
import net.minecraft.resource.ResourceType;
import net.minecraft.util.Identifier;
import net.minecraft.world.Difficulty;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.cache.ClientAssetCache;
import vorga.phazeclient.api.system.cache.StartupCache;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.implement.features.modules.hud.CpsHud;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.menu.components.implement.other.SearchComponent;
import vorga.phazeclient.implement.menu.loading.StartupPreloader;
import vorga.phazeclient.testsupport.ClientGpu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.lwjgl.opengl.GL11C.*;

public final class StartupCacheClientTest implements FabricClientGameTest {
    private static int checks;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        var saved = context.computeOnClient(client -> client.currentScreen);
        var cache = ClientAssetCache.get();
        boolean customLoading = MenuUiSettings.isCustomLoadingScreenEnabled();
        context.runOnClient(client -> {
            verifyPreparation();
            check(cache.directory().endsWith(Path.of("Phaze", "cache")), "cache is inside the game folder");
            check(!cache.build().startsWith("unstamped-"), "deterministic build fingerprint is packaged");
            String expectWarm = System.getProperty("phaze.startupCache.expectWarm");
            if ("true".equalsIgnoreCase(expectWarm)) {
                check(cache.hits() >= 8, "repeat launch restores fonts, atlas pixels and module order");
                check(cache.writes() == 0, "unchanged launch does not rewrite cached assets");
            } else if ("false".equalsIgnoreCase(expectWarm)) {
                check(cache.writes() >= 8, "cold launch builds the compact asset cache");
            } else {
                check(cache.hits() + cache.writes() >= 8,
                        "launch restores or builds fonts, atlas pixels and module order");
                check(cache.misses() == cache.writes(), "every missing startup entry is rebuilt");
            }
            MenuScreen.INSTANCE.openGui();
            check(MenuScreen.INSTANCE.getAnimation().getOutputFloat() < 0.25F,
                    "first opening starts its animation after startup warmup");
        });
        context.waitFor(client -> MenuScreen.INSTANCE.getAnimation().getOutputFloat() > 0.1F);
        context.runOnClient(client -> check(MenuScreen.INSTANCE.getAnimation().getOutputFloat() < 1.0F,
                "first opening has intermediate animation frames"));
        context.waitFor(client -> MenuScreen.INSTANCE.getAnimation().isDone());
        context.runOnClient(client -> {
            long reads = cache.hits() + cache.misses();
            long begin = System.nanoTime();
            var draw = ClientGpu.gameContext(client);
            GuiBatch.use(draw);
            MenuScreen.INSTANCE.render(draw, -10000, -10000, 0);
            GuiBatch.flush();
            glFinish();
            check(cache.hits() + cache.misses() == reads, "first GUI open needs no new asset preparation");
            check(glGetError() == GL_NO_ERROR, "prewarmed GUI renders without GL errors");
            System.out.println("[Phaze startup check] first GUI open+draw+GPU drain ms=" + (System.nanoTime() - begin) / 1_000_000.0
                    + "; hits=" + cache.hits() + "; misses=" + cache.misses() + "; writes=" + cache.writes());
            for (ModuleCategory category : new ModuleCategory[]{ModuleCategory.HUD, ModuleCategory.UTILITIES,
                    ModuleCategory.OTHER, ModuleCategory.ALL}) {
                MenuScreen.INSTANCE.setCategory(category);
                MenuScreen.INSTANCE.render(draw, -10000, -10000, 0);
                GuiBatch.flush();
                glFinish();
                check(cache.hits() + cache.misses() == reads, "first category switch needs no parsing: " + category);
                check(glGetError() == GL_NO_ERROR, "first category switch renders cleanly: " + category);
            }
            verifyClipboardRouting(MenuScreen.INSTANCE);
        });
        context.takeScreenshot("startup-prewarmed-first-gui");
        context.runOnClient(client -> {
            client.setScreen(saved);
            MenuScreen.INSTANCE.openGui();
            check(MenuScreen.INSTANCE.getAnimation().getOutputFloat() < 0.25F, "reopening starts a fresh animation too");
            client.setScreen(saved);
        });

        boolean dashCompat = Boolean.getBoolean("phaze.startupCache.dashCompat");
        if (dashCompat) {
            context.waitFor(client -> dashCacheSaved());
            check(dashCacheSaved(), "DashLoader's vanilla completion hook finishes saving its metadata");
        }

        Path fixture = context.computeOnClient(client -> createPanoramaFixture());
        String panoramaId = "custom:" + fixture.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        try {
            var scan = context.computeOnClient(client -> MenuPanoramaRegistry.reload());
            context.waitFor(client -> scan.isDone());
            check(scan.getNow(false), "panorama directory scanned");
            var upload = context.computeOnClient(client -> {
                for (Runnable task : MenuPanoramaRegistry.startupTextureTasks()) task.run();
                return MenuPanoramaRegistry.prepareSelection(MenuPanoramaRegistry.findById(panoramaId));
            });
            context.waitFor(client -> upload.isDone() && MenuPanoramaRegistry.findById(panoramaId).hasPreviewTexture());
            check(upload.getNow(false), "custom panorama uploaded");
            for (boolean custom : dashCompat ? new boolean[0] : new boolean[]{true, false}) {
                AtomicInteger callbacks = new AtomicInteger();
                int generation = StartupPreloader.generation();
                var timings = StartupPreloader.timings();
                var categories = StartupPreloader.warmedCategories();
                context.runOnClient(client -> {
                    MenuUiSettings.syncCustomLoadingScreenEnabled(custom);
                    check(StartupPreloader.isComplete() && StartupPreloader.generation() == generation,
                            "later loading screens retain the completed startup state");
                    ResourceReload complete = new ResourceReload() {
                        public CompletableFuture<?> whenComplete() { return CompletableFuture.completedFuture(null); }
                        public float getProgress() { return 1; }
                        public boolean isComplete() { return true; }
                        public void throwException() { }
                    };
                    var overlay = new SplashOverlay(client, complete, failure -> {
                        check(failure.isEmpty(), "ordinary reload succeeds");
                        callbacks.incrementAndGet();
                    }, false);
                    check(!(Boolean) field(overlay, "phaze$startupOverlay"), "a later overlay cannot show startup phases");
                    client.setOverlay(overlay);
                    overlay.tick();
                    check(callbacks.get() == 1, "vanilla tick completes a later reload without startup work");
                });
                context.waitFor(client -> client.getOverlay() == null);
                context.runOnClient(client -> {
                    verifyPreparation();
                    check(StartupPreloader.generation() == generation && StartupPreloader.timings().equals(timings)
                                    && StartupPreloader.warmedCategories().equals(categories),
                            "later overlays do not rerun or re-time preparation with custom loading " + custom);
                    check(callbacks.get() == 1, "exactly one vanilla completion callback with custom loading " + custom);
                    var panorama = MenuPanoramaRegistry.findById(panoramaId);
                    check(panorama.isCustom() && panorama.hasPreviewTexture(), "local panorama preview is ready");
                    check(((CustomPanoramaDescriptor) panorama).textures.hasCube(), "fixture faces remain uploaded after ordinary reload");
                    client.setScreen(saved);
                });
            }
            verifyWorldReloads(context, panoramaId);
        } finally {
            context.runOnClient(client -> {
                MenuUiSettings.syncCustomLoadingScreenEnabled(customLoading);
                client.setOverlay(null);
                client.setScreen(saved);
            });
            var deleted = context.computeOnClient(client -> MenuPanoramaRegistry.deleteCustomPanorama(panoramaId));
            context.waitFor(client -> deleted.isDone());
            check(deleted.getNow(false), "fixture removed after upload");
        }
        try (var paths = Files.walk(cache.directory())) {
            long size = paths.filter(Files::isRegularFile).mapToLong(path -> {
                try { return Files.size(path); } catch (IOException error) { throw new RuntimeException(error); }
            }).sum();
            check(size <= StartupCache.DEFAULT_BUDGET, "complete disk cache stays bounded");
            System.out.println("[Phaze startup check] cache bytes=" + size);
        } catch (IOException error) { throw new AssertionError(error); }
        System.out.println("Startup cache client checks passed: " + checks);
    }

    /** All four categories already own a card for the same module. Never touch the user clipboard. */
    private static void verifyClipboardRouting(MenuScreen menu) {
        var fps = FpsHud.getInstance();
        boolean original = fps.reverseOrder.isValue();
        var search = menu.getSearchComponent();
        String previousText = search.getText();
        boolean wasTyping = SearchComponent.typing;
        var previousCategory = menu.getCategory();
        var previousSearchCategory = search.getPreviousCategory();
        var text = new AtomicReference<String>();
        var reads = new AtomicInteger();
        var clipboard = new ModuleClipboard(() -> {
            reads.incrementAndGet();
            return text.get();
        }, text::set);
        int modifiers = GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER;
        var paste = new KeyInput(GLFW.GLFW_KEY_V, 0, modifiers);
        try {
            clipboard.copy(fps);
            check(text.get() != null, "FPS module settings copied to isolated clipboard");
            fps.reverseOrder.setValue(!original);
            SearchComponent.typing = false;
            menu.setCategory(ModuleCategory.UTILITIES);
            menu.routeClipboard(paste, clipboard);
            check(reads.get() == 1 && fps.reverseOrder.isValue() != original,
                    "hidden HUD cards cannot consume a paste from Utilities");
            menu.setCategory(ModuleCategory.ALL);
            check(menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_F, 0, modifiers)) && SearchComponent.typing,
                    "keyboard search takes input focus");
            menu.routeClipboard(paste, clipboard);
            check(reads.get() == 2 && !search.getText().isEmpty() && text.get().startsWith(search.getText())
                            && fps.reverseOrder.isValue() != original,
                    "pasting a module while typing only inserts search text");
            SearchComponent.typing = false;
            search.setText("");
            menu.setCategory(ModuleCategory.HUD);
            menu.openModuleDetail(CpsHud.getInstance());
            menu.routeClipboard(paste, clipboard);
            check(reads.get() == 3 && fps.reverseOrder.isValue() != original,
                    "open CPS details block a paste for another visible HUD card");
            menu.closeModuleDetail();
            menu.routeClipboard(paste, clipboard);
            check(reads.get() == 4 && fps.reverseOrder.isValue() == original,
                    "active HUD card applies one paste after category and focus changes");
        } finally {
            menu.closeModuleDetail();
            fps.reverseOrder.setValue(original);
            search.setText(previousText);
            search.setPreviousCategory(previousSearchCategory);
            SearchComponent.typing = wasTyping;
            menu.setCategory(previousCategory);
        }
    }

    private static void verifyPreparation() {
        check(StartupPreloader.isComplete(), "preloading finishes before the main menu is released");
        check(StartupPreloader.generation() == 1, "preparation has run once for this process");
        check(StartupPreloader.failures() == 0, "all preparation stages succeeded");
        check(StartupPreloader.timings().keySet().containsAll(Set.of("Font Loading", "Icon Loading",
                "Module Loading", "Panorama Loading", "GUI Loading", "Cache Finalizing")), "real preparation phases ran");
        check(StartupPreloader.warmedCategories().containsAll(Set.of(ModuleCategory.ALL, ModuleCategory.HUD,
                ModuleCategory.UTILITIES, ModuleCategory.OTHER)), "all four categories rendered before first open");
    }

    private record PanoramaState(Identifier id, AbstractTexture texture, GpuTexture gpu) { }

    private static void verifyWorldReloads(ClientGameTestContext context, String panoramaId) {
        var cache = ClientAssetCache.get();
        boolean customLoading = MenuUiSettings.isCustomLoadingScreenEnabled();
        Path pack;
        try {
            pack = context.computeOnClient(client -> Files.createTempDirectory(
                    client.getResourcePackDir(), "phaze-reload-regression-"));
        } catch (IOException error) { throw new AssertionError("Cannot create resource-pack fixture", error); }
        String packId = "file/" + pack.getFileName();
        try (var world = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Phaze In-World Resource Reload");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setDifficulty(Difficulty.PEACEFUL);
        }).create()) {
            context.waitFor(client -> client.world != null && client.player != null);
            context.waitTicks(20);
            Object originalWorld = context.computeOnClient(client -> client.world);
            var timings = StartupPreloader.timings();
            var categories = StartupPreloader.warmedCategories();
            int generation = StartupPreloader.generation();
            long reads = cache.hits() + cache.misses(), writes = cache.writes();
            Map<String, String> files = cachedFiles();
            List<PanoramaState> textures = context.computeOnClient(client -> panoramaTextures(panoramaId));
            context.runOnClient(client -> {
                var version = SharedConstants.getGameVersion().packVersion(ResourceType.CLIENT_RESOURCES);
                String format = "[" + version.major() + "," + version.minor() + "]";
                Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":" + version.major()
                        + ",\"min_format\":" + format + ",\"max_format\":" + format
                        + ",\"description\":\"Phaze in-world reload regression\"}}");
                Path marker = pack.resolve("assets/phaze/reload-regression.txt");
                Files.createDirectories(marker.getParent());
                Files.writeString(marker, "resource-pack-active");
                Path stone = pack.resolve("assets/minecraft/textures/block/stone.png");
                Files.createDirectories(stone.getParent());
                try (NativeImage image = new NativeImage(16, 16, false)) {
                    for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setColorArgb(x, y, 0xFF448866);
                    image.writeTo(stone);
                }
                client.getResourcePackManager().scanPacks();
            });
            for (int pass = 0; pass < 3; pass++) {
                int reloadPass = pass;
                AtomicBoolean sawOverlay = new AtomicBoolean();
                CompletableFuture<Void> reloaded = context.computeOnClient(client -> {
                    MenuUiSettings.syncCustomLoadingScreenEnabled(reloadPass != 1);
                    if (reloadPass == 0) client.getResourcePackManager().enable(packId);
                    if (reloadPass == 1) client.getResourcePackManager().disable(packId);
                    return client.reloadResources();
                });
                context.waitFor(client -> {
                    if (client.getOverlay() instanceof SplashOverlay overlay) {
                        sawOverlay.set(true);
                        check(!(Boolean) field(overlay, "phaze$startupOverlay"), "in-world reload uses ordinary loading artwork");
                    }
                    return reloaded.isDone() && client.getOverlay() == null;
                });
                reloaded.join();
                if (Boolean.getBoolean("phaze.startupCache.dashCompat")) context.waitFor(client -> dashCacheSaved());
                context.waitTicks(10);
                context.runOnClient(client -> {
                    check(sawOverlay.get(), "in-world reload displayed its ordinary overlay");
                    check(client.world == originalWorld && client.player != null, "world survives resource reload " + reloadPass);
                    check(StartupPreloader.generation() == generation && StartupPreloader.isComplete(),
                            "in-world reload does not restart the startup queue");
                    check(StartupPreloader.timings().equals(timings) && StartupPreloader.warmedCategories().equals(categories),
                            "in-world reload does not rerender startup categories or panorama tasks");
                    check(cache.hits() + cache.misses() == reads && cache.writes() == writes,
                            "in-world reload does not read or rewrite the startup asset cache");
                    check(cachedFiles().equals(files), "in-world reload leaves cached files and timestamps unchanged");
                    check(client.getResourceManager().getResource(Identifier.of("phaze", "reload-regression.txt")).isPresent()
                                    == (reloadPass == 0), "resource-pack changes reach the active resource manager");
                    for (PanoramaState state : textures) {
                        check(client.getTextureManager().getTexture(state.id()) == state.texture()
                                        && state.texture().getGlTexture() == state.gpu() && !state.gpu().isClosed(),
                                "external panorama GPU texture is retained: " + state.id());
                    }
                    check(glGetError() == GL_NO_ERROR, "in-world resource reload leaves no GL errors");
                    MenuScreen.INSTANCE.openGui();
                });
                context.waitFor(client -> MenuScreen.INSTANCE.getAnimation().isDone());
                context.runOnClient(client -> {
                    var draw = ClientGpu.gameContext(client);
                    GuiBatch.use(draw);
                    for (ModuleCategory category : new ModuleCategory[]{ModuleCategory.ALL, ModuleCategory.HUD,
                            ModuleCategory.UTILITIES, ModuleCategory.OTHER}) {
                        MenuScreen.INSTANCE.setCategory(category);
                        MenuScreen.INSTANCE.render(draw, -10000, -10000, 0);
                        GuiBatch.flush();
                    }
                    glFinish();
                    check(glGetError() == GL_NO_ERROR, "all GUI categories remain renderable after pack reload");
                    client.setScreen(null);
                });
            }
            context.takeScreenshot("startup-once-after-world-resource-reloads");
        } catch (Exception error) {
            throw new AssertionError("In-world resource reload regression failed", error);
        } finally {
            context.runOnClient(client -> {
                MenuUiSettings.syncCustomLoadingScreenEnabled(customLoading);
                client.getResourcePackManager().disable(packId);
            });
            try (var paths = Files.walk(pack)) {
                for (Path file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            } catch (IOException error) { throw new AssertionError("Cannot remove resource-pack fixture", error); }
        }
    }

    private static List<PanoramaState> panoramaTextures(String panoramaId) {
        var panorama = (CustomPanoramaDescriptor) MenuPanoramaRegistry.findById(panoramaId);
        var preview = (AbstractTexture) field(panorama.textures, "preview");
        var cube = (AbstractTexture) field(panorama.textures, "cube");
        check(preview != null && cube != null, "fixture preview and native cubemap are prepared before resource reloads");
        return List.of(new PanoramaState(panorama.previewTexture(), preview, preview.getGlTexture()),
                new PanoramaState(panorama.textures.cubeBase, cube, cube.getGlTexture()));
    }

    private static Map<String, String> cachedFiles() {
        Path directory = ClientAssetCache.get().directory();
        Map<String, String> result = new LinkedHashMap<>();
        try (var paths = Files.walk(directory)) {
            for (Path file : paths.filter(Files::isRegularFile).sorted().toList()) {
                result.put(directory.relativize(file).toString(),
                        StartupCache.hash(Files.readAllBytes(file)) + ":" + Files.getLastModifiedTime(file).toMillis());
            }
        } catch (IOException error) { throw new AssertionError(error); }
        return result;
    }

    private static Object field(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static Path createPanoramaFixture() {
        MenuPanoramaRegistry.ensureDirectoryExists();
        try {
            Path png = Files.createTempFile(MenuPanoramaRegistry.getPanoramasDirectory(), "startup-face-", ".png");
            try (NativeImage image = new NativeImage(16, 16, true)) {
                for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setColorArgb(x, y, 0xFF4F9D76);
                image.writeTo(png);
                byte[] pixels = Files.readAllBytes(png);
                Path archive = Files.createTempFile(MenuPanoramaRegistry.getPanoramasDirectory(), "startup-check-", ".zip");
                try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive))) {
                    for (int face = 0; face < 6; face++) {
                        output.putNextEntry(new ZipEntry("panorama_" + face + ".png"));
                        output.write(pixels);
                        output.closeEntry();
                    }
                }
                return archive;
            } finally { Files.deleteIfExists(png); }
        } catch (IOException error) { throw new AssertionError(error); }
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
        checks++;
    }

    private static boolean dashCacheSaved() {
        try {
            Object cache = Class.forName("dev.notalpha.dashloader.client.DashLoaderClient").getField("CACHE").get(null);
            var directory = (Path) cache.getClass().getMethod("getDir").invoke(cache);
            Object status = cache.getClass().getMethod("getStatus").invoke(cache);
            return status.toString().equals("IDLE") && Files.isRegularFile(directory.resolve("metadata.bin"));
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
}
