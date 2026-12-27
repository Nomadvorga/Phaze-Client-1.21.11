package vorga.phazeclient.api.system.cache;

import com.google.gson.Gson;
import vorga.phazeclient.api.system.font.msdf.FontData;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Random;

public final class StartupCacheChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("phaze-startup-cache-checks-");
        try {
            StartupCache cache = new StartupCache(root.resolve("cache"), "build-a");
            byte[] data = "prepared asset data".repeat(100).getBytes(StandardCharsets.UTF_8);
            check(cache.read("font", "source-a") == null, "cold miss");
            cache.write("font", "source-a", data);
            check(Arrays.equals(cache.read("font", "source-a"), data), "lossless warm hit");
            check(Arrays.equals(new StartupCache(cache.directory(), "build-a").read("font", "source-a"), data),
                    "new cache instance restores persisted data");
            byte[] before = Files.readAllBytes(cache.file("font"));
            var stamp = Files.getLastModifiedTime(cache.file("font"));
            for (int i = 0; i < 10; i++) check(Arrays.equals(cache.read("font", "source-a"), data), "repeat hit");
            check(Arrays.equals(before, Files.readAllBytes(cache.file("font")))
                    && stamp.equals(Files.getLastModifiedTime(cache.file("font"))), "hits never rewrite entries");
            check(cache.read("font", "source-b") == null, "resource change invalidates");
            StartupCache changed = new StartupCache(cache.directory(), "build-b");
            check(changed.read("font", "source-a") == null, "code change invalidates");
            changed.write("font", "source-a", new byte[]{9, 8, 7});
            check(Arrays.equals(changed.read("font", "source-a"), new byte[]{9, 8, 7}), "new build replaces data");
            try (var files = Files.list(cache.directory())) { check(files.count() == 1, "one file per logical asset"); }
            for (int length : new int[]{0, 1, 7, before.length - 1}) {
                Files.write(cache.file("font"), Arrays.copyOf(before, length));
                check(cache.read("font", "source-a") == null, "truncated entry is a miss");
            }
            byte[] broken = before.clone();
            broken[broken.length - 5] ^= 0x55;
            Files.write(cache.file("font"), broken);
            check(cache.read("font", "source-a") == null, "corrupt entry is a miss");
            cache.write("font", "source-a", data);
            check(Arrays.equals(cache.read("font", "source-a"), data), "corrupt cache regenerates");
            check(cache.hits() == 12 && cache.misses() == 7, "cache counters include all requests");
            byte[] version = before.clone();
            version[7] ^= 1;
            Files.write(cache.file("font"), version);
            check(cache.read("font", "source-a") == null, "format version invalidates");
            try (var output = new java.io.DataOutputStream(Files.newOutputStream(cache.file("font")))) {
                output.writeInt(0x50485A43); output.writeInt(1);
                output.writeUTF("build-a"); output.writeUTF("source-a");
                output.writeInt(StartupCache.MAX_ENTRY_BYTES + 1); output.writeLong(0);
            }
            check(cache.read("font", "source-a") == null, "declared oversized payload is rejected before allocation");
            long writes = cache.writes();
            cache.write("oversized", "source-a", new byte[StartupCache.MAX_ENTRY_BYTES + 1]);
            check(cache.writes() == writes && !Files.exists(cache.file("oversized")), "entry size bound enforced");

            Path blocked = root.resolve("not-a-directory");
            Files.writeString(blocked, "occupied");
            StartupCache unavailable = new StartupCache(blocked, "build");
            unavailable.write("asset", "source", data);
            check(unavailable.read("asset", "source") == null && unavailable.writes() == 0, "unwritable path is harmless");
            StartupCache bounded = new StartupCache(root.resolve("bounded"), "build", 2048);
            byte[] random = new byte[1000];
            for (int i = 0; i < 10; i++) {
                new Random(i).nextBytes(random);
                bounded.write("asset-" + i, "source", random);
            }
            check(size(bounded.directory()) <= 2048, "disk budget enforced");
            bounded.write("compressible", "source", new byte[4096]);
            check(bounded.writes() >= 10, "compressible payload fits stored budget");
            Path previews = Files.createDirectories(bounded.directory().resolve("panoramas"));
            Files.write(previews.resolve("old-preview.png"), new byte[3000]);
            bounded.trim();
            check(size(bounded.directory()) <= 2048, "panorama previews share the total budget");
            try (var files = Files.walk(bounded.directory())) {
                check(files.noneMatch(path -> path.toString().endsWith(".tmp")), "atomic writes clean up temporary files");
            }
            StartupCache tiny = new StartupCache(root.resolve("tiny"), "build", 1);
            tiny.write("rejected", "source", data);
            try (var files = Files.list(tiny.directory())) {
                check(files.findAny().isEmpty() && tiny.writes() == 0, "over-budget writes leave no temporary files");
            }
            Files.writeString(tiny.directory().resolve("unrelated.txt"), "keep");
            Files.write(tiny.directory().resolve("cache.phc"), new byte[42]);
            tiny.trim();
            check(Files.readString(tiny.directory().resolve("unrelated.txt")).equals("keep")
                    && !Files.exists(tiny.directory().resolve("cache.phc")), "eviction only handles known asset entries");
            StartupCache disabled = new StartupCache(root.resolve("disabled"), "build", 0);
            disabled.write("asset", "source", data);
            check(!Files.exists(disabled.directory()), "zero budget writes nothing");
            check(!cache.file("../../outside").toString().contains(".."), "logical names cannot escape cache");
            for (String font : new String[]{"bold", "medium", "minecraft-ascii-ttf-msdf"}) {
                Path source = Path.of("src/main/resources/assets/minecraft/msdf", font + ".json");
                FontData parsed = new Gson().fromJson(Files.readString(source), FontData.class);
                byte[] binary = parsed.encode();
                check(Arrays.equals(binary, FontData.decode(binary).encode()), "font binary round trip: " + font);
                try { FontData.decode(Arrays.copyOf(binary, binary.length - 1)); throw new AssertionError("Truncated font accepted"); }
                catch (IOException expected) { checks++; }
                byte[] trailing = Arrays.copyOf(binary, binary.length + 1);
                try { FontData.decode(trailing); throw new AssertionError("Trailing font bytes accepted"); }
                catch (IOException expected) { checks++; }
            }
            System.out.println("Startup cache checks passed: " + checks);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static long size(Path root) throws IOException {
        try (var files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).mapToLong(path -> {
                try { return Files.size(path); } catch (IOException error) { throw new RuntimeException(error); }
            }).sum();
        }
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
        checks++;
    }
}
