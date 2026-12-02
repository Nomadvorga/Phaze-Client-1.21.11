package vorga.phazeclient.testsupport;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/** CPU-only benchmark contract. Never serializes a source configuration into a report. */
public final class HudEffectsBenchmarkData {
    public static final String PREFIX = "phaze.hudEffectsBench.";
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String PINNED = """
            background_off_x1.Phaze 2E9B1F55BF27345DF2C6C9DB0F326890170BCDEBA5AD938308B4D350DAF4B646
            background_off_x3.Phaze 02DFDDDE3E3E2B96BFCACA1795DD29AA8A21D3AE6F6C84E14F75616B8191D6FC
            blur_gradient_rounding_x1.Phaze 48EC7B6082B6A912837AEA935756832716D6B6B96D930EB80A3598AE18ADFD79
            blur_gradient_rounding_x3.Phaze D1AADD89806C266208FCFAAFCE406564F25CE875C16924586E7369D2167CD386
            blur_gradient_x1.Phaze 262F17852DD9A5E410029B6808DE0991AD28FA34BE6ED4BFB1A7E61FF9D0D374
            blur_gradient_x3.Phaze 2C59CFF5D42616F6BD838E1FE8D302B187F4D9628A5A1CE70CF93A7703DBDB0A
            blur_rounding_x1.Phaze F2108125F06C4A29707CCA6C065C781463FBFF450F303D8C1DA6AC6E055D2FA8
            blur_rounding_x3.Phaze BD93B4C7326C6BEAA4884510FDBB164D062748BB20A490B5286520A61577F294
            blur_x1.Phaze 2092DA08DE080B9A831C719AADB63482419382BCC02DAB3C00CD233C8F59BD54
            blur_x3.Phaze C5CC23154BA11DCE6EFA62C551E35C8EBFFFA3795D6D2C1013DBB50E5FDFE31F
            gradient_rounding_x1.Phaze 12A7453CBBE4F5FEE64C9DB2CD71F47B74F6BBC9F2DB3CC388E659D4A3294FFB
            gradient_rounding_x3.Phaze A183CA0E7973A72F6A7B361C41F03F396B0C4160514674D19B5E610DEDF9FC86
            gradient_x1.Phaze A74513C179F50D7FE138A9A0707359731A73F425E8FA80979FA5E02C2C137309
            gradient_x3.Phaze FA0A142D3630B18167C19412CDCFF0A606E5725025595468D5A59EFC67720002
            plain_background_x1.Phaze 7BC8C9215EE5510B00A15BD3614D905C9F0684EDBA57C6882ACF5CCDD197F14D
            plain_background_x3.Phaze 5955889153ADC02196FDA9D2E49CC6326BE850D6927A7A0E02B656CFB0EF6542
            rounding_x1.Phaze 53EF4EEDFBAC3913801C557F72938BF9893BC4301059C1491AC4D07873157CB2
            rounding_x3.Phaze 26BFA129D66E1A7C66858F5BD654BB99B6F54C0FB48F8571376CA3926B3EEA81
            """;

    private HudEffectsBenchmarkData() {}

    public static Map<String, String> pinnedProfiles() {
        Map<String, String> result = new LinkedHashMap<>();
        PINNED.lines().forEach(line -> {
            String[] parts = line.split(" ");
            result.put(parts[0], parts[1]);
        });
        return Collections.unmodifiableMap(result);
    }

    /** The JSON and byte array stay private to the fixture; output uses filename/hash only. */
    public record Profile(String filename, String sha256, byte[] bytes, JsonObject config) {
        public int scale() { return filename.endsWith("_x3.Phaze") ? 3 : 1; }
        public String effect() { return filename.substring(0, filename.length() - "_x1.Phaze".length()); }
    }

