package vorga.phazeclient.implement.menu.loading;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.cache.ClientAssetCache;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.implement.menu.MenuPanoramaRegistry;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;

import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Render-thread preparation, completed while the resource-loading overlay still owns the screen. */
public final class StartupPreloader {
    private record Task(String label, Consumer<DrawContext> action) { }
    private static final ArrayDeque<Task> tasks = new ArrayDeque<>();
    private static final Map<String, Long> timings = new LinkedHashMap<>();
    private static final Set<ModuleCategory> warmedCategories = EnumSet.noneOf(ModuleCategory.class);
    private static boolean started;
    private static boolean complete;
    private static int finished;
    private static int total;
    private static int generation;
    private static int failures;
    private static Task pending;
    private static String status = "Starting Phaze Client";

    private StartupPreloader() { }

    public static void invalidate() {
        tasks.clear();
        timings.clear();
        warmedCategories.clear();
        started = false;
        complete = false;
        finished = total = 0;
        failures = 0;
        pending = null;
        status = "Starting Phaze Client";
        generation++;
    }

    private static void add(String label, Runnable action) {
        add(label, ignored -> action.run());
    }

    private static void add(String label, Consumer<DrawContext> action) {
        tasks.addLast(new Task(label, action));
        total++;
    }

    public static boolean advance(MinecraftClient client, DrawContext context) {
        if (complete) return true;
        if (!started) {
            started = true;
            add("Font Loading", () -> {
                MsdfFonts.medium();
                MsdfFonts.bold();
                MsdfFonts.hud();
            });
            add("Icon Loading", UiMsdfIconAtlas::warmup);
            add("Module Loading", MenuScreen::preload);
            add("Panorama Loading", () -> {
                // Decode faces in parallel, then upload each local cubemap on the render thread.
                var panoramaTasks = MenuPanoramaRegistry.startupTextureTasks();
                for (int index = panoramaTasks.size() - 1; index >= 0; index--) {
                    Runnable panoramaTask = panoramaTasks.get(index);
                    tasks.addFirst(new Task("Panorama Loading", ignored -> panoramaTask.run()));
                    total++;
                }
            });
            add("GUI Loading", draw -> MenuScreen.INSTANCE.init(
                    draw.getScaledWindowWidth(), draw.getScaledWindowHeight()));
            for (ModuleCategory category : ModuleCategory.values()) {
                if (category == ModuleCategory.ALL || category == ModuleCategory.HUD
                        || category == ModuleCategory.UTILITIES || category == ModuleCategory.OTHER) {
                    add("GUI Loading", draw -> MenuScreen.INSTANCE.prewarmCategory(draw, category));
                    add("GUI Loading", draw -> {
                        MenuScreen.INSTANCE.prewarmCategory(draw, category);
                        warmedCategories.add(category);
                    });
                }
            }
            add("Cache Finalizing", () -> ClientAssetCache.get().trim());
        }
        if (pending == null && !tasks.isEmpty()) {
            pending = tasks.pollFirst();
            status = pending.label();
            return false; // Show the real phase before performing its work on the next frame.
        }
        long frameDeadline = System.nanoTime() + 4_000_000L;
        Task task;
        do {
            task = pending;
            if (task == null) {
                complete = true;
                status = "Ready";
                var cache = ClientAssetCache.get();
                System.out.println("[Phaze] startup preparation " + timings + " ns; cache hits=" + cache.hits()
                        + ", misses=" + cache.misses() + ", writes=" + cache.writes());
                return true;
            }
            status = task.label();
            long begin = System.nanoTime();
            try {
                task.action().accept(context);
            } catch (RuntimeException error) {
                failures++;
                // An optional warmup failure must leave the normal lazy-loading path available.
                System.err.println("[Phaze] startup " + status + " deferred to normal loading: " + error);
            } finally {
                timings.merge(status, System.nanoTime() - begin, Long::sum);
                finished++;
                pending = tasks.pollFirst();
                if (pending != null) status = pending.label();
            }
            // Cheap tasks in the same phase share a frame. A single operation may exceed 4 ms.
        } while (pending != null && pending.label().equals(task.label()) && System.nanoTime() < frameDeadline);
        return false;
    }

    public static boolean isComplete() { return complete; }
    public static String status() { return status; }
    public static float progress() { return complete ? 1.0F : total == 0 ? 0.0F : finished / (float) total; }
    public static int generation() { return generation; }
    public static int failures() { return failures; }
    public static Map<String, Long> timings() { return Map.copyOf(timings); }
    public static Set<ModuleCategory> warmedCategories() { return Set.copyOf(warmedCategories); }
}
