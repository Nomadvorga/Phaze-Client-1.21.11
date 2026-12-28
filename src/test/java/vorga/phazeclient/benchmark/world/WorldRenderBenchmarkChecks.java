package vorga.phazeclient.benchmark.world;

import java.util.Arrays;
import java.util.HashSet;
import java.nio.file.Path;
import java.nio.file.Files;
import vorga.phazeclient.implement.menu.WorldRenderBenchmarkClientTest;

public final class WorldRenderBenchmarkChecks {
    private WorldRenderBenchmarkChecks() { }

    public static void main(String[] args) throws Exception {
        WorldRenderFrameSampler sampler = new WorldRenderFrameSampler(.02, .02, .005, 100);
        sampler.frameStart(0);
        equal(sampler.phase(), WorldRenderFrameSampler.Phase.WARMUP, "initial warmup");
        sampler.frameStart(20_000_000);
        equal(sampler.phase(), WorldRenderFrameSampler.Phase.SAMPLE, "sampling boundary");
        sampler.frameStart(24_000_000); sampler.frameStart(30_000_000); sampler.frameStart(40_000_000);
        equal(sampler.phase(), WorldRenderFrameSampler.Phase.DIAGNOSTICS, "diagnostics boundary");
        sampler.frameStart(45_000_000);
        check(sampler.complete(), "completed");
        check(Arrays.equals(sampler.rawNanos(), new long[]{4_000_000, 6_000_000, 10_000_000}), "only complete sample intervals");
        near(sampler.actualWarmupSeconds(), .02, "warmup wall duration");
        near(sampler.actualSampleSeconds(), .02, "sample wall duration");
        near(sampler.actualDiagnosticsSeconds(), .005, "diagnostic wall duration");
        var stats = WorldRenderFrameSampler.statistics(sampler.rawNanos());
        near(stats.fps(), 150, "FPS from arithmetic mean, not average instantaneous FPS");
        near(stats.meanMs(), 20.0 / 3, "mean"); near(stats.medianMs(), 6, "odd median");
        near(stats.p95Ms(), 10, "p95"); near(stats.p99Ms(), 10, "p99"); near(stats.maxMs(), 10, "max");
        near(stats.durationSeconds(), sampler.actualSampleSeconds(), "raw sum equals sample wall duration");
        var even = WorldRenderFrameSampler.statistics(new long[]{4_000_000, 1_000_000, 3_000_000, 2_000_000});
        near(even.medianMs(), 2.5, "even midpoint");
        long[] percentile = new long[100];
        for (int i = 0; i < percentile.length; i++) percentile[i] = (i + 1L) * 1_000_000;
        var ranks = WorldRenderFrameSampler.statistics(percentile);
        near(ranks.p95Ms(), 95, "nearest-rank p95"); near(ranks.p99Ms(), 99, "nearest-rank p99");
        WorldRenderFrameSampler overshoot = new WorldRenderFrameSampler(.001, .002, .001, 10);
        for (long t : new long[]{100, 1_000_100, 11_000_100, 12_000_100}) overshoot.frameStart(t);
        near(overshoot.actualSampleSeconds(), .01, "complete final frame overshoot retained");
        near(WorldRenderFrameSampler.statistics(overshoot.rawNanos()).maxMs(), 10, "long frame retained");
        WorldRenderFrameSampler overflow = new WorldRenderFrameSampler(1e-9, 1e-8, 1e-9, 2);
        for (long t : new long[]{0, 1, 2, 3, 4, 11, 12}) overflow.frameStart(t);
        check(overflow.overflow(), "bounded buffer overflow is recorded");
        rejects(overflow::rawNanos, "overflow cannot produce a benchmark");
        rejects(() -> new WorldRenderFrameSampler(0, 1, 1, 2), "zero duration rejected");
        rejects(() -> new WorldRenderFrameSampler(Double.NaN, 1, 1, 2), "NaN rejected");
        rejects(() -> new WorldRenderFrameSampler(1, 1, 1, 1), "invalid capacity rejected");
        rejects(() -> WorldRenderFrameSampler.statistics(new long[0]), "empty frames rejected");
        rejects(() -> WorldRenderFrameSampler.statistics(new long[]{0}), "zero frames rejected");
        var cases = WorldRenderBenchmarkScenes.cases();
        check(cases.size() == 17 && new HashSet<>(cases.stream().map(WorldRenderBenchmarkScenes.Case::id).toList()).size() == 17, "17 unique primary cases");
        for (var feature : new WorldRenderBenchmarkScenes.Feature[]{WorldRenderBenchmarkScenes.Feature.PREDICTIONS,
                WorldRenderBenchmarkScenes.Feature.HIT_RANGE, WorldRenderBenchmarkScenes.Feature.HITBOXES}) {
            check(cases.stream().filter(c -> c.feature() == feature).map(WorldRenderBenchmarkScenes.Case::entities).toList()
                    .equals(java.util.List.of(1, 10, 50)), "1/10/50 grid workload " + feature);
        }
        equal(WorldRenderBenchmarkClientTest.selectedCases(" "), cases, "blank selects default suite");
        String first = cases.getFirst().id();
        equal(WorldRenderBenchmarkClientTest.selectedCases(" " + first + " "), java.util.List.of(cases.getFirst()), "single case");
        for (String invalid : new String[]{",,", first + ",", "," + first, first + ", ," + first, "missing"}) {
            rejects(() -> WorldRenderBenchmarkClientTest.selectedCases(invalid), "invalid scene filter " + invalid);
        }
        String expectedHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        check(WorldRenderBenchmarkClientTest.sha256("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)).equals(expectedHash), "known SHA-256");
        var matrix = WorldRenderBenchmarkClientTest.selectedCases("matrix");
        check(matrix.size() == 90 && matrix.stream().map(WorldRenderBenchmarkScenes.Case::id).distinct().count() == 90, "90 distinct matrix cases");
        for (int count : new int[]{1, 10, 25, 50, 100}) {
            for (var quality : WorldRenderBenchmarkScenes.Quality.values()) {
                int expected = switch (quality) { case DEFAULT -> 0; case OFF -> 3; default -> 5; };
                check(matrix.stream().filter(c -> c.entities() == count && c.quality() == quality).count() == expected, "preset matrix coverage");
            }
        }
        checkCaseSettings();
        Path report = Path.of(System.getProperty("java.io.tmpdir"), "world-render-cpu-contract.json");
        WorldRenderBenchmarkClientTest.writeJson(report, java.util.Map.of("profile", WorldRenderBenchmarkClientTest.profile(), "stats", stats));
        var json = com.google.gson.JsonParser.parseString(Files.readString(report)).getAsJsonObject();
        check(json.getAsJsonObject("profile").getAsJsonArray("cases").size() == 17, "persisted profile case count");
        near(json.getAsJsonObject("stats").get("fps").getAsDouble(), 150, "persisted report FPS");
        check(!Files.readString(report).contains(System.getProperty("user.home")), "no private home path in report");
        System.out.println("WORLD_RENDER_CPU_CHECKS=PASS phases/raw intervals/FPS/percentiles/overshoot/bounded memory/invalid input");
        System.out.println("WORLD_RENDER_REPORT_CHECKS=PASS 17 cases/profile JSON/known SHA-256/ordered scene settings/report serialization/privacy");
    }

    private static void checkCaseSettings() {
        var scene = new WorldRenderBenchmarkScenes.Case("empty", WorldRenderBenchmarkScenes.Feature.INVENTORY_HUD, 0, false, false);
        String expected = """
                {
                  "profile": {},
                  "case": {
                    "id": "empty",
                    "feature": "INVENTORY_HUD",
                    "entities": 0,
                    "full": false,
                    "enchanted": false,
                    "quality": "DEFAULT"
                  },
                  "actualFeatureSettings": {
                    "scale": 2
                  }
                }""";
        String actual = WorldRenderBenchmarkClientTest.caseSettingsSha256(java.util.Map.of(), scene, java.util.Map.of("scale", 2));
        equal(actual, WorldRenderBenchmarkClientTest.sha256(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "scene report uses stable field order across JVMs");
        check(!actual.equals(WorldRenderBenchmarkClientTest.caseSettingsSha256(java.util.Map.of(), scene, java.util.Map.of("scale", 3))),
                "scene report identifies a changed setting");
    }

    private static void rejects(Runnable task, String name) {
        try { task.run(); } catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError(name);
    }
    private static void near(double actual, double expected, String name) {
        if (Math.abs(actual - expected) > 1e-9) throw new AssertionError(name + ": " + actual + " != " + expected);
    }
    private static void equal(Object actual, Object expected, String name) { check(actual.equals(expected), name); }
    private static void check(boolean value, String name) { if (!value) throw new AssertionError(name); }
}
