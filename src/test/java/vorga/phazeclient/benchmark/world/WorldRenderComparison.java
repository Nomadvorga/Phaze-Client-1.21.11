package vorga.phazeclient.benchmark.world;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.benchmark.world.WorldRenderFrameSampler.Statistics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/** Offline only. No GL, Minecraft client or network access in the comparison process. */
public final class WorldRenderComparison {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private static final List<String> ENVIRONMENT = List.of("schema", "measurement", "java", "vm", "os", "arch",
            "cpu", "logicalProcessors", "maxHeapBytes", "gpuVendor", "gpuRenderer", "glVersion", "mods", "shader",
            "profileSha256", "requestedSeconds", "selectedCases", "networkSynchronizerDisabled");
    record Run(String stamp, String build, JsonObject environment, Map<String, Scene> scenes) {}
    record Scene(String hash, String control, Statistics stats, boolean tickPaced) {}
    enum Verdict { PASS, INCONCLUSIVE, REGRESSION }
    private record Metric(String name, ToDoubleFunction<Statistics> read, double relative, double floorMs) {}
    private static final List<Metric> METRICS = List.of(new Metric("mean", Statistics::meanMs, .05, .05),
            new Metric("P95", Statistics::p95Ms, .10, .15), new Metric("P99", Statistics::p99Ms, .15, .35));

    private WorldRenderComparison() {}

    public static void main(String[] args) throws IOException {
        require(args.length == 2, "Expected two groups of run directories separated by semicolons");
        Verdict result = compare(group(args[0]), group(args[1]));
        if (result != Verdict.PASS) throw new AssertionError("3D benchmark: " + result);
    }

    private static List<Run> group(String paths) throws IOException {
        var result = new java.util.ArrayList<Run>();
        for (String path : paths.split(";", -1)) {
            require(!path.isBlank(), "Missing run directory");
            result.add(read(Path.of(path)));
        }
        return result;
    }

