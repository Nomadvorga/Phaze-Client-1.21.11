package vorga.phazeclient.implement.features.modules.hud;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.overlay.HudOptimizer;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkData.Report;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;
import vorga.phazeclient.testsupport.HudFrameExercise;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static vorga.phazeclient.testsupport.HudEffectsBenchmarkData.check;

/** Independent of the historical immutable 18-profile input suite. Only runs inside its sandbox. */
final class HudEngineScenes {
    private static final Set<String> SINGLE = Set.of("off", "full", "chat", "colors", "small", "large", "turn", "open");
    private static final List<String> EFFECTS = List.of("text", "background", "blur", "rounded", "both");
    private static final Map<String, Float> SCALES = Map.of("05", .5f, "1", 1f, "3", 3f);
    private record Scene(String effect, float scale, boolean chat, int radius, int rounding,
                         Class<? extends RectHudModule> only) {
        Scene(String effect, float scale, boolean chat, int radius, int rounding) {
            this(effect, scale, chat, radius, rounding, null);
        }
        boolean off() { return effect.equals("off"); }
        boolean background() { return !off() && !effect.equals("text"); }
        boolean border() { return only == null && background(); }
        boolean fpsOnly() { return only == FpsHud.class && radius == 0; }
        int configuredHz() { return only == null ? 120 : 30; }
        int expectedHz() { return off() ? 0 : fpsOnly() ? 30 : 120; }
        int expectedBlurHz() { return only == null || radius > 0 ? 120 : 0; }

        HudEffectsBenchmarkProbe probe(long warmup, long sample, int capacity, boolean diagnostics) {
            var cadence = new HudEffectsBenchmarkProbe.Cadence(configuredHz(), configuredHz(), expectedHz(), expectedBlurHz());
            return new HudEffectsBenchmarkProbe(warmup, sample, capacity, diagnostics, cadence, chat, fpsOnly());
        }
    }

    static List<String> parse(String raw) {
        var names = new ArrayList<String>();
        for (String token : raw.split(",", -1)) {
            if (token.equals("matrix") || token.equals("editor-matrix")) {
                String prefix = token.equals("matrix") ? "" : "chat-";
                names.add(prefix + "off");
                for (String scale : List.of("05", "1", "3"))
                    for (String effect : EFFECTS) names.add(prefix + effect + "_x" + scale);
                names.add(prefix + "off");
            } else {
                scene(token);
                names.add(token);
            }
        }
        return List.copyOf(names);
    }

    private static Scene scene(String name) {
        Class<? extends RectHudModule> only = switch (name) {
            case "fps_only", "slow_blur" -> FpsHud.class;
            case "map_only" -> MinimapHud.class;
            case "doll_only" -> PaperDoll.class;
            case "speed_only" -> MovementSpeedHud.class;
            default -> null;
        };
        if (only != null) {
            boolean blur = name.equals("slow_blur");
            return new Scene(blur ? "blur" : "text", 1, false, blur ? 12 : 0, 0, only);
        }
        if (name.equals("off") || name.equals("chat-off") || name.equals("open-off")) return new Scene("off", 1, name.startsWith("chat"), 0, 0);
        if (SINGLE.contains(name)) return new Scene("both", name.equals("large") ? 3 : 1,
                name.equals("chat"), name.equals("small") ? 2 : 12, 5);
        boolean chat = name.startsWith("chat-");
        String[] parts = (chat ? name.substring(5) : name).split("_x", -1);
        check(parts.length == 2 && EFFECTS.contains(parts[0]) && SCALES.containsKey(parts[1]), "Unknown engine scene " + name);
        String effect = parts[0];
        return new Scene(effect, SCALES.get(parts[1]), chat,
                effect.equals("blur") || effect.equals("both") ? 12 : 0,
                effect.equals("rounded") || effect.equals("both") ? 5 : 0);
    }

