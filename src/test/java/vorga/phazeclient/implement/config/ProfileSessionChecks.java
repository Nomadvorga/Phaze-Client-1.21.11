package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.client.Theme;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

import static vorga.phazeclient.implement.config.JsonFiles.backup;
import static vorga.phazeclient.implement.config.JsonFiles.temporary;

public final class ProfileSessionChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("phaze-profile-session-").toAbsolutePath();
        Object loader = FabricLoader.getInstance();
        Field gameDir = loader.getClass().getDeclaredField("gameDir");
        gameDir.setAccessible(true);
        Object previous = gameDir.get(loader);
        gameDir.set(loader, root);
        try {
            staleWriteAndShutdown(root.resolve("queued"));
            backupConflict(root.resolve("backup"));
            failedPublication(root.resolve("failure"));
            selectionRace(root.resolve("switch"));
            markerRace(root.resolve("marker"));
            missingAndRenamed(root.resolve("missing"));
            startupFailure(root.resolve("prefetch"));
            closeManager(root.resolve("close"));
            migrations();
        } finally {
            gameDir.set(loader, previous);
        }
        System.out.println("Profile session checks passed: " + checks);
    }

    private static final class Session implements AutoCloseable {
        final Module module = new Module("fixture", ModuleCategory.OTHER);
        final ArrayDeque<Runnable> disk = new ArrayDeque<>();
        final ArrayDeque<Runnable> ui = new ArrayDeque<>();
        final ConfigManager manager;
        final Path primary;
        final Path marker;

        Session(Path home) {
            manager = new ConfigManager(home.toFile(), () -> List.of(module), disk::add, Main.menuPreferences(), ui::add);
            primary = file("default");
            marker = home.resolve("Phaze/files/current_config.json");
            manager.loadCurrentConfig();
            manager.enableAutoSave();
        }

        Path file(String name) { return manager.getConfigFile(name).toPath(); }

        void save(int key) {
            module.setKey(key);
            manager.saveCurrentConfig();
        }

        void step() {
            disk.removeFirst().run();
            ui.removeFirst().run();
        }

        @Override public void close() { manager.close(); }
    }

    private static int key(Path path) {
        return JsonFiles.read(path).getAsJsonObject("modules").getAsJsonObject("fixture").get("key").getAsInt();
    }

    private static String marker(Path path) {
        return JsonFiles.read(path).get("current_config").getAsString();
    }

    private static void staleWriteAndShutdown(Path home) throws Exception {
        try (Session a = new Session(home)) {
            a.save(11);
            a.save(22);
            try (Session b = new Session(home)) {
                Path file = b.primary;
                var modified = Files.getLastModifiedTime(file);
                long size = Files.size(file);
                // Change only the primary without changing its size or mtime.
                Files.writeString(file, Files.readString(file).replace("\"key\": 22", "\"key\": 33"));
                Files.setLastModifiedTime(file, modified);
                check(Files.size(file) == size && key(file) == 33, "timestamp fixture");
                Files.writeString(temporary(b.file("conflict-1")), "reserved");
                b.module.setKey(44);
                b.manager.requestAutoSave();
                b.manager.flushIfDirty();
                b.module.setKey(55);
                b.manager.markDirty();
                b.manager.beginShutdown();
                b.disk.removeFirst().run();
                b.disk.removeFirst().run();
                b.manager.saveOnShutdown();
                Path copy = b.file("conflict-2");
                check("conflict-2".equals(b.manager.getRecoveryProfile()) && "default".equals(b.manager.getFailedProfile())
                                && key(copy) == 55 && key(backup(copy)) == 44 && Files.notExists(b.file("conflict-3")),
                        "chained shutdown follows the autosave redirect exactly once");
                check(key(file) == 33 && key(backup(file)) == 11 && marker(b.marker).equals("default")
                                && Files.readString(temporary(b.file("conflict-1"))).equals("reserved"),
                        "foreign primary, backup, marker and reservation survive");
            }
        }
    }

    private static void backupConflict(Path home) throws Exception {
        try (Session a = new Session(home)) {
            a.save(10);
            a.save(20);
            Files.writeString(a.primary, "{bad");
            try (Session b = new Session(home)) {
                check(b.module.getKey() == 10, "backup was applied");
                Files.writeString(backup(b.primary), Files.readString(backup(b.primary)).replace("\"key\": 10", "\"key\": 11"));
                b.save(30);
                b.save(40);
                check(Files.readString(b.primary).equals("{bad") && key(backup(b.primary)) == 11,
                        "recovery must compare the generation it actually applied");
                check(key(b.file("conflict-1")) == 40 && key(backup(b.file("conflict-1"))) == 30,
                        "future edits stay in the same conflict profile");
                check(b.manager.loadConfig("default") && b.module.getKey() == 11, "explicit reload adopts the new backup");
                b.save(50);
                check(key(b.primary) == 50 && key(backup(b.primary)) == 11, "bad primary never replaces good backup");
            }
        }
    }

    private static void failedPublication(Path home) throws Exception {
        try (Session a = new Session(home)) {
            a.save(10);
            Path blocked = Files.createDirectory(temporary(backup(a.primary)));
            a.save(20);
            check(key(a.primary) == 10 && Files.notExists(backup(a.primary)) && Files.isDirectory(blocked),
                    "blocked backup stage cannot publish or consume an unrelated path");
            Files.delete(blocked);
            a.manager.flushNow();
            check(key(a.primary) == 20 && key(backup(a.primary)) == 10, "retry uses the last successful version");
            Files.delete(a.marker);
            Path markerBlock = Files.createDirectory(temporary(a.marker));
            a.save(25);
            check(key(a.primary) == 25 && key(backup(a.primary)) == 20 && Files.notExists(a.marker),
                    "profile commit can succeed before a marker failure");
            Files.delete(markerBlock);
            a.manager.flushNow();
            check(marker(a.marker).equals("default") && key(backup(a.primary)) == 20 && !a.manager.configExists("conflict-1"),
                    "retry neither misclassifies its own commit nor rotates away the good backup");
            try (Session b = new Session(home)) {
                a.save(30);
                b.module.setKey(40);
                b.manager.requestAutoSave();
                Path lock = a.primary.resolveSibling(".profiles.lock");
                Files.delete(lock);
                Files.createDirectory(lock);
                b.manager.flushNow();
                check(key(a.primary) == 30 && !b.manager.configExists("conflict-1")
                        && b.module.getKey() == 40, "lock failure does not fall back to an unlocked write");
                Files.delete(lock);
                b.manager.requestAutoSave();
                b.manager.flushIfDirty();
                b.disk.removeFirst().run();
                b.manager.flushIfDirty();
                check(key(b.file("conflict-1")) == 40 && key(a.primary) == 30, "retry retains local edits and stale baseline");
            }
        }
    }

    private static void selectionRace(Path home) throws Exception {
        try (Session a = new Session(home)) {
            a.save(10);
            a.module.setKey(20);
            a.manager.saveConfig("other");
            a.module.setKey(30);
            a.manager.markDirty();
            var load = a.manager.loadConfigAsync("other");
            a.step();
            Path other = a.file("other");
            Files.writeString(other, Files.readString(other).replace("\"key\": 20", "\"key\": 21"));
            a.step();
            check(!load.join() && key(a.primary) == 10 && a.module.getKey() == 30 && marker(a.marker).equals("default"),
                    "incoming generation must match before publishing either side");
            try (Session b = new Session(home)) {
                b.save(40);
                check(!a.manager.loadConfig("other") && a.module.getKey() == 30 && key(a.primary) == 40
                                && key(a.file("conflict-1")) == 30 && marker(a.marker).equals("default"),
                        "conflicting outgoing save preserves the local state and aborts the switch");
                check(a.manager.loadConfig("other") && a.module.getKey() == 21, "subsequent switch succeeds");
                b.save(50);
                check(marker(a.marker).equals("other") && key(a.primary) == 50,
                        "autosave for another card cannot reclaim the active marker");
            }
        }
    }

    private static void markerRace(Path home) throws Exception {
        try (Session a = new Session(home)) {
            a.save(10);
            a.manager.saveConfig("other");
            var copy = a.manager.createNewConfigAsync();
            a.step();
            a.disk.removeFirst().run();
            try (Session b = new Session(home)) {
                check(b.manager.loadConfig("other"), "second owner selected another profile");
                String marker = Files.readString(a.marker);
                String previous = Files.readString(backup(a.marker));
                a.module.setKey(88);
                a.manager.requestAutoSave();
                a.ui.removeFirst().run();
                a.step();
                a.manager.flushNow();
                check(copy.join() == null && Files.readString(a.marker).equals(marker)
                                && Files.readString(backup(a.marker)).equals(previous) && key(a.primary) == 88,
                        "late rollback and retry cannot restore over a newer marker or its backup");
            }
        }
    }

    private static void missingAndRenamed(Path home) throws Exception {
        try (Session a = new Session(home); Session b = new Session(home)) {
            a.save(11);
            b.save(22);
            check(key(a.primary) == 11 && key(b.file("conflict-1")) == 22, "two first saves cannot overwrite each other");
            try (Session c = new Session(home)) {
                check(a.manager.renameConfig("default", "named"), "first owner renames");
                c.save(33);
                check(Files.notExists(c.primary) && key(c.file("named")) == 11 && key(c.file("conflict-2")) == 33
                                && marker(c.marker).equals("named"), "stale save never recreates a renamed profile");
            }
        }
    }

    private static void startupFailure(Path home) throws Exception {
        try (Session a = new Session(home)) {
            a.save(11);
            Path lock = a.primary.resolveSibling(".profiles.lock");
            Files.delete(lock);
            Files.createDirectory(lock);
            Module module = new Module("fixture", ModuleCategory.OTHER);
            try (var manager = new ConfigManager(home.toFile(), () -> List.of(module), Runnable::run,
                    Main.menuPreferences(), Runnable::run, true)) {
                manager.loadCurrentConfig();
                module.setKey(99);
                Files.delete(lock);
                manager.saveOnShutdown();
                check(key(a.file("recovered-1")) == 99 && key(a.primary) == 11 && marker(a.marker).equals("default"),
                        "unavailable startup storage never makes defaults writable over a real profile");
            }
        }
    }

    private static void closeManager(Path home) throws Exception {
        AtomicInteger snapshots = new AtomicInteger();
        var manager = new ConfigManager(home.toFile(), () -> {
            snapshots.incrementAndGet();
            return List.of();
        }, null, Main.menuPreferences(), Runnable::run, true);
        Field field = ConfigManager.class.getDeclaredField("ownedWriter");
        field.setAccessible(true);
        ExecutorService writer = (ExecutorService) field.get(manager);
        manager.close();
        manager.close();
        manager.loadCurrentConfig();
        manager.enableAutoSave();
        manager.requestAutoSave();
        manager.flushIfDirty();
        manager.saveConfig("late");
        manager.beginShutdown();
        manager.saveOnShutdown();
        check(writer.isTerminated() && snapshots.get() == 0 && !manager.configExists("late")
                        && !manager.configExists("default") && manager.createNewConfig() == null,
                "startup rollback stops the owned writer without a snapshot and rejects late saves");
        try (Session s = new Session(home)) {
            s.save(10);
            s.module.setKey(20);
            s.manager.requestAutoSave();
            s.manager.flushIfDirty();
            var operation = s.manager.createNewConfigAsync();
            s.manager.close();
            s.disk.removeFirst().run();
            s.ui.forEach(Runnable::run);
            check(operation.isDone() && operation.join() == null && s.disk.isEmpty() && key(s.primary) == 10,
                    "borrowed executor jobs and owner callbacks cannot publish after close");
        }
        var finalSave = new ConfigManager(home.toFile(), List::of);
        finalSave.loadCurrentConfig();
        finalSave.beginShutdown();
        finalSave.saveOnShutdown();
        Path file = finalSave.getConfigFile("default").toPath();
        String previous = Files.readString(backup(file));
        finalSave.close();
        finalSave.saveOnShutdown();
        check(((ExecutorService) field.get(finalSave)).isTerminated() && Files.readString(backup(file)).equals(previous),
                "normal teardown joins the owned writer without a second rotation");
    }

    private static void migrations() {
        var input = new JsonObject();
        var values = new JsonObject();
        values.addProperty("Render Other Player Cosmetics", false);
        for (String encoded : List.of("1.00", "2e0")) {
            input.addProperty("settingsVersion", encoded);
            var version = SettingMigrations.forDocument(input);
            check(version == SettingSerializer.forDocument(input).migrations, "shared exact version dispatch");
            JsonObject once = version.settings(Theme.getInstance(), values);
            check(once.get("Hide All Other Cosmetics").getAsBoolean() && values.size() == 1
                            && version.settings(Theme.getInstance(), once).equals(once),
                    "theme migration is idempotent and leaves the source untouched");
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