    static Run read(Path dir) throws IOException {
        JsonObject report = JsonParser.parseString(Files.readString(dir.resolve("progress.json"))).getAsJsonObject();
        JsonObject m = report.getAsJsonObject("metadata");
        require("complete".equals(report.get("status").getAsString()) && !m.get("smokeDurations").getAsBoolean(), "Incomplete or shortened run: " + dir);
        // Pre-flag reports may be compared with each other, never with a recorded mode.
        if (!m.has("networkSynchronizerDisabled")) {
            m.addProperty("networkSynchronizerDisabled", "unrecorded");
        } else {
            var mode = m.get("networkSynchronizerDisabled");
            require(mode.isJsonPrimitive() && mode.getAsJsonPrimitive().isBoolean(), "Invalid network synchronizer mode");
        }
        JsonObject env = new JsonObject();
        for (String key : ENVIRONMENT) {
            require(m.has(key) && !m.get(key).isJsonNull(), "Missing environment field: " + key);
            env.add(key, m.get(key));
        }
        require("world-render-report-v1".equals(env.get("schema").getAsString())
                && "world-render-matrix-v2".equals(m.getAsJsonObject("profile").get("schema").getAsString()), "Unknown report format");
        JsonObject shader = env.getAsJsonObject("shader");
        require("off".equals(shader.get("name").getAsString()) || (verifiedHash(shader, "sha256") && verifiedHash(shader, "optionsSha256")), "Unverified shader pack");
        String build = m.get("buildSha").getAsString();
        String profile = digest(m.getAsJsonObject("profile"));
        require(build.matches("[a-fA-F0-9]{7,64}") && profile.equals(m.get("profileSha256").getAsString()), "Invalid build or profile digest");
        var selected = m.getAsJsonArray("selectedCases");
        var results = report.getAsJsonArray("cases");
        require(!selected.isEmpty() && selected.size() == results.size(), "Missing scenes");
        Map<String, Scene> scenes = new LinkedHashMap<>();
        for (int i = 0; i < selected.size(); i++) {
            JsonObject row = results.get(i).getAsJsonObject(), scene = selected.get(i).getAsJsonObject();
            String id = scene.get("id").getAsString();
            require(id.matches("[a-z0-9_-]+") && !scenes.containsKey(id) && scene.equals(row.get("case"))
                    && build.equals(row.get("buildSha").getAsString()) && profile.equals(row.get("profileSha256").getAsString())
                    && "passed".equals(row.get("status").getAsString()), "Invalid scene: " + id);
            JsonObject proof = row.getAsJsonObject("proof"), details = row.getAsJsonObject("sceneDetails");
            require(proof.get("frames").getAsInt() > 0 && proof.get("invalidFrames").getAsInt() == 0 && proof.get("firstFailure").isJsonNull()
                    && scene.equals(details.get("case")) && "NONE".equals(details.get("nativeLimiterReason").getAsString()), "Invalid render proof or FPS limiter: " + id);
            JsonObject settings = new JsonObject();
            settings.add("profile", m.get("profile"));
            settings.add("case", scene);
            settings.add("actualFeatureSettings", details.getAsJsonObject("actualFeatureSettings"));
            String hash = digest(settings);
            require(hash.equals(row.get("caseSettingsSha256").getAsString()), "Settings digest mismatch: " + id);
            String rawName = id + "-raw.csv";
            require(rawName.equals(row.get("rawFrameIntervalsNanos").getAsString()), "Inconsistent raw file: " + id);
            long[] intervals = raw(dir.resolve(rawName), row.getAsJsonObject("statistics").get("samples").getAsInt());
            boolean tickPaced = tickPaced(intervals);
            if (tickPaced) System.out.println("Unstable cadence (alternating frame times near a 50 ms tick): " + dir + " " + id);
            Statistics stats = WorldRenderFrameSampler.statistics(intervals);
            require(JSON.toJsonTree(stats).equals(row.get("statistics")) && stats.durationSeconds() == row.getAsJsonObject("actualSeconds").get("sample").getAsDouble(),
                    "Raw frame statistics mismatch: " + id);
            for (String phase : List.of("warmup", "sample", "diagnostics")) {
                double requested = m.getAsJsonObject("requestedSeconds").get(phase).getAsDouble();
                require(requested >= switch (phase) { case "warmup" -> 2; case "sample" -> 7; default -> 1; }
                        && row.getAsJsonObject("actualSeconds").get(phase).getAsDouble() + 1e-9 >= requested, "Short " + phase + ": " + id);
            }
            String control = switch (scene.get("feature").getAsString()) {
                case "NAMETAGS", "HITBOXES", "HIT_RANGE" -> "players_off-";
                case "TNT" -> "tnt_off-";
                case "PREDICTIONS" -> "arrows_off-";
                case "PLAYERS_OFF", "TNT_OFF", "ARROWS_OFF" -> null;
                default -> throw new IllegalArgumentException("Expected a 3D matrix scene: " + id);
            };
            String expected = scene.get("feature").getAsString().toLowerCase(Locale.ROOT) + "-" + scene.get("entities").getAsInt();
            String quality = scene.get("quality").getAsString();
            require(control == null ? quality.equals("OFF") && id.equals(expected)
                    : List.of("LOW", "MEDIUM", "HIGH").contains(quality) && id.equals(expected + "-" + quality.toLowerCase(Locale.ROOT)),
                    "Mismatched control, level or count: " + id);
            scenes.put(id, new Scene(hash, control == null ? null : control + scene.get("entities").getAsInt(), stats, tickPaced));
        }
        require(scenes.values().stream().anyMatch(s -> s.control != null), "No active 3D scenes");
        for (var scene : scenes.values()) if (scene.control != null) require(scenes.containsKey(scene.control), "Missing control: " + scene.control);
        return new Run(m.get("createdUtc").getAsString(), build, env, scenes);
    }

    static String digest(JsonObject object) {
        try {
            byte[] bytes = JSON.toJson(object).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException failure) { throw new AssertionError(failure); }
    }

    private static boolean verifiedHash(JsonObject shader, String key) {
        return shader.has(key) && shader.get(key).isJsonPrimitive() && shader.get(key).getAsString().matches("[a-f0-9]{64}");
    }

    // A regular 25 ms frame is valid. A sustained 5/45 ms pattern also reports 40 FPS but
    // most time is spent on every other frame. Keep the raw data and withhold the verdict.
    static boolean tickPaced(long[] intervals) {
        int pairs = 0;
        for (int i = 1; i < intervals.length; i++) {
            long a = intervals[i - 1], b = intervals[i];
            if (Math.abs(a + b - 50_000_000L) <= 5_000_000L && Math.abs(a - b) >= 20_000_000L) pairs++;
        }
        return pairs >= 16 && pairs * 4 >= intervals.length - 1;
    }

