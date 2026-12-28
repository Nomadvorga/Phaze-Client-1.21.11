package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static vorga.phazeclient.implement.config.JsonFiles.backup;
import static vorga.phazeclient.implement.config.JsonFiles.temporary;

/** Uses the production reader, writer and lock in separate JDK processes, without a game client. */
public final class ProfileConcurrencyChecks {
    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            worker(Path.of(args[0]), args[1]);
            return;
        }
        Path home = Files.createTempDirectory("phaze-profile-jvms-").toAbsolutePath();
        var storage = new ProfileStorage(home.toFile());
        storage.initialize();
        File target = storage.getConfigFile("default");
        Path primary = target.toPath();
        Path marker = home.resolve("Phaze/files/current_config.json");
        check(storage.save(target, document("initial"), true, true), "seed publication");
        String original = Files.readString(primary);
        String selection = Files.readString(marker);

        // Both writers must have read the same two generations before either is allowed to publish.
        try (Child first = launch(home, "first"); Child second = launch(home, "second")) {
            first.ready();
            second.ready();
            Files.createFile(home.resolve("go"));
            first.finish();
            second.finish();
        }
        Path copy = storage.getConfigFile("conflict-1").toPath();
        check(Set.of(value(primary), value(copy)).equals(Set.of("first", "second")),
                "exactly one publisher wins and both edits are readable");
        check(Files.readString(backup(primary)).equals(original) && Files.readString(marker).equals(selection)
                        && Files.notExists(backup(copy)) && Files.notExists(storage.getConfigFile("conflict-2").toPath()),
                "the stale writer never rotates the winner or claims the marker");
        check(Files.notExists(temporary(primary)) && Files.notExists(temporary(backup(primary))),
                "no live stages after simultaneous publication");

        String winner = Files.readString(primary);
        try (Child interrupted = launch(home, "interrupt")) {
            interrupted.ready();
            check(Files.size(temporary(primary)) > 0, "the writer actually streamed part of a new generation");
            try (var channel = FileChannel.open(primary.resolveSibling(".profiles.lock"), StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                check(lock == null, "the OS lock is held throughout serialization");
            }
            // close forcibly terminates the child inside Gson while the stage is open.
        }
        check(Files.readString(primary).equals(winner) && Files.readString(backup(primary)).equals(original)
                        && Files.exists(temporary(primary)), "a killed JVM leaves both commits intact");
        var next = new ProfileStorage(home.toFile());
        ProfileStorage.Selection read = next.readStartup();
        check(read != null && read.files().primary().document().equals(JsonFiles.read(primary)),
                "the next process reclaims the lock and ignores the partial write");
        next.loaded(primary, read.files().version(), false);
        check(next.save(target, document("after crash"), true, true)
                        && value(primary).equals("after crash") && Files.readString(backup(primary)).equals(winner)
                        && Files.notExists(temporary(primary)), "retry rotates only the last committed generation");
        legacyProcesses(Files.createDirectory(home.resolve("legacy")));
        System.out.println("Separate JVM profile checks passed (.Phaze and .profile)");
    }

    private static void legacyProcesses(Path home) throws Exception {
        Path dir = home.resolve("Phaze/configs");
        Path file = dir.resolve("DEFAULT.profile");
        Path marker = home.resolve("Phaze/files/current_config");
        LegacyProfileStorage storage = new LegacyProfileStorage(dir);
        check(storage.create("DEFAULT", document("initial")), "legacy seed");
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, "DEFAULT");
        String original = Files.readString(file);
        try (Child a = launch(home, "legacy-a"); Child b = launch(home, "legacy-b")) {
            a.ready();
            b.ready();
            Files.createFile(home.resolve("go"));
            a.finish();
            b.finish();
        }
        Path copy = dir.resolve("conflict-1.profile");
        check(Set.of(value(file), value(copy)).equals(Set.of("legacy-a", "legacy-b"))
                        && Files.readString(backup(file)).equals(original) && Files.readString(marker).equals("DEFAULT")
                        && Files.notExists(backup(copy)) && Files.notExists(dir.resolve("conflict-2.profile")),
                "both legacy edits survive and the losing process never rotates the winner or steals selection");
        String winner = Files.readString(file);
        try (Child interrupted = launch(home, "legacy-interrupt")) {
            interrupted.ready();
            check(Files.size(temporary(file)) > 0, "legacy stage streamed to disk");
        }
        check(Files.readString(file).equals(winner) && Files.readString(backup(file)).equals(original)
                && Files.isRegularFile(temporary(file)), "killed legacy writer leaves committed generations intact");
        var next = new LegacyProfileStorage(dir);
        check(next.activate(next.read(next.scan()), false, null) && next.save(document("after crash"))
                        && value(file).equals("after crash") && Files.readString(backup(file)).equals(winner)
                        && Files.notExists(temporary(file)), "next legacy owner replaces the partial stage and rotates the winner");
    }

    private static JsonObject document(String value) {
        JsonObject result = new JsonObject();
        result.add("modules", new JsonObject());
        result.addProperty("test", value);
        return result;
    }

    private static String value(Path path) {
        return JsonFiles.read(path).get("test").getAsString();
    }

    private static void worker(Path home, String id) throws Exception {
        if (id.startsWith("legacy-")) {
            var legacy = new LegacyProfileStorage(home.resolve("Phaze/configs"));
            var selected = legacy.read(legacy.scan());
            check(legacy.activate(selected, false, null), "legacy startup");
            check(legacy.save(workerSnapshot(home, id, selected.primary())), "legacy worker publication");
            return;
        }
        var storage = new ProfileStorage(home.toFile());
        ProfileStorage.Selection selection = storage.readStartup();
        File target = storage.getConfigFile(selection.name());
        storage.loaded(target.toPath(), selection.files().version(), false);
        check(storage.save(target, workerSnapshot(home, id, selection.files().primary().document()), true, true),
                "worker publication");
    }

    private static JsonObject workerSnapshot(Path home, String id, JsonObject initial) throws Exception {
        JsonObject snapshot = document(id);
        Path ready = home.resolve(id + ".ready");
        if (id.endsWith("interrupt")) {
            snapshot.addProperty("padding", "x".repeat(128 * 1024));
            snapshot.addProperty("pause", new PauseDuringWrite(ready));
        } else {
            check(initial.get("test").getAsString().equals("initial"), "same baseline");
            Files.createFile(ready);
            await(home.resolve("go"), null);
        }
        return snapshot;
    }

    /** Gson reaches this number only after flushing the preceding string to the real stage. */
    private static final class PauseDuringWrite extends Number {
        private final Path ready;

        PauseDuringWrite(Path ready) { this.ready = ready; }

        @Override public String toString() {
            try {
                Files.createFile(ready);
                Thread.sleep(30_000);
            } catch (IOException | InterruptedException failure) {
                throw new AssertionError(failure);
            }
            throw new AssertionError("Timed out waiting for forced exit");
        }

        @Override public int intValue() { return 0; }
        @Override public long longValue() { return 0; }
        @Override public float floatValue() { return 0; }
        @Override public double doubleValue() { return 0; }
    }

    private static Child launch(Path home, String id) throws IOException {
        Path folder = Files.createDirectory(home.resolve(id));
        String cp = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().toString().replace('\\', '/'))
                .collect(Collectors.joining(File.pathSeparator));
        // Keep the Windows command line short even with the complete test runtime classpath.
        Path args = Files.writeString(folder.resolve("classpath.args"), "-cp \"" + cp + "\"");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "@" + args, ProfileConcurrencyChecks.class.getName(), home.toString(), id);
        Path log = folder.resolve("worker.log");
        Process process = builder.directory(folder.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        return new Child(process, home.resolve(id + ".ready"), log);
    }

    private record Child(Process process, Path signal, Path log) implements AutoCloseable {
        void ready() throws Exception {
            await(signal, this);
        }

        void finish() throws Exception {
            check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0, "worker failed: " + Files.readString(log));
        }

        @Override public void close() throws Exception {
            if (process.isAlive()) process.destroyForcibly();
            check(process.waitFor(10, TimeUnit.SECONDS), "worker is still running");
        }
    }

    private static void await(Path signal, Child child) throws Exception {
        long start = System.nanoTime();
        while (Files.notExists(signal)) {
            if (child != null && !child.process.isAlive()) throw new AssertionError(Files.readString(child.log));
            check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(30), "timeout waiting for " + signal);
            Thread.sleep(10);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
