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

        check(near(stats.medianMs(), 1), "median");
        sample.begin(1, 0, 1_000_000_000);
        for (int i = 0; i <= 20; i++) sample.frame(1 + i * 50_000_000L);
        var paced = sample.finish();
        check(paced.capped() && !SampleQuality.suspectedFrameCap(140, 20, 33)
                && !SampleQuality.suspectedFrameCap(140, 17, 50), "50 ms pacing versus low FPS");
        var scenes = Scene.matrix();
        check(scenes.size() == 62, "scene count");
        check(HudSelection.SIMPLE.includes("fps_hud") && !HudSelection.SIMPLE.includes("nametag_hud")
                && !HudSelection.COMPLEX.includes("nametag_hud"), "only 2D widgets in split groups");
        for (var widget : HudSelection.SPECIALIZED) {
            check(!HudSelection.SIMPLE.includes(widget.id()) && HudSelection.COMPLEX.includes(widget.id()), "group " + widget);
            check(scenes.stream().filter(s -> widget.equals(s.only()) && s.chat() && widget.id().equals(s.workload().only())
                    && !s.workload().background()).count() == 1, "isolated " + widget);
        }
        var report = new BenchmarkReport("test");
        var dir = Files.createTempDirectory(Path.of(System.getProperty("user.home")), "report-");
        var first = dir.resolve("Phaze_FPS_Test.md");
        var second = dir.resolve("Phaze_FPS_Test_2.md");
        try {
            for (int i = 0; i < scenes.size(); i++) {
                var scene = scenes.get(i);
                int slot = i % 19;
                if (i < 38) check(scene.chat() == (i >= 19) && scene.off() == (slot % 6 == 0), "paired controls");
                else check(scene.breakdown() && scene.scale() == 1, "split mode");
                var load = scene.workload();
                if (!scene.off() && i < 38) {
                    check(load.scale() == new float[]{.5f, 1f, 3f}[(slot - 1) / 6], "scale");
                    check(load.background() == (slot % 6 >= 2) && load.border() == load.background(), "panel effects");
                    check(load.radius() == (slot % 6 == 3 || slot % 6 == 5 ? 12 : 0), "blur");
                    check(load.rounding() == (slot % 6 >= 4 ? 5 : 0), "rounding");
                }
                int fps = scene.off() ? 200 : 100;
                report.add(scene, 0, 0, 0, new FrameSample.Stats(fps, 1, fps, 1000d / fps, 1000d / fps, 11, 90));
                if (i == 1) check(report.save(dir, "Отмена", 300, 500, true).equals(first), "partial path");
            }
            check(report.save(dir, "Готово", 300, 500, true).equals(second), "unique path");
            var partial = Files.readString(first);
            var full = Files.readString(second);
            check(partial.contains("Отмена · 2/62") && partial.contains("100.0 | — | — | 10.000 | — |"), "partial controls");
            check(full.contains("Готово · 62/62") && full.contains("## Мир") && full.contains("## Чат")
                    && full.contains("Простые · Фон + блюр + углы") && full.contains("Сложные · Без фона")
                    && full.contains("Cooldowns · без фона"), "UTF-8 report");
            check(full.lines().filter(line -> line.contains("| +100.0 | +50.0 | 10.000 | +5.000 |")).count() == 47, "all deltas");
            for (int cap = 0; cap < 3; cap++) {
                var suspect = new BenchmarkReport("test");
                for (int j = 0; j < 3; j++) {
                    suspect.add(scenes.get(j == 2 ? 6 : j), 0, 0, 0, j == cap ? paced : stats);
                }
                Path flagged = suspect.save(dir, "Test", 1, 1, true);
                String markdown = Files.readString(flagged);
                Files.delete(flagged);
                check(markdown.contains(" * |") && markdown.lines().filter(l -> l.contains(" | — | — | ")).count() == 3,
                        "keep raw data, suppress comparisons with paced samples");
            }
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