    private static long[] raw(Path file, int samples) throws IOException {
        require(samples >= 2 && samples <= 8_000_000, "Bad frame count: " + file);
        long[] times = new long[samples];
        try (var reader = Files.newBufferedReader(file)) {
            require("frame,interval_nanos".equals(reader.readLine()), "Bad header: " + file);
            for (int i = 0; i < samples; i++) {
                String line = reader.readLine();
                require(line != null && line.startsWith(i + ","), "Missing or reordered frame " + i + " in " + file);
                times[i] = Long.parseLong(line.substring(line.indexOf(',') + 1));
            }
            require(reader.readLine() == null, "Unreported frames: " + file);
        }
        return times;
    }

    static Verdict compare(List<Run> before, List<Run> after) {
        require(!before.isEmpty() && before.size() == after.size(), "Use the same number of runs per build");
        Run first = before.getFirst();
        Set<String> stamps = new HashSet<>();
        for (var group : List.of(before, after)) for (Run run : group) {
            require(stamps.add(run.stamp), "Reused run: " + run.stamp);
            require(group.getFirst().build.equals(run.build), "Mixed builds in one group");
            for (String key : ENVIRONMENT) require(first.environment.get(key).equals(run.environment.get(key)), "Environment changed: " + key);
            require(first.scenes.keySet().equals(run.scenes.keySet()), "Different cases");
            first.scenes.forEach((id, scene) -> require(scene.hash.equals(run.scenes.get(id).hash), "Changed settings: " + id));
        }
        boolean tooFew = before.size() < 3;
        if (tooFew) System.out.println("Diagnostic only. Need at least three independent pairs for a verdict.");
        boolean uncertain = tooFew, regression = false;
        for (var entry : first.scenes.entrySet()) {
            String id = entry.getKey(), control = entry.getValue().control;
            if (control == null) continue;
            boolean tickPaced = java.util.stream.Stream.concat(before.stream(), after.stream())
                    .anyMatch(r -> r.scenes.get(id).tickPaced || r.scenes.get(control).tickPaced);
            for (Metric metric : METRICS) {
                double[] old = values(before, id, metric), now = values(after, id, metric);
                double[] oldControl = values(before, control, metric), nowControl = values(after, control, metric);
                double reference = median(old), delta = median(now) - reference;
                double limit = Math.max(metric.floorMs, metric.relative * reference);
                double noiseLimit = Math.max(metric.floorMs, metric.relative * median(oldControl));
                boolean noisy = tickPaced || Math.abs(median(nowControl) - median(oldControl)) > noiseLimit
                        || spread(nowControl) > noiseLimit * 2 || spread(oldControl) > noiseLimit * 2;
                int slower = 0;
                for (int i = 0; i < old.length; i++) {
                    double diff = now[i] - old[i];
                    if (diff > limit && diff - (nowControl[i] - oldControl[i]) > limit) slower++;
                }
                boolean slowerMedian = delta > limit;
                boolean confirmed = !tooFew && !noisy && slowerMedian && slower * 3 >= 2 * old.length;
                boolean unstable = tooFew || noisy || (!confirmed && (slowerMedian || spread(old) > 2 * limit || spread(now) > 2 * limit));
                uncertain |= unstable;
                regression |= confirmed;
                System.out.printf(Locale.ROOT, "%s %s %.4f -> %.4f ms (%+.4f), control %+.4f ms, slower %d/%d %s%n",
                        id, metric.name, reference, median(now), delta, median(nowControl) - median(oldControl), slower, old.length,
                        confirmed ? "REGRESSION" : unstable ? "INCONCLUSIVE" : "PASS");
            }
        }
        return regression ? Verdict.REGRESSION : uncertain ? Verdict.INCONCLUSIVE : Verdict.PASS;
    }

    private static double[] values(List<Run> group, String id, Metric metric) {
        return group.stream().mapToDouble(run -> metric.read.applyAsDouble(run.scenes.get(id).stats)).toArray();
    }

    private static double median(double[] data) {
        var sorted = data.clone();
        Arrays.sort(sorted);
        return (sorted[(sorted.length - 1) / 2] + sorted[sorted.length / 2]) / 2;
    }

    private static double spread(double[] data) {
        return Arrays.stream(data).max().orElseThrow() - Arrays.stream(data).min().orElseThrow();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
