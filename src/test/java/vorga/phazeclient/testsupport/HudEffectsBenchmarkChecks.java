package vorga.phazeclient.testsupport;

import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CPU-only executable checks; does not initialize Minecraft, LWJGL, a game window, or a GPU. */
public final class HudEffectsBenchmarkChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Arguments: preserved-profiles manifest disposable-output-directory");
        Path source = Path.of(args[0]);
        Path manifest = Path.of(args[1]);
        Path output = Files.createDirectories(Path.of(args[2]));
        var profiles = HudEffectsBenchmarkData.readProfiles(source, manifest);
        check(profiles.size() == 18, "exact primary profile count");
        for (var profile : profiles) {
            check(profile.sha256().equals(HudEffectsBenchmarkData.pinnedProfiles().get(profile.filename())), "pinned hash");
            int count = 0;
            var modules = profile.config().getAsJsonObject("modules");
            for (var entry : modules.entrySet()) {
                if (!entry.getKey().endsWith("_hud") || !entry.getValue().getAsJsonObject().get("enabled").getAsBoolean()) continue;
                count++;
                var widget = entry.getValue().getAsJsonObject();
                check(widget.get("hud_scale").getAsInt() == profile.scale(), "HUD scale, not GUI scale");
                var settings = widget.getAsJsonObject("settings");
                check(settings.get("Background").getAsBoolean() == !profile.effect().equals("background_off"), "background matrix");
                check(settings.get("Background Blur Radius").getAsInt() == (profile.effect().contains("blur") ? 32 : 0), "blur matrix");
                check(settings.get("Corner Rounding").getAsInt() == (profile.effect().contains("rounding") ? 10 : 0), "rounding matrix");
                check(settings.get("Gradient Speed").getAsInt() == (profile.effect().contains("gradient") ? 4 : 0), "gradient speed matrix");
                check(settings.get("Background Preset").getAsString().equals(profile.effect().contains("gradient") ? "Gradient" : "Vanilla"), "gradient preset matrix");
            }
            check(count == 17, "17 source layouts retained");
            var optimizer = modules.getAsJsonObject("hudoptimizer");
            check(optimizer.get("enabled").getAsBoolean(), "optimizer source enabled");
            check(optimizer.getAsJsonObject("settings").get("Refresh Rate").getAsInt() == 10, "static refresh 10 Hz");
            check(optimizer.getAsJsonObject("settings").get("Blur Background FPS").getAsInt() == 120, "effects 120 Hz");
        }
        check(HudEffectsBenchmarkData.select(profiles, null, null).equals(profiles), "stable default order");
        check(HudEffectsBenchmarkData.select(profiles, "blur_x3.Phaze,background_off_x1.Phaze", null).size() == 2, "exact explicit subset");
        check(HudEffectsBenchmarkData.select(profiles, null, "712").equals(HudEffectsBenchmarkData.select(profiles, null, "712")), "reproducible shuffle");
        reject(() -> HudEffectsBenchmarkData.select(profiles, "vorga.Phaze", null), "no vorga");
        reject(() -> HudEffectsBenchmarkData.select(profiles, "blur_x1.Phaze.bak", null), "no backup import");
        reject(() -> HudEffectsBenchmarkData.select(profiles, "client_all.Phaze", null), "no optional stress profiles");
        reject(() -> HudEffectsBenchmarkData.select(profiles, "../blur_x1.Phaze", null), "no traversal");
        reject(() -> HudEffectsBenchmarkData.select(profiles, "blur_x1.Phaze,blur_x1.Phaze", null), "no duplicates");
        reject(() -> HudEffectsBenchmarkData.select(profiles, "", null), "no empty subset");
        for (String invalid : List.of("0", "-1", "NaN", "Infinity", "-Infinity", "1e50", "1e-20"))
            reject(() -> HudEffectsBenchmarkData.secondsToNanos(invalid), "strict duration: " + invalid);
        check(HudEffectsBenchmarkData.secondsToNanos("0.01") == 10000000, "positive smoke duration");
        check(HudEffectsBenchmarkData.secondsToNanos("20") == 20000000000L, "default duration");

        var frames = new HudEffectsBenchmarkData.Frames(10, 6, 8);
        frames.frame(100);
        frames.frame(109);
        check(!frames.sampling(), "warmup excluded");
        frames.frame(110);
        check(frames.sampling() && frames.count() == 0, "boundary primes sampler without partial frame");
        frames.frame(111);
        frames.frame(113);
        frames.frame(116);
        check(frames.done() && frames.count() == 3, "all three complete intervals");
        frames.frame(200);
        check(frames.count() == 3, "diagnostic/later frames cannot enter sample");
        Map<String, Object> stats = frames.statistics();
        near(stats.get("meanFrameMs"), 0.000002, "mean");
        near(stats.get("medianFrameMs"), 0.000002, "median");
        near(stats.get("p95FrameMs"), 0.0000029, "p95 interpolation");
        near(stats.get("p99FrameMs"), 0.00000298, "p99 interpolation");
        near(stats.get("fps"), 500000000, "reciprocal mean FPS");
        near(stats.get("actualSampleSeconds"), 6e-9, "elapsed duration equals all intervals");
        near(stats.get("actualWarmupSeconds"), 1e-8, "actual warmup duration");

        var stall = new HudEffectsBenchmarkData.Frames(0, 10, 8);
        stall.frame(0); stall.frame(2); stall.frame(5); stall.frame(50);
        check(stall.count() == 3, "long final interval retained across requested deadline");
        near(stall.statistics().get("actualSampleSeconds"), 50e-9, "report overshoot honestly");
        near(stall.statistics().get("meanFrameMs"), 50.0 / 3e6, "stall included in mean");
        var overflow = new HudEffectsBenchmarkData.Frames(0, 20, 1);
        overflow.frame(100); overflow.frame(101);
        reject(() -> overflow.frame(102), "overflow fails without overwriting earlier samples");
        var backwards = new HudEffectsBenchmarkData.Frames(0, 20, 10);
        backwards.frame(100);
        reject(() -> backwards.frame(100), "non-monotonic timestamps fail");
        reject(backwards::statistics, "unfinished window cannot publish FPS");

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("variant", "cpu-check"); metadata.put("pair", "pair-1"); metadata.put("runId", "fixture");
        Path reportDirectory = output.resolve("report-" + System.nanoTime());
        var report = new HudEffectsBenchmarkData.Report(reportDirectory, metadata);
        Map<String, Object> result = new LinkedHashMap<>(stats);
        result.put("profileFilename", profiles.getFirst().filename());
        result.put("profileSha256", profiles.getFirst().sha256());
        result.put("status", "sampled_diagnostics_pending");
        report.add(result);
        var journal = JsonParser.parseString(Files.readString(reportDirectory.resolve("case-01.json"))).getAsJsonObject();
        check(journal.getAsJsonObject("case").get("sampleCount").getAsInt() == 3, "per-case crash journal exists before diagnostics");
        check(journal.getAsJsonObject("case").get("status").getAsString().equals("sampled_diagnostics_pending"), "pending diagnostics explicit");
        check(!Files.readString(reportDirectory.resolve("results.json")).contains("settings"), "no raw private configuration in report");
        result.put("status", "complete");
        report.status("complete");
        String csv = Files.readString(reportDirectory.resolve("results.csv"), StandardCharsets.UTF_8);
        check(csv.lines().count() == 2 && csv.contains("meanFrameMs") && csv.contains("complete"), "CSV flushed after case update");
        var badManifest = JsonParser.parseString(Files.readString(manifest)).getAsJsonArray();
        badManifest.get(0).getAsJsonObject().addProperty("Name", "vorga.Phaze");
        Path invalidManifest = output.resolve("invalid-manifest.json");
        Files.writeString(invalidManifest, badManifest.toString());
        reject(() -> HudEffectsBenchmarkData.readProfiles(source, invalidManifest), "unapproved manifest entry rejected");
        System.out.println("HUD effects CPU contract PASSED: " + checks + " checks; no client/GPU/Gradle execution");
    }

    private static void near(Object actual, double expected, String message) {
        check(Math.abs(((Number) actual).doubleValue() - expected) <= Math.max(1e-15, Math.abs(expected) * 1e-12), message);
    }

    private interface Checked { void run() throws Exception; }
    private static void reject(Checked action, String message) throws Exception {
        boolean rejected = false;
        try { action.run(); } catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, message);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
