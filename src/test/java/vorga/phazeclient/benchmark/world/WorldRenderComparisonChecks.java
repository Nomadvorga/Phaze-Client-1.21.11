package vorga.phazeclient.benchmark.world;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import vorga.phazeclient.benchmark.world.WorldRenderComparison.Run;
import vorga.phazeclient.benchmark.world.WorldRenderComparison.Verdict;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** A tiny pair of synthetic scenes checks the complete reader, including the raw frame file. */
public final class WorldRenderComparisonChecks {
    private static final com.google.gson.Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final String OFF = "players_off-1", ON = "nametags-1-high";
    private WorldRenderComparisonChecks() {}

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory(Path.of(System.getProperty("user.home")), "compare-");
        try {
            List<Run> original = runs(root, "a", 10, 12, 12);
            List<Run> same = runs(root, "b", 10, 12, 12);
            expect(Verdict.PASS, original, same);
            var paced = runs(root, "f", 10, 25, 25);
            expect(Verdict.INCONCLUSIVE, original, paced);
            long[] steady = new long[280];
            Arrays.fill(steady, 25_000_000L);
            steady[0] = 5_000_000L;
            steady[1] = 45_000_000L;
            if (WorldRenderComparison.tickPaced(steady)) throw new AssertionError("A single wait cannot spoil steady 40 FPS");
            expect(Verdict.REGRESSION, original, runs(root, "c", 10, 15, 15));
            expect(Verdict.REGRESSION, original, runs(root, "d", 10, 12, 24));
            expect(Verdict.INCONCLUSIVE, original, runs(root, "e", 13, 15, 15));
            expect(Verdict.INCONCLUSIVE, original.subList(0, 1), same.subList(0, 1));
            reject(() -> WorldRenderComparison.compare(original, original));
            reject(() -> WorldRenderComparison.compare(original, same.subList(0, 2)));
            same.getFirst().environment().addProperty("gpuRenderer", "different");
            reject(() -> WorldRenderComparison.compare(original, same));
            same.getFirst().environment().addProperty("gpuRenderer", "test");
            same.getFirst().environment().getAsJsonObject("shader").addProperty("name", "enabled");
            reject(() -> WorldRenderComparison.compare(original, same));
            var sync = report(root, "b", 9, 10, 12, 12);
            sync.getAsJsonObject("metadata").addProperty("networkSynchronizerDisabled", true);
            save(root, sync);
            Run disabled = WorldRenderComparison.read(root);
            sync.getAsJsonObject("metadata").addProperty("createdUtc", "b10");
            sync.getAsJsonObject("metadata").addProperty("networkSynchronizerDisabled", false);
            save(root, sync);
            Run enabled = WorldRenderComparison.read(root);
            reject(() -> WorldRenderComparison.compare(List.of(original.getFirst()), List.of(enabled)));
            reject(() -> WorldRenderComparison.compare(List.of(disabled), List.of(enabled)));
            var report = report(root, "a", 9, 10, 12, 12);
            for (String field : List.of("sync", "status", "short", "proof", "limiter", "case", "hash", "count", "control", "duration", "layout", "shader", "quality")) {
                var copy = report.deepCopy();
                var rows = copy.getAsJsonArray("cases");
                var row = rows.get(1).getAsJsonObject();
                var metadata = copy.getAsJsonObject("metadata");
                switch (field) {
                    case "sync" -> metadata.addProperty("networkSynchronizerDisabled", "false");
                    case "layout" -> metadata.addProperty("schema", "unsupported");
                    case "shader" -> metadata.getAsJsonObject("shader").addProperty("name", "unknown.zip");
                    case "quality" -> {
                        row.getAsJsonObject("case").addProperty("quality", "MEDIUM");
                        var config = new JsonObject();
                        config.add("profile", metadata.get("profile"));
                        config.add("case", row.get("case"));
                        config.add("actualFeatureSettings", row.getAsJsonObject("sceneDetails").get("actualFeatureSettings"));
                        row.addProperty("caseSettingsSha256", WorldRenderComparison.digest(config));
                    }
                    case "status" -> copy.addProperty("status", "running");
                    case "short" -> metadata.addProperty("smokeDurations", true);
                    case "proof" -> row.getAsJsonObject("proof").addProperty("invalidFrames", 1);
                    case "limiter" -> row.getAsJsonObject("sceneDetails").addProperty("nativeLimiterReason", "AFK");
                    case "case" -> row.getAsJsonObject("case").addProperty("id", "duplicate");
                    case "hash" -> row.addProperty("caseSettingsSha256", "wrong");
                    case "count" -> rows.remove(1);
                    case "control" -> { rows.remove(0); metadata.getAsJsonArray("selectedCases").remove(0); }
                    case "duration" -> metadata.getAsJsonObject("requestedSeconds").addProperty("sample", 20);
                }
                save(root, copy);
                reject(() -> WorldRenderComparison.read(root));
            }
            save(root, report);
            Path csv = root.resolve(ON + "-raw.csv");
            String raw = Files.readString(csv);
            for (String bad : List.of(raw.replace("0,12000000\n1,", "0,12000000\n5,"), raw.replaceFirst("12000000", "12340000"),
                    raw + "601,10000000\n", raw.substring(0, raw.length() - 15))) {
                Files.writeString(csv, bad);
                reject(() -> WorldRenderComparison.read(root));
            }
        } finally {
            for (String name : List.of("progress.json", OFF + "-raw.csv", ON + "-raw.csv")) Files.deleteIfExists(root.resolve(name));
            Files.delete(root);
        }
        System.out.println("3D comparison checks passed");
    }

    private static List<Run> runs(Path dir, String build, int control, int time, int tail) throws IOException {
        var runs = new java.util.ArrayList<Run>();
        for (int i = 0; i < 3; i++) {
            save(dir, report(dir, build, i, control, time, tail));
            runs.add(WorldRenderComparison.read(dir));
        }
        return runs;
    }

    private static void save(Path root, JsonObject report) throws IOException {
        Files.writeString(root.resolve("progress.json"), JSON.toJson(report));
    }

    private static JsonObject report(Path dir, String key, int index, int control, int time, int tail) throws IOException {
        JsonObject result = new JsonObject(), m = new JsonObject(), profile = new JsonObject(), shader = new JsonObject();
        result.addProperty("status", "complete"); result.add("metadata", m);
        m.addProperty("schema", "world-render-report-v1"); profile.addProperty("schema", "world-render-matrix-v2");
        for (String env : List.of("measurement", "java", "vm", "os", "arch", "cpu", "logicalProcessors", "maxHeapBytes",
                "gpuVendor", "gpuRenderer", "glVersion", "mods")) m.addProperty(env, "test");
        m.addProperty("createdUtc", key + index); m.addProperty("buildSha", key.repeat(40));
        shader.addProperty("name", "off"); m.add("shader", shader); m.add("profile", profile);
        m.addProperty("profileSha256", WorldRenderComparison.digest(profile)); m.addProperty("smokeDurations", false);
        m.add("requestedSeconds", JSON.toJsonTree(java.util.Map.of("warmup", 2, "sample", 7, "diagnostics", 1)));
        JsonArray selected = new JsonArray(), rows = new JsonArray(); m.add("selectedCases", selected); result.add("cases", rows);
        for (String id : List.of(OFF, ON)) {
            boolean off = id.equals(OFF);
            var scene = new JsonObject(); scene.addProperty("id", id); scene.addProperty("entities", 1);
            scene.addProperty("quality", off ? "OFF" : "HIGH");
            scene.addProperty("feature", off ? "PLAYERS_OFF" : "NAMETAGS"); selected.add(scene);
            JsonObject row = new JsonObject(), proof = new JsonObject(), details = new JsonObject(), config = new JsonObject();
            rows.add(row); row.add("case", scene); row.add("sceneDetails", details); row.add("proof", proof);
            row.addProperty("status", "passed"); row.add("buildSha", m.get("buildSha")); row.add("profileSha256", m.get("profileSha256"));
            proof.addProperty("frames", 100); proof.addProperty("invalidFrames", 0); proof.add("firstFailure", com.google.gson.JsonNull.INSTANCE);
            details.add("case", scene); details.addProperty("nativeLimiterReason", "NONE"); details.add("actualFeatureSettings", new JsonObject());
            config.add("profile", profile); config.add("case", scene); config.add("actualFeatureSettings", new JsonObject());
            row.addProperty("caseSettingsSha256", WorldRenderComparison.digest(config));
            long[] raw = new long[off ? 700 : 600]; Arrays.fill(raw, (off ? control : time) * 1_000_000L);
            if (!off) Arrays.fill(raw, 0, 10, tail * 1_000_000L);
            if (key.equals("f") && !off) {
                for (int i = 0; i < raw.length; i++) raw[i] = i % 2 == 0 ? 5_000_000L : 45_000_000L;
            }
            var stats = WorldRenderFrameSampler.statistics(raw);
            row.add("statistics", JSON.toJsonTree(stats)); row.add("actualSeconds", JSON.toJsonTree(java.util.Map.of("warmup", 2, "sample", stats.durationSeconds(), "diagnostics", 1)));
            String file = id + "-raw.csv"; row.addProperty("rawFrameIntervalsNanos", file);
            StringBuilder csv = new StringBuilder("frame,interval_nanos\n");
            for (int i = 0; i < raw.length; i++) csv.append(i).append(',').append(raw[i]).append('\n');
            Files.writeString(dir.resolve(file), csv);
        }
        return result;
    }

    private static void expect(Verdict expected, List<Run> before, List<Run> after) {
        if (WorldRenderComparison.compare(before, after) != expected) throw new AssertionError("Expected " + expected);
    }

    private interface Action { void run() throws IOException; }
    private static void reject(Action action) throws IOException {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid comparison accepted");
    }
}