    static void run(ClientGameTestContext context, Report report, String scenes, long warmup, long sample,
                    long diagnostics, int capacity) throws IOException {
        for (String scene : parse(scenes)) {
            Scene spec = scene(scene);
            boolean off = spec.off(), chat = spec.chat();
            List<String> widgets = context.computeOnClient(client -> configure(client, spec));
            context.waitTicks(10);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("profileFilename", "engine-" + scene);
            result.put("effect", spec.effect());
            result.put("hudScale", spec.scale());
            result.put("chat", chat);
            if (scene.equals("open") || scene.equals("open-off")) result.put("chatSwitchIntervalMs", 250);
            if (scene.equals("turn")) result.put("cameraPeakDegreesPerSecond", 360);
            result.put("background", spec.background());
            result.put("border", spec.border());
            result.put("blurRadius", spec.radius());
            result.put("cornerRounding", spec.rounding());
            result.put("additionalEnabledModules", context.computeOnClient(client -> Main.getInstance().getModuleProvider().getModules().stream()
                    .filter(module -> module.isEnabled() && !(module instanceof RectHudModule)).map(Module::getName).toList()));
            result.put("loadedEnabledWidgets", widgets);
            result.put("loadedEnabledWidgetCount", widgets.size());
            if (spec.only() != null) {
                result.put("contentRefreshHz", spec.configuredHz());
                result.put("blurBackgroundHz", spec.configuredHz());
                result.put("expectedBatchRefreshHz", spec.expectedHz());
                result.put("expectedBlurSourceHz", spec.expectedBlurHz());
                result.put("refreshOnFpsChangeOnly", spec.fpsOnly());
            }
            result.put("requestedWarmupSeconds", warmup / 1e9);
            result.put("requestedSampleSeconds", sample / 1e9);
            result.put("requestedDiagnosticSeconds", diagnostics / 1e9);
            result.put("status", "sampling");
            report.add(result);
            var fps = spec.probe(warmup, sample, capacity, false);
            window(context, fps, scene, warmup + sample);
            result.putAll(fps.frames().statistics());
            var probe = spec.probe(0, diagnostics, 0, true);
            window(context, probe, scene, diagnostics);
            var detail = probe.diagnosticResult(widgets, 1920, 1080);
            result.put("diagnostics", detail);
            result.put("observedWidgetCount", detail.get("observedWidgetCount"));
            // In-world combat indicators and previews only have bounds with matching world data.
            var missing = (List<?>) detail.get("missingOrOffscreenWidgets");
            boolean blur = ((Number) detail.get("hudBlurWorldSnapshots")).longValue() > 0;
            boolean required = spec.only() != null
                    ? widgets.size() == 1 && missing.isEmpty() && ((Number) detail.get("observedWidgetCount")).intValue() == 1
                    : off || (!chat || missing.equals(List.of(NametagHud.getInstance().getName())))
                    && List.of(PaperDoll.getInstance(), InventoryHud.getInstance(), FpsHud.getInstance(), KeystrokesHud.getInstance())
                    .stream().allMatch(panel -> widgets.contains(panel.getName()) && !missing.contains(panel.getName()));
            boolean fresh = !spec.fpsOnly() || Boolean.TRUE.equals(detail.get("fpsLabelVerified"));
            boolean exercised = switch (scene) {
                case "turn", "open", "open-off" -> Boolean.TRUE.equals(detail.get("exerciseVerified"));
                default -> true;
            };
            boolean valid = (spec.radius() > 0) == blur && required && fresh && exercised;
            result.put("validForComparison", valid);
            String status = "complete";
            if (!exercised) status = "exercise_failed";
            else if (!fresh) status = "stale_fps_label";
            else if (!valid) status = "missing_required_panels";
            result.put("status", status);
            report.flush();
            System.out.printf(Locale.ROOT, "HUD engine %s %.2f fps, %.3f ms p99, %s/%d panels, %.2f compositions/s, %.2f blur/s, absent %s%n",
                    scene, result.get("fps"), result.get("p99FrameMs"), detail.get("observedWidgetCount"), widgets.size(),
                    detail.get("batchCapturesPerSecond"), detail.get("hudBlurWorldSnapshotsPerSecond"), missing);
            check(exercised, "Transition or camera diagnostics failed, see results.json");
            check(fresh, "FPS label differs from the client's FPS during presentation, see diagnostics");
            check(valid, "Missing required engine workload");
        }
    }

