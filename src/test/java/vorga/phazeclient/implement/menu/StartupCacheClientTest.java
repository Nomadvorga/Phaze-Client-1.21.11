package vorga.phazeclient.implement.menu;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.SplashOverlay;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.resource.ResourceReload;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.cache.ClientAssetCache;
import vorga.phazeclient.api.system.cache.StartupCache;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.implement.menu.loading.StartupPreloader;
import vorga.phazeclient.testsupport.ClientGpu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.lwjgl.opengl.GL11C.*;

/** Run in an isolated game-test directory; the panorama fixture is created and removed by this test. */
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
                // The ordinary regression task deliberately reuses its isolated game folder.
                // Accept either a complete cold load or validated warm/partial-cache reuse;
                // the explicit property above keeps both strict launch modes available.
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
        });
        context.takeScreenshot("startup-prewarmed-first-gui");
        context.runOnClient(client -> {
            client.setScreen(saved);
            MenuScreen.INSTANCE.openGui();
            check(MenuScreen.INSTANCE.getAnimation().getOutputFloat() < 0.25F, "reopening starts a fresh animation too");
            client.setScreen(saved);
        });

        if (Boolean.getBoolean("phaze.startupCache.dashCompat")) {
            context.waitFor(client -> dashCacheSaved());
            check(dashCacheSaved(), "DashLoader's vanilla completion hook finishes saving its metadata");
            System.out.println("Startup/DashLoader compatibility checks passed: " + checks);
            return;
        }

        Path fixture = context.computeOnClient(client -> createPanoramaFixture());
        String panoramaId = "custom:" + fixture.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        try {
            context.runOnClient(client -> MenuPanoramaRegistry.reload());
            // The first synthetic reload discovers and prepares this new local panorama.
            // Both settings use the real 1.21.11 tick() completion path.
            for (boolean custom : new boolean[]{true, false}) {
                AtomicInteger callbacks = new AtomicInteger();
                int generation = StartupPreloader.generation();
                context.runOnClient(client -> {
                    MenuUiSettings.syncCustomLoadingScreenEnabled(custom);
                    StartupPreloader.invalidate();
                    check(!StartupPreloader.isComplete() && StartupPreloader.generation() == generation + 1,
                            "resource changes invalidate in-memory preparation");
                    ResourceReload complete = new ResourceReload() {
                        public CompletableFuture<?> whenComplete() { return CompletableFuture.completedFuture(null); }
                        public float getProgress() { return 1; }
                        public boolean isComplete() { return true; }
                        public void throwException() { }
                    };
                    client.setOverlay(new SplashOverlay(client, complete, failure -> {
                        check(failure.isEmpty(), "preparation reload succeeds");
                        check(StartupPreloader.isComplete(), "vanilla completion waits for startup preparation");
                        callbacks.incrementAndGet();
                    }, false));
                    client.getOverlay().tick();
                    check(callbacks.get() == 0, "tick cannot release an unprepared reload");
                });
                context.waitFor(client -> client.getOverlay() == null);
                context.runOnClient(client -> {
                    verifyPreparation();
                    check(callbacks.get() == 1, "exactly one vanilla completion callback with custom loading " + custom);
                    var panorama = MenuPanoramaRegistry.findById(panoramaId);
                    check(panorama.isCustom() && panorama.hasPreviewTexture(), "local panorama preview is ready");
                    try {
                        var field = panorama.getClass().getDeclaredField("facesLoaded");
                        field.setAccessible(true);
                        check(field.getBoolean(panorama), "six panorama faces uploaded before GUI release");
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                    client.setScreen(saved);
                });
            }
        } finally {
            context.runOnClient(client -> {
                MenuUiSettings.syncCustomLoadingScreenEnabled(customLoading);
                client.setOverlay(null);
                client.setScreen(saved);
                MenuPanoramaRegistry.deleteCustomPanorama(panoramaId);
            });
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

    private static void verifyPreparation() {
        check(StartupPreloader.isComplete(), "preloading finishes before the main menu is released");
        check(StartupPreloader.failures() == 0, "all preparation stages succeeded");
        check(StartupPreloader.timings().keySet().containsAll(Set.of("Font Loading", "Icon Loading",
                "Module Loading", "Panorama Loading", "GUI Loading", "Cache Finalizing")), "real preparation phases ran");
        check(StartupPreloader.warmedCategories().containsAll(Set.of(ModuleCategory.ALL, ModuleCategory.HUD,
                ModuleCategory.UTILITIES, ModuleCategory.OTHER)), "all four categories rendered before first open");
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
