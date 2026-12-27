package vorga.phazeclient.fps;

import java.nio.file.Files;
import java.nio.file.Path;

/** Run by verifyFpsReport without a GL context or any access to the real desktop. */
public final class FpsReportChecks {
    public static void main(String[] args) throws Exception {
        var sample = new FrameSample();
        sample.begin(1, 99, 109_000_000);
        sample.frame(99);
        for (int i = 0; i < 100; i++) sample.frame(100L + i * 1_000_000L);
        sample.frame(109_000_100);
        var stats = sample.finish();
        check(stats.frames() == 100 && near(stats.meanMs(), 1.09) && near(stats.fps(), 100 / .109), "warmup, FPS");
        check(near(stats.low(), 100) && near(stats.p99Ms(), 1), "1% low and P99");
        sample.begin(100, 0, 2_000_000);
        sample.frame(100);
        sample.frame(2_000_100);
        check(near(sample.finish().low(), 500) && sample.finish().frames() == 1, "reuse and short runs");

        var scenes = Scene.matrix();
        check(scenes.size() == 38, "scene count");
        var report = new BenchmarkReport("test");
        var dir = Files.createTempDirectory(Path.of(System.getProperty("user.home")), "report-");
        var first = dir.resolve("Phaze_FPS_Test.md");
        var second = dir.resolve("Phaze_FPS_Test_2.md");
        try {
            for (int i = 0; i < scenes.size(); i++) {
                var scene = scenes.get(i);
                int slot = i % 19;
                check(scene.chat() == (i >= 19) && scene.off() == (slot % 6 == 0), "paired controls");
                var load = scene.workload();
                if (!scene.off()) {
                    check(load.scale() == new float[]{.5f, 1f, 3f}[(slot - 1) / 6], "scale");
                    check(load.background() == (slot % 6 >= 2) && load.border() == load.background(), "panel effects");
                    check(load.radius() == (slot % 6 == 3 || slot % 6 == 5 ? 12 : 0), "blur");
                    check(load.rounding() == (slot % 6 >= 4 ? 5 : 0), "rounding");
                }
                int fps = scene.off() ? 200 : 100;
                report.add(scene, 0, 0, 0, new FrameSample.Stats(fps, 1, fps, 1000d / fps, 11, 90));
                if (i == 1) check(report.save(dir, "Отмена", 300, 500, true).equals(first), "partial path");
            }
            check(report.save(dir, "Готово", 300, 500, true).equals(second), "unique path");
            var partial = Files.readString(first);
            var full = Files.readString(second);
            check(partial.contains("Отмена · 2/38") && partial.contains("100.0 | — | — | 10.000 | — |"), "partial controls");
            check(full.contains("Готово · 38/38") && full.contains("## Мир") && full.contains("## Чат"), "UTF-8 report");
            check(full.lines().filter(line -> line.contains("| +100.0 | +50.0 | 10.000 | +5.000 |")).count() == 30, "all deltas");
        } finally {
            Files.deleteIfExists(second);
            Files.deleteIfExists(first);
            Files.deleteIfExists(dir);
        }
        System.out.println("FPS test scenes, percentiles, partial reports and file preservation passed");
    }

    private static boolean near(double value, double target) { return Math.abs(value - target) < 1e-6; }
    private static void check(boolean condition, String context) {
        if (!condition) throw new AssertionError(context);
    }
}