    private static List<String> configure(MinecraftClient client, Scene scene) {
        boolean off = scene.off();
        client.setScreen(scene.chat() ? new ChatScreen("", false) : null);
        var modules = Main.getInstance().getModuleProvider().getModules();
        HudOptimizer optimizer = HudOptimizer.getInstance();
        optimizer.refreshRate.setValue(scene.configuredHz());
        optimizer.blurBackgroundFps.setValue(scene.configuredHz());
        for (Module module : modules) {
            if (module instanceof RectHudModule panel) {
                panel.resetHudTransform();
                panel.setHudScale(scene.scale());
                check(panel.getHudScale() == scene.scale(), "Scale mismatch " + panel.getName());
                panel.showWhileTyping.setValue(true);
                panel.background.setValue(scene.background());
                panel.backgroundBlurRadius.setValue(scene.radius());
                panel.cornerRounding.setValue(scene.rounding());
                panel.border.setValue(scene.border());
                check(panel.drawsBackground() == scene.background() && panel.backgroundBlurRadius.getValue() == scene.radius()
                        && panel.cornerRounding.getValue() == scene.rounding(), "Effects mismatch " + panel.getName());
                panel.borderThickness.setValue(1);
                panel.textColor.setColor(0xFFFFFFFF);
                boolean enabled = !off && (scene.only() == null || scene.only().isInstance(panel));
                panel.setStateSilent(enabled);
                check(panel.isEnabled() == enabled, "Widget enable mismatch " + panel.getName());
            } else {
                boolean enabled = module == optimizer || (!off && scene.only() == null && (module.getCategory() == ModuleCategory.HUD
                        || module.getSecondaryCategory() == ModuleCategory.HUD));
                module.setStateSilent(enabled);
                check(!enabled || module.isEnabled(), "Missing HUD module " + module.getName());
            }
        }
        TitlesHud.getInstance().preview.setValue(true);
        PaperDoll.getInstance().autoHide.setValue(false);
        PaperDoll.getInstance().hideDuringScreens.setValue(false);
        client.getToastManager().clear();
        client.getInactivityFpsLimiter().onInput();
        BatchedHudBuffer.INSTANCE.invalidate();
        return modules.stream().filter(m -> m instanceof RectHudModule && m.isEnabled()).map(Module::getName).toList();
    }

    private static void window(ClientGameTestContext context, HudEffectsBenchmarkProbe probe, String scene, long requested) {
        boolean chat = scene(scene).chat();
        HudFrameExercise exercise = HudFrameExercise.forScene(scene);
        long start = System.nanoTime();
        context.runOnClient(client -> probe.start(exercise));
        try {
            context.waitFor(client -> {
                if (exercise == null) HudEffectsBenchmarkClientTest.assertWorld(client, chat);
                else HudEffectsBenchmarkClientTest.assertWorld(client, exercise.chat(), exercise.yaw());
                if (scene.equals("colors")) FpsHud.getInstance().textColor.setColor(0xFF000000 | (int) (System.nanoTime() >>> 12));
                check(System.nanoTime() - start < requested + 60_000_000_000L, "Engine scene stalled");
                return probe.finished();
            }, ClientGameTestContext.NO_TIMEOUT);
            context.runOnClient(client -> probe.verify());
        } finally {
            context.runOnClient(client -> {
                probe.stop();
                if (exercise != null) exercise.restore(client);
            });
        }
    }
}