    public static List<Profile> readProfiles(Path directory, Path manifest) throws IOException {
        Map<String, String> pinned = pinnedProfiles();
        JsonArray entries;
        try (var reader = Files.newBufferedReader(manifest, StandardCharsets.UTF_8)) {
            entries = JsonParser.parseReader(reader).getAsJsonArray();
        }
        check(entries.size() == 18, "Manifest must contain exactly the 18 primary profiles");
        Map<String, JsonObject> listed = new LinkedHashMap<>();
        for (var entry : entries) {
            JsonObject item = entry.getAsJsonObject();
            String name = item.get("Name").getAsString();
            check(pinned.containsKey(name), "Unapproved profile in manifest");
            check(listed.put(name, item) == null, "Duplicate profile in manifest");
            check(pinned.get(name).equalsIgnoreCase(item.get("SHA256").getAsString()),
                    "Manifest hash differs from the preserved primary profile: " + name);
        }
        Path root = directory.toRealPath();
        List<Profile> profiles = new ArrayList<>();
        for (var entry : pinned.entrySet()) {
            Path file = root.resolve(entry.getKey()).toRealPath();
            check(file.getParent().equals(root), "Profile must be a direct primary file");
            byte[] bytes = Files.readAllBytes(file);
            check(bytes.length == listed.get(entry.getKey()).get("Bytes").getAsLong(), "Profile size mismatch");
            check(sha256(bytes).equals(entry.getValue()), "Profile SHA-256 mismatch: " + entry.getKey());
            JsonObject config = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            profiles.add(new Profile(entry.getKey(), entry.getValue(), bytes, config));
        }
        return List.copyOf(profiles);
    }

