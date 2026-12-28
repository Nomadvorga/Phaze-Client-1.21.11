package vorga.phazeclient.implement.cosmetics;

import com.google.gson.GsonBuilder;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.option.InactivityFpsLimit;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.EntityPose;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.world.Difficulty;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11C;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.FrameRepaint;
import vorga.phazeclient.api.system.shape.batched.GuiDrawStats;
import vorga.phazeclient.benchmark.world.WorldRenderFrameSampler;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.menu.MenuScreen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import vorga.phazeclient.implement.menu.MenuUiSettings;
import vorga.phazeclient.implement.menu.components.implement.category.CategoryComponent;
import net.minecraft.client.gui.Click;
import net.minecraft.client.input.MouseInput;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticsViewComponent;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public final class CosmeticsPreviewCacheClientTest implements FabricClientGameTest {
    public static volatile WorldRenderFrameSampler sampler;
    public static int specialPreparations;
    private static long testMenuTime = Long.MIN_VALUE;

    public static long menuTime() {
        return testMenuTime == Long.MIN_VALUE ? System.nanoTime() : testMenuTime;
    }

    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        var world = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Phaze cosmetics preview cache checks");
            creator.setSeed("47450620261202");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setDifficulty(Difficulty.PEACEFUL);
        }).create();
        CosmeticsState cosmetics = CosmeticsState.getInstance();
        try {
            world.getClientWorld().waitForChunksRender();
            if (Boolean.getBoolean("phaze.cosmetics.benchmark")) {
                benchmark(context);
                return;
            }
            context.runOnClient(client -> {
                CosmeticCatalogClientComparison.verifyLighting(client.runDirectory.toPath());
                MenuScreen.INSTANCE.openGui();
                MenuScreen.INSTANCE.animation.setDirectionAndFinish(Direction.FORWARDS);
                MenuScreen.INSTANCE.openCosmeticsView();
                require(cosmetics.isAvailable(CosmeticsState.DEFAULT_WING), "Missing bundled wing fixture");
                set(get(view(), "ui"), "previewSelection", CosmeticsState.DEFAULT_WING);
            });
            context.waitFor(client -> {
                CosmeticPreviewFrame frame = frame(view());
                return frame != null && frame.rasters() > 0;
            });
            // Player selection does not scroll the localized catalog. Check a visible card
            // while still exercising the default wings on the player and the full catalog.
            String firstCard = context.computeOnClient(client -> {
                var items = catalogItems(view());
                require(!items.isEmpty(), "Missing cosmetic catalog");
                String id = (String) get(items.getFirst(), "id");
                require(cosmetics.isAvailable(id), "Missing first catalog fixture: " + id);
                return id;
            });
            // Uploading the first card does not finish asynchronous loading of the rest.
            var queue = (CosmeticPrewarmQueue<?, ?>) get(null, CosmeticsRenderer.class, "PREWARMED");
            context.waitFor(client -> {
                synchronized (queue) {
                    return ((Map<?, ?>) get(queue, "pending")).isEmpty()
                            && CosmeticGuiElementRenderer.hasCachedThumbnail(firstCard);
                }
            });
            context.waitTicks(40);
            context.runOnClient(client -> {
                CosmeticsViewComponent view = view();
                require(CosmeticGuiElementRenderer.hasCachedThumbnail(firstCard),
                        "Visible catalog thumbnail lost after warmup: " + firstCard);
                int rendererCount = (int) get(null, CosmeticGuiElementRenderer.class, "rendererCount");
                Map<?, ?> thumbnails = (Map<?, ?>) get(null, CosmeticGuiElementRenderer.class, "thumbnails");
                Map<?, ?> retained = new LinkedHashMap<>(thumbnails);
                var pooled = new CosmeticGuiElementRenderer(client.getBufferBuilders().getEntityVertexConsumers());
                pooled.close();
                pooled.close();
                require((int) get(null, CosmeticGuiElementRenderer.class, "rendererCount") == rendererCount
                                && thumbnails.equals(retained)
                                && CosmeticGuiElementRenderer.hasCachedThumbnail(firstCard),
                        "Closing a temporary Fabric renderer discarded shared catalog thumbnails");
                waitForFrozenCatalog(client);
                CosmeticPreviewFrame frame = frame(view);
                require(frame != null, "Missing native preview session");
                long captures = frame.revision(), rasters = frame.rasters(), composites = frame.composites();
                int preparations = specialPreparations;
                long catalogRasters = (long) get(null, CosmeticGuiElementRenderer.class, "rasterCount");
                checkMenuReplay(client);
                require(frame.revision() == captures && frame.rasters() == rasters,
                        "Idle menu replay captured/rasterised the unchanged entity");
                require(frame.composites() - composites == 259, "Preview was lost or duplicated between menu layers");
                require((long) get(null, CosmeticGuiElementRenderer.class, "rasterCount") == catalogRasters,
                        "Frozen catalog cards repeated their 3D raster, before=" + catalogRasters
                                + ", after=" + get(null, CosmeticGuiElementRenderer.class, "rasterCount"));

                float yaw = (float) get(get(view, "ui"), "previewYaw");
                set(get(view, "ui"), "previewYaw", yaw + 31);
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame.revision() > captures && frame.rasters() > rasters, "Rotation did not invalidate immediately");
                set(get(view, "ui"), "previewYaw", yaw);
                require(specialPreparations == preparations, "Rotation repeated vanilla GUI entity preparation");
                Object cache = get(get(null, CosmeticPlayerPreviewRenderer.class, "active"), "cache");
                int rasterWidth = (int) get(cache, "width"), rasterHeight = (int) get(cache, "height");
                require(rasterWidth <= 768 && rasterHeight <= 768,
                        "Preview target exceeded its resolution budget");
                var rasterKey = (CosmeticPlayerPreviewRenderer.RasterKey) get(cache, "renderedKey");
                int physicalWidth = rasterKey.viewportWidth() * client.getWindow().getScaleFactor();
                int physicalHeight = rasterKey.viewportHeight() * client.getWindow().getScaleFactor();
                require(Math.max(rasterWidth, rasterHeight) >= Math.min(768, Math.max(physicalWidth, physicalHeight)),
                        "Player preview is still magnifying a low-resolution target");

                ItemStack hand = client.player.getMainHandStack().copy();
                EntityPose pose = client.player.getPose();
                Arm arm = client.player.getMainArm();
                try {
                    long before = frame.revision();
                    client.player.setStackInHand(Hand.MAIN_HAND, new ItemStack(Items.STONE));
                    client.gameRenderer.render(RenderTickCounter.ZERO, true);
                    require(frame.revision() > before, "Equipment did not invalidate");
                    before = frame.revision();
                    client.player.setMainArm(arm == Arm.LEFT ? Arm.RIGHT : Arm.LEFT);
                    client.gameRenderer.render(RenderTickCounter.ZERO, true);
                    require(frame.revision() > before, "Player appearance did not invalidate");
                    before = frame.revision();
                    client.player.setPose(EntityPose.CROUCHING);
                    client.gameRenderer.render(RenderTickCounter.ZERO, true);
                    require(frame.revision() > before && client.player.getPose() == EntityPose.CROUCHING,
                            "Pose did not invalidate or preview changed the actual player's pose");
                } finally {
                    client.player.setStackInHand(Hand.MAIN_HAND, hand);
                    client.player.setPose(pose);
                    client.player.setMainArm(arm);
                }
                long beforeReload = frame.revision();
                require(specialPreparations == preparations, "Appearance changes repeated vanilla GUI entity preparation");
                CosmeticPreviewResources.invalidate();
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame.revision() > beforeReload, "Resource generation did not invalidate");

                MenuScreen.INSTANCE.closeCosmeticsView();
                require(!frame.isOpen() && frame(view) == null, "Page close retained its CPU session");
                require(get(null, CosmeticPlayerPreviewRenderer.class, "active") == null,
                        "Page close retained the native target/projection owner");
                verifyCategoryClicks(client);
                MenuScreen.INSTANCE.openCosmeticsView();
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame(view) != null && frame(view) != frame, "Page reopen reused a closed owner");
                verifySearch();
                System.out.println("Cosmetics preview client checks passed: 259 quads, 0 player captures, 0 rasters; immediate invalidation and close/reopen");
            });
            System.out.println("Cosmetics preview cache screenshot: " + context.takeScreenshot("cosmetics-preview-cache"));
            long[] animationBefore = context.computeOnClient(client -> new long[]{frame(view()).revision(), frame(view()).rasters()});
            context.waitTicks(4);
            context.runOnClient(client -> require(frame(view()).revision() > animationBefore[0]
                            && frame(view()).rasters() > animationBefore[1],
                    "Advancing game ticks did not animate the retained player preview"));
            long[] beforeWingChange = new long[2];
            context.runOnClient(client -> {
                require(cosmetics.isAvailable("angel_wings"), "Missing bundled Angel Wings fixture");
                CosmeticPreviewFrame frame = frame(view());
                beforeWingChange[0] = frame.revision();
                beforeWingChange[1] = frame.rasters();
                set(get(view(), "ui"), "previewSelection", "angel_wings");
            });
            context.waitFor(client -> frame(view()).revision() > beforeWingChange[0]
                    && frame(view()).rasters() > beforeWingChange[1]);
            context.waitTicks(20);
            System.out.println("Angel Wings preview screenshot: " + context.takeScreenshot("cosmetics-angel-wings"));
            context.getInput().resizeWindow(1920, 1080);
            context.runOnClient(client -> client.options.getGuiScale().setValue(2));
            context.waitTicks(10);
            System.out.println("1080p preview screenshot: " + context.takeScreenshot("cosmetics-preview-1080p"));
            CosmeticItemIconClientComparison.verify(context);
            CosmeticCatalogClientComparison.verify(context);
        } finally {
            context.runOnClient(client -> {
                MenuScreen.INSTANCE.closeCosmeticsView();
                client.setScreen(null);
            });
            world.close();
        }
    }

    // 128 wall-clock frames could span multiple mandatory 250 ms refreshes on a slower machine.
    // Keep rendering actual frames but advance only the menu cache clock at known intervals.
    private static void checkMenuReplay(net.minecraft.client.MinecraftClient client) {
        long start = System.nanoTime();
        try {
            testMenuTime = start;
            FrameRepaint.invalidate();
            client.gameRenderer.render(RenderTickCounter.ZERO, true);
            int replays = GuiDrawStats.menuReplays, captures = GuiDrawStats.menuCaptures;
            for (int i = 1; i <= 128; i++) {
                testMenuTime = start + i * 1_000_000L;
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
            }
            require(GuiDrawStats.menuReplays - replays == 128 && GuiDrawStats.menuCaptures == captures,
                    "Frozen catalog repainted within 128 ms, replays=" + (GuiDrawStats.menuReplays - replays));
            testMenuTime = start + 249_999_999L;
            client.gameRenderer.render(RenderTickCounter.ZERO, true);
            require(GuiDrawStats.menuReplays - replays == 129, "Menu expired before 250 ms");
            testMenuTime++;
            client.gameRenderer.render(RenderTickCounter.ZERO, true);
            require(GuiDrawStats.menuCaptures - captures == 1, "Menu did not refresh at 250 ms");

            replays = GuiDrawStats.menuReplays;
            captures = GuiDrawStats.menuCaptures;
            for (int i = 1; i <= 128; i++) {
                testMenuTime += 25_000_000L;
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(GuiDrawStats.menuCaptures - captures == i / 10
                                && GuiDrawStats.menuReplays - replays == i - i / 10,
                        "Unexpected repaint at simulated 40 FPS, frame=" + i
                                + ", captures=" + (GuiDrawStats.menuCaptures - captures)
                                + ", replays=" + (GuiDrawStats.menuReplays - replays));
            }
            System.out.println("Cosmetics menu replay passed: 128/128 at 1 ms, 116/128 at 25 ms, 12 idle refreshes");
        } finally {
            testMenuTime = Long.MIN_VALUE;
            FrameRepaint.invalidate();
        }
    }

    private static void waitForFrozenCatalog(net.minecraft.client.MinecraftClient client) {
        // A tick can change more thumbnails than fit into three raster budgets.
        // Keep game time frozen until the pending work actually drains.
        long stableSince = System.nanoTime();
        long deadline = stableSince + 2_000_000_000L;
        long count = (long) get(null, CosmeticGuiElementRenderer.class, "rasterCount");
        int stableFrames = 0;
        do {
            // A cached menu may replay a previous per-card animation phase. Submit the
            // current frozen pose during warmup only, then test normal replay untouched.
            FrameRepaint.invalidate();
            client.gameRenderer.render(RenderTickCounter.ZERO, true);
            long current = (long) get(null, CosmeticGuiElementRenderer.class, "rasterCount");
            if (current != count) {
                count = current;
                stableSince = System.nanoTime();
                stableFrames = 0;
            } else if (++stableFrames >= 8 && System.nanoTime() - stableSince >= 3 * CosmeticCatalogAnimation.BUDGET_NANOS) {
                return;
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Frozen catalog never finished rasterizing, count=" + count);
    }

    private static java.util.List<?> catalogItems(CosmeticsViewComponent view) {
        try {
            var ui = get(view, "ui");
            var catalog = ui.getClass().getDeclaredMethod("items");
            catalog.setAccessible(true);
            return (java.util.List<?>) catalog.invoke(ui);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void verifySearch() {
        MenuScreen menu = MenuScreen.INSTANCE;
        var view = view();
        try {
            var layout = CosmeticsViewComponent.class.getDeclaredMethod("layout");
            layout.setAccessible(true);
            Object search = get(layout.invoke(view), "search");
            Object filter = get(get(view, "ui"), "search");
            double scale = (float) get(menu, "overlayRenderScale");
            double zoom = MenuUiSettings.getInstance().getGuiScale();
            double cx = menu.x + menu.width * .5, cy = menu.y + menu.height * .5;
            double x = (float) get(search, "x") + (float) get(search, "width") * .5;
            double y = (float) get(search, "y") + (float) get(search, "height") * .5;
            var click = new Click(scale * (cx + (x - cx) * zoom), scale * (cy + (y - cy) * zoom), new MouseInput(0, 0));
            menu.mouseClicked(click, false);
            menu.mouseReleased(click);
            require((boolean) get(filter, "focused"), "Click did not focus cosmetics search");
            for (char c : "Крылья".toCharArray()) menu.charTyped(new CharInput(c, 0));
            require("Крылья".equals(get(filter, "query")), "Cyrillic input lost");
            var selectAll = new KeyInput(GLFW.GLFW_KEY_A, 0, GLFW.GLFW_MOD_CONTROL);
            var backspace = new KeyInput(GLFW.GLFW_KEY_BACKSPACE, 0, 0);
            menu.keyPressed(selectAll);
            for (char c : "angel_wingsx".toCharArray()) menu.charTyped(new CharInput(c, 0));
            require(catalogItems(view).isEmpty(), "Invalid query still matched");
            menu.keyPressed(backspace);
            var matches = catalogItems(view);
            require(matches.stream().anyMatch(item -> "angel_wings".equals(get(item, "id")))
                    && "angel_wings".equals(get(filter, "query")), "Backspace did not restore Angel Wings");
            menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            require(!(boolean) get(filter, "focused") && view.isOpen(), "Escape did not release search focus");
            menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_F, 0, GLFW.GLFW_MOD_CONTROL));
            menu.keyPressed(selectAll);
            menu.keyPressed(backspace);
            menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
            require("".equals(get(filter, "query")) && !(boolean) get(filter, "focused"), "Search did not clear");
            System.out.println("Cosmetics search passed: click, Cyrillic, selection, filtering, backspace, Escape, Ctrl+F, Enter");
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void verifyCategoryClicks(net.minecraft.client.MinecraftClient client) {
        MenuScreen menu = MenuScreen.INSTANCE;
        var tabs = (java.util.List<?>) get(get(menu, "categoryContainerComponent"), "categoryComponents");
        require(tabs.size() == 4, "Expected All, HUD, Utilities and Other");
        var left = new MouseInput(0, 0);
        for (int index : new int[]{2, 3, 1, 0}) {
            client.gameRenderer.render(RenderTickCounter.ZERO, true);
            var tab = (CategoryComponent) tabs.get(index);
            double scale = (float) get(menu, "overlayRenderScale");
            double zoom = MenuUiSettings.getInstance().getGuiScale();
            double cx = menu.x + menu.width * .5, cy = menu.y + menu.height * .5;
            double x = scale * (cx + (tab.x + tab.width * .5 - cx) * zoom);
            double y = scale * (cy + (tab.y + tab.height * .5 - cy) * zoom);
            int oldX = menu.x, oldY = menu.y;
            menu.mouseClicked(new Click(x, y, left), false);
            require(!(boolean) get(menu, "menuDragging"), "Tab started menu drag: " + tab.getCategory());
            var moved = new Click(x + 30, y + 15, left);
            menu.mouseDragged(moved, 30, 15);
            menu.mouseReleased(moved);
            require(menu.category == tab.getCategory() && menu.x == oldX && menu.y == oldY,
                    "Failed to select tab without moving menu: " + tab.getCategory());
        }
        System.out.println("Category clicks passed: Utilities, Other, HUD, All; no menu drag");
    }

    private static void benchmark(ClientGameTestContext context) {
        context.getInput().resizeWindow(1920, 1080);
        context.runOnClient(client -> {
            client.options.pauseOnLostFocus = false;
            client.options.getEnableVsync().setValue(false);
            client.options.getMaxFps().setValue(260);
            client.options.getViewDistance().setValue(2);
            client.options.getGuiScale().setValue(2);
            client.options.getInactivityFpsLimit().setValue(InactivityFpsLimit.MINIMIZED);
            client.getToastManager().clear();
        });
        context.getInput().setCursorPos(8, 8);
        var results = new ArrayList<Map<String, Object>>();
        try (Recording recording = new Recording(Configuration.getConfiguration("profile"))) {
            recording.start();
            for (String scene : new String[]{"mods", "cosmetics-static", "cosmetics-animated", "mods", "cosmetics-animated"}) {
                context.runOnClient(client -> {
                    client.getInactivityFpsLimiter().onInput();
                    GLFW.glfwFocusWindow(client.getWindow().getHandle());
                    MenuScreen.INSTANCE.openGui();
                    MenuScreen.INSTANCE.animation.setDirectionAndFinish(Direction.FORWARDS);
                    MenuScreen.INSTANCE.closeCosmeticsView();
                    if (!scene.equals("mods")) {
                        MenuScreen.INSTANCE.openCosmeticsView();
                        set(get(view(), "ui"), "previewSelection", CosmeticsState.DEFAULT_WING);
                    }
                });
                WorldRenderFrameSampler sample = new WorldRenderFrameSampler(3, 6, .1, 200_000);
                context.runOnClient(client -> {
                    GuiDrawStats.reset();
                    specialPreparations = 0;
                    sampler = sample;
                });
                long sceneStarted = System.nanoTime();
                context.waitFor(client -> sample.complete(), 4000);
                Map<String, Object> result = context.computeOnClient(client -> {
                    sampler = null;
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("scene", scene);
                    row.put("statistics", WorldRenderFrameSampler.statistics(sample.rawNanos()));
                    row.put("rawFrameIntervalsNanos", sample.rawNanos());
                    row.put("menuCapturesIncludingWarmup", GuiDrawStats.menuCaptures);
                    row.put("menuReplaysIncludingWarmup", GuiDrawStats.menuReplays);
                    row.put("previewGuiPreparationsIncludingWarmup", specialPreparations);
                    var frame = frame(view());
                    row.put("previewCapturesIncludingWarmup", frame == null ? 0 : frame.revision());
                    row.put("previewRastersIncludingWarmup", frame == null ? 0 : frame.rasters());
                    row.put("previewCompositesIncludingWarmup", frame == null ? 0 : frame.composites());
                    Object renderer = get(null, CosmeticPlayerPreviewRenderer.class, "active");
                    if (renderer != null) {
                        Object cache = get(renderer, "cache");
                        row.put("previewRasterWidth", get(cache, "width"));
                        row.put("previewRasterHeight", get(cache, "height"));
                    }
                    row.put("blurRadius", Theme.getInstance().blurRadius.getValue());
                    row.put("gpu", GL11C.glGetString(GL11C.GL_RENDERER));
                    row.put("focused", client.isWindowFocused());
                    row.put("fpsLimitReason", client.getInactivityFpsLimiter().getLimitReason().name());
                    row.put("elapsedSecondsIncludingWarmup", (System.nanoTime() - sceneStarted) / 1e9);
                    return row;
                });
                results.add(result);
                System.out.println("COSMETICS_NORMAL_LOOP " + scene + " " + result.get("statistics")
                        + " captures=" + result.get("menuCapturesIncludingWarmup")
                        + " replays=" + result.get("menuReplaysIncludingWarmup")
                        + " rasters=" + result.get("previewRastersIncludingWarmup"));
            }
            recording.stop();
            var directory = context.computeOnClient(client -> client.runDirectory.toPath());
            recording.dump(directory.resolve("cosmetics-performance.jfr"));
            Files.writeString(directory.resolve("cosmetics-performance.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(Map.of(
                            "measurement", "normal client render HEAD intervals; Fabric GameTest synchronization included",
                            "results", results)));
        } catch (Exception failure) {
            throw new AssertionError("Cosmetics benchmark failed", failure);
        } finally {
            sampler = null;
        }
    }

    private static CosmeticsViewComponent view() {
        return (CosmeticsViewComponent) get(MenuScreen.INSTANCE, "cosmeticsView");
    }
    private static CosmeticPreviewFrame frame(CosmeticsViewComponent view) {
        return (CosmeticPreviewFrame) get(get(get(view, "loadout"), "playerPreview"), "previewFrame");
    }
    private static Object get(Object target, String name) { return get(target, target.getClass(), name); }
    private static Object get(Object target, Class<?> type, String name) {
        try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(target); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void set(Object target, String name, Object value) {
        try { Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