    /** Exact filenames only. No directory scans, backups, vorga, or optional stress profiles. */
    public static List<Profile> select(List<Profile> profiles, String selection, String orderSeed) {
        List<Profile> result = new ArrayList<>();
        if (selection == null) result.addAll(profiles);
        else for (String name : selection.split(",", -1)) {
            Profile profile = profiles.stream().filter(p -> p.filename().equals(name)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Selection needs exact approved profile filenames"));
            check(!result.contains(profile), "Duplicate selected profile");
            result.add(profile);
        }
        if (orderSeed != null) Collections.shuffle(result, new Random(Long.parseLong(orderSeed)));
        return List.copyOf(result);
    }

    public static long durationNanos(String property, double defaultSeconds) {
        return secondsToNanos(System.getProperty(PREFIX + property, Double.toString(defaultSeconds)));
    }

    public static long secondsToNanos(String seconds) {
        double value = Double.parseDouble(seconds);
        check(Double.isFinite(value) && value > 0 && value * 1e9 >= 1 && value * 1e9 < Long.MAX_VALUE / 4.0,
                "Durations must be finite, strictly positive, and representable in nanoseconds");
        return (long) (value * 1e9);
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Render-thread-only, preallocated, no logging, allocation, synchronization, or dropped outliers. */
    public static final class Frames {
        private final long warmupNanos;
        private final long sampleNanos;
        private final long[] intervals;
        private boolean started;
        private boolean sampling;
        private boolean done;
        private long warmupStart;
        private long sampleStart;
        private long previous;
        private long finish;
        private int size;

        public Frames(long warmupNanos, long sampleNanos, int capacity) {
            check(warmupNanos >= 0 && sampleNanos > 0 && capacity >= 0, "Invalid frame window");
            this.warmupNanos = warmupNanos;
            this.sampleNanos = sampleNanos;
            this.intervals = new long[capacity];
        }

        public void frame(long now) {
            if (done) return;
            if (!started) {
                started = true;
                warmupStart = previous = now;
            }
            if (!sampling) {
                if (now - warmupStart >= warmupNanos) {
                    sampling = true;
                    sampleStart = previous = now;
                }
                return;
            }
            long delta = now - previous;
            check(delta > 0, "Non-monotonic frame timestamp");
            if (intervals.length != 0) {
                check(size < intervals.length, "Frame array full; increase maxFrames (no samples were discarded)");
                intervals[size] = delta;
            }
            size++;
            previous = now;
            if (now - sampleStart >= sampleNanos) {
                finish = now;
                done = true;
            }
        }

        public boolean done() { return done; }
        public boolean sampling() { return sampling && !done; }
        public int count() { return size; }
        public double warmupSeconds() { return (sampleStart - warmupStart) / 1e9; }
        public double sampleSeconds() { return (finish - sampleStart) / 1e9; }

        public Map<String, Object> statistics() {
            check(done && size > 0 && intervals.length > 0, "No completed full-frame sample");
            long[] sorted = Arrays.copyOf(intervals, size);
            Arrays.sort(sorted);
            double sum = 0;
            for (long value : sorted) sum += value;
            check(Math.abs(sum - (finish - sampleStart)) < 1, "Sample duration must equal all measured intervals");
            double meanMs = sum / size / 1e6;
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("meanFrameMs", meanMs);
            result.put("medianFrameMs", percentile(sorted, 0.5) / 1e6);
            result.put("p95FrameMs", percentile(sorted, 0.95) / 1e6);
            result.put("p99FrameMs", percentile(sorted, 0.99) / 1e6);
            result.put("fps", 1000.0 / meanMs);
            result.put("sampleCount", size);
            result.put("actualSampleSeconds", sampleSeconds());
            result.put("actualWarmupSeconds", warmupSeconds());
            result.put("percentileMethod", "linear interpolation at (n - 1) * p; all intervals retained");
            return result;
        }
    }

    private static double percentile(long[] sorted, double p) {
        double position = (sorted.length - 1) * p;
        int low = (int) position;
        int high = Math.min(low + 1, sorted.length - 1);
        return sorted[low] + (sorted[high] - sorted[low]) * (position - low);
    }

    /** Per-case journal first, then cumulative JSON and CSV. Every file is forced before publication. */
    public static final class Report {
        private final Path directory;
        private final Map<String, Object> metadata;
        private final List<Map<String, Object>> cases = new ArrayList<>();

        public Report(Path directory, Map<String, Object> metadata) throws IOException {
            this.directory = Files.createDirectory(directory);
            this.metadata = metadata;
            flush();
        }

        public void add(Map<String, Object> result) throws IOException {
            cases.add(result);
            flush();
        }

        public void status(String status) throws IOException {
            metadata.put("status", status);
            flush();
        }

        public void flush() throws IOException {
            for (int i = 0; i < cases.size(); i++) {
                Map<String, Object> journal = new LinkedHashMap<>();
                journal.put("run", metadata);
                journal.put("case", cases.get(i));
                publish(directory.resolve(String.format(Locale.ROOT, "case-%02d.json", i + 1)), JSON.toJson(journal));
            }
            Map<String, Object> root = new LinkedHashMap<>(metadata);
            root.put("cases", cases);
            publish(directory.resolve("results.json"), JSON.toJson(root));
            String[] columns = {"profileFilename", "profileSha256", "effect", "hudScale", "status", "validForComparison",
                    "meanFrameMs", "medianFrameMs", "p95FrameMs", "p99FrameMs", "fps", "sampleCount",
                    "requestedWarmupSeconds", "actualWarmupSeconds", "requestedSampleSeconds", "actualSampleSeconds",
                    "requestedDiagnosticSeconds", "actualDiagnosticSeconds", "sourceEnabledWidgetCount",
                    "loadedEnabledWidgetCount", "observedWidgetCount"};
            StringBuilder csv = new StringBuilder("variant,pair,runId,caseIndex,")
                    .append(String.join(",", columns)).append('\n');
            for (int i = 0; i < cases.size(); i++) {
                csv.append(csv(metadata.get("variant"))).append(',').append(csv(metadata.get("pair"))).append(',')
                        .append(csv(metadata.get("runId"))).append(',').append(i + 1);
                for (String column : columns) csv.append(',').append(csv(cases.get(i).get(column)));
                csv.append('\n');
            }
            publish(directory.resolve("results.csv"), csv.toString());
        }
    }

    private static String csv(Object value) {
        return value == null ? "" : '"' + String.valueOf(value).replace("\"", "\"\"") + '"';
    }

    private static void publish(Path path, String text) throws IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer bytes = StandardCharsets.UTF_8.encode(text.endsWith("\n") ? text : text + '\n');
            while (bytes.hasRemaining()) channel.write(bytes);
            channel.force(true);
        }
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void check(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
