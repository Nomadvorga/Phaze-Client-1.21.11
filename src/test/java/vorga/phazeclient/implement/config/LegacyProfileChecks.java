package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;

import static vorga.phazeclient.implement.config.JsonFiles.backup;
import static vorga.phazeclient.implement.config.JsonFiles.temporary;

/** Transactions for the legacy flat profile adapter, independent of the running game. */
public final class LegacyProfileChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("phaze-legacy-session-");
        sameLengthAndTime(root.resolve("content"));
        switchedDuringDecode(root.resolve("switch"));
        renameAndDelete(root.resolve("cards"));
        extensions(root.resolve("extensions"));
        backups(root.resolve("recovery"));
        protectedStages(root.resolve("stages"));
        markerFailure(root.resolve("marker"));
        applyFailure();
        System.out.println("Legacy profile checks passed: " + checks);
    }

    private static JsonObject snapshot(String value) {
        JsonObject root = new JsonObject();
        root.add("modules", new JsonObject());
        root.addProperty("settingsVersion", 2);
        root.addProperty("value", value);
        return root;
    }

    private static LegacyProfileStorage open(Path dir) {
        var session = new LegacyProfileStorage(dir);
        var picked = session.read(session.scan());
        check(picked != null && session.activate(picked, picked.primary() == null, null), "startup");
        return session;
    }

    private static LegacyProfileStorage seed(Path dir) throws Exception {
        LegacyProfileStorage session = new LegacyProfileStorage(dir);
        check("DEFAULT".equals(session.scan()) && session.names().isEmpty(), "empty directory");
        check(session.create("DEFAULT", snapshot("seed")) && session.create("My game", snapshot("card")),
                "initial cards");
        Files.writeString(Files.createDirectories(dir.resolveSibling("files")).resolve("current_config"), "DEFAULT");
        return open(dir);
    }

    private static String value(Path file) {
        return JsonFiles.readLegacyProfile(file).get("value").getAsString();
    }

    private static void sameLengthAndTime(Path root) throws Exception {
        Path dir = root.resolve("configs"), main = dir.resolve("DEFAULT.profile");
        var owner = seed(dir);
        String before = Files.readString(main);
        FileTime time = Files.getLastModifiedTime(main);
        Files.writeString(main, before.replace("seed", "next"));
        Files.setLastModifiedTime(main, time);
        Files.writeString(backup(dir.resolve("conflict-1.profile")), "{}");
        Files.writeString(temporary(dir.resolve("conflict-2.profile")), "{}");
        check(owner.save(snapshot("local")) && "conflict-3".equals(owner.activeName()), "changed bytes, same size/time");
        Path copy = dir.resolve("conflict-3.profile");
        check(value(main).equals("next") && value(copy).equals("local") && Files.notExists(backup(main)),
                "first writer remains intact and reserved names are skipped");
        check(owner.save(snapshot("more")) && value(copy).equals("more") && value(backup(copy)).equals("local")
                && Files.readString(root.resolve("files/current_config")).equals("DEFAULT"), "follow redirected saves");
        Files.writeString(backup(copy), "{}");
        check(owner.save(snapshot("last")) && owner.activeName().equals("conflict-4")
                && value(copy).equals("more"), "backup-only change also forces a conflict");
    }

    private static void switchedDuringDecode(Path root) throws Exception {
        Path dir = root.resolve("configs"), main = dir.resolve("DEFAULT.profile");
        Path marker = root.resolve("files/current_config");
        var owner = seed(dir);
        var first = owner.read("My game");
        Files.writeString(marker, "other");
        check(!owner.activate(first, false, snapshot("local")) && value(main).equals("seed")
                && Files.readString(marker).equals("other"), "marker changed during decode");
        var second = owner.read("My game");
        Path other = dir.resolve("My_game.profile");
        Files.writeString(other, Files.readString(other).replace("card", "edit"));
        check(!owner.activate(second, false, snapshot("local")) && value(main).equals("seed")
                && value(other).equals("edit"), "incoming generation changed during decode");
        var third = owner.read("My game");
        Files.writeString(main, Files.readString(main).replace("seed", "next"));
        check(!owner.activate(third, false, snapshot("local")) && value(main).equals("next")
                && value(dir.resolve("conflict-1.profile")).equals("local")
                && owner.activeName().equals("conflict-1") && Files.readString(marker).equals("other"),
                "outgoing conflict aborts switch and owns a separate copy");
        check(owner.activate(owner.read("My_game"), false, snapshot("retry")) && owner.activeName().equals("My game")
                && Files.readString(marker).equals("My game") && value(dir.resolve("conflict-1.profile")).equals("retry"),
                "explicit retry revalidates both profiles and selects the displayed label");
        check(!owner.delete("My_game") && !owner.delete("default"), "cannot delete active or default using aliases");
    }

    private static void renameAndDelete(Path root) throws Exception {
        Path dir = root.resolve("configs");
        var waiting = seed(dir);
        var writer = open(dir);
        check(!writer.create("My_game", snapshot("alias")) && !writer.rename("DEFAULT", "my_GAME"),
                "label and file name are one card");
        check(writer.activate(writer.read("My game"), false, snapshot("first")), "activate second card");
        check(!waiting.rename("My game", "other") && !waiting.delete("My_game"), "another owner selected the card");
        check(writer.save(snapshot("updated")) && writer.activate(writer.read("DEFAULT"), false, snapshot("again")),
                "save and leave the second card");
        check(!waiting.rename("My game", "other") && !waiting.delete("My_game"), "stale catalog version after deselect");
        var current = open(dir);
        Path marker = root.resolve("files/current_config");
        Path file = dir.resolve("My_game.profile"), renamed = dir.resolve("With_spaces.profile");
        String oldBackup = Files.readString(backup(file));
        check(current.rename("My_game", "With spaces") && Files.notExists(file) && Files.notExists(backup(file))
                && value(renamed).equals("again") && Files.readString(backup(renamed)).equals(oldBackup)
                && Files.readString(marker).equals("DEFAULT"), "inactive rename carries both generations");
        check(current.delete("With_spaces") && ProfileFiles.vacant(renamed), "delete both generations");
        check(current.rename("DEFAULT", "Main profile") && Files.readString(marker).equals("Main profile")
                && current.activeName().equals("Main profile") && current.save(snapshot("after rename")),
                "active rename advances the baseline and plain-text marker");
        check(waiting.save(snapshot("late")) && waiting.activeName().equals("conflict-1")
                && Files.notExists(dir.resolve("DEFAULT.profile")), "late save never revives the old name");
        check(open(dir).activeName().equals("Main profile"), "restart preserves spaced label");
        Files.writeString(temporary(backup(dir.resolve("new-profile1.profile"))), "{}");
        check("new-profile2".equals(current.createNext(snapshot("new"))) && open(dir).activeName().equals("new-profile2"),
                "new name skips an occupied backup stage");
    }

    private static void extensions(Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("configs"));
        Path file = dir.resolve("DEFAULT.profile");
        String bare = """
                {"bossbar_tweaker":{"Scale":2,"Y Offset":1,"Hide Bossbar":true,"future":null},
                 "other":{"unknown":true},"tag":"source","hudoptimizer":{}}
                """;
        Files.writeString(file, bare);
        var owner = open(dir);
        var current = snapshot("converted");
        current.getAsJsonObject("modules").add("bossbar_tweaker", JsonParser.parseString("{\"hud_scale\":2}"));
        check(owner.save(current) && Files.readString(backup(file)).equals(bare), "rotation retains the original bytes");
        JsonObject modules = JsonFiles.readLegacyProfile(file).getAsJsonObject("modules");
        JsonObject boss = modules.getAsJsonObject("bossbar_tweaker");
        check(boss.get("future").isJsonNull() && !boss.has("Scale") && !boss.has("Y Offset") && !boss.has("Hide Bossbar")
                        && !modules.has("hudoptimizer") && modules.getAsJsonObject("other").get("unknown").getAsBoolean(),
                "bare root retains unknown settings, not retired migrations");
        JsonObject wrapped = JsonFiles.readLegacyProfile(file);
        wrapped.add("extension", JsonParser.parseString("{\"nested\":null}"));
        Files.writeString(file, wrapped.toString());
        var again = open(dir);
        check(again.save(current) && again.save(current) && JsonFiles.readLegacyProfile(file).equals(wrapped),
                "wrapped root retains explicit nulls across two rotations");
        check(again.create("copy", current) && !JsonFiles.readLegacyProfile(dir.resolve("copy.profile")).has("extension")
                && !current.has("profileName"), "a clean snapshot does not import another profile's extensions");
    }

    private static void backups(Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("configs")), file = dir.resolve("DEFAULT.profile");
        String good = snapshot("backup").toString();
        Files.writeString(temporary(backup(file)), good);
        var rescued = open(dir);
        check(value(file).equals("backup") && Files.notExists(temporary(backup(file))), "recover a lone valid backup stage");
        check(rescued.save(snapshot("before corruption")), "rotate the rescued file");
        Files.writeString(file, "{malformed");
        var fromBackup = open(dir);
        check(!fromBackup.rename("DEFAULT", "invalid") && fromBackup.save(snapshot("repaired"))
                        && value(file).equals("repaired") && Files.readString(backup(file)).equals(good),
                "invalid primary is never promoted over a usable backup");
        var semantic = new LegacyProfileStorage(dir);
        check(semantic.activate(semantic.read(semantic.scan()), true, null) && semantic.save(snapshot("fixed settings"))
                        && Files.readString(backup(file)).equals(good),
                "failed setting preparation protects a semantically valid backup too");
        Files.delete(file);
        var only = open(dir);
        check(only.save(snapshot("restored")) && value(file).equals("restored")
                && Files.readString(backup(file)).equals(good), "backup-only startup");
    }

    private static void protectedStages(Path root) throws Exception {
        Path dir = root.resolve("configs"), file = dir.resolve("DEFAULT.profile");
        var owner = seed(dir);
        String future = "{\"settingsVersion\":37,\"modules\":{}}";
        for (Path stage : List.of(temporary(file), temporary(backup(file)))) {
            Files.writeString(stage, future);
            check(!owner.save(snapshot("unsafe")) && !owner.rename("DEFAULT", "other")
                    && Files.readString(stage).equals(future) && value(file).equals("seed"), "preserve newer stage");
            Files.delete(stage);
        }
        Files.writeString(backup(file), future);
        check(owner.read("DEFAULT") == null && !owner.rename("DEFAULT", "unsafe")
                && owner.save(snapshot("detached")) && owner.activeName().equals("conflict-1")
                && Files.readString(backup(file)).equals(future) && value(file).equals("seed"), "newer backup is protected");
        Files.delete(backup(file));
        Files.createDirectory(backup(file));
        check(owner.read("DEFAULT") == null, "I/O errors are not missing files");
        Path other = dir.resolve("My_game.profile");
        Files.writeString(temporary(other), future);
        check(!owner.delete("My game") && value(other).equals("card"), "destructive operations preserve pending stages");
    }

    private static void markerFailure(Path root) throws Exception {
        Path dir = root.resolve("configs");
        var owner = seed(dir);
        var target = owner.read("My game");
        Path marker = root.resolve("files/current_config");
        Files.delete(marker);
        Files.createDirectory(marker);
        check(owner.createNext(snapshot("new")) == null && ProfileFiles.vacant(dir.resolve("new-profile1.profile"))
                && owner.activeName().equals("DEFAULT"), "marker failure rolls back exclusive creation");
        check(!owner.rename("DEFAULT", "failed") && !owner.activate(target, false, snapshot("outgoing"))
                && ProfileFiles.vacant(dir.resolve("failed.profile")) && value(dir.resolve("DEFAULT.profile")).equals("seed"),
                "unreadable marker cannot detach the selected file");
        Files.delete(marker);
        Files.writeString(marker, "DEFAULT");
        check("new-profile1".equals(owner.createNext(snapshot("retry"))), "retry reuses the rolled back name");
        check(Files.notExists(root.resolve("files/current_config.json")), "never writes the main profile marker");
    }

    private static void applyFailure() {
        var events = new ArrayList<String>();
        Runnable apply = () -> {
            events.add("apply");
            ConfigEffects.afterApply(() -> events.add("effect"));
        };
        Runnable rollback = () -> {
            events.add("rollback");
            ConfigEffects.afterApply(() -> events.add("rollback effect"));
        };
        check(!ConfigEffects.applyAndCommit(apply, rollback, () -> false) && events.equals(List.of("apply", "rollback")),
                "failed switch restores settings and discards both sets of effects");
        events.clear();
        try {
            ConfigEffects.applyAndCommit(() -> {
                apply.run();
                throw new IllegalStateException("partial");
            }, rollback, () -> { throw new AssertionError("unexpected disk commit"); });
            throw new AssertionError("lost apply failure");
        } catch (IllegalStateException expected) {
            check(events.equals(List.of("apply", "rollback")), "partial application has no visible side effects");
        }
        events.clear();
        check(ConfigEffects.applyAndCommit(apply, rollback, () -> events.add("commit"))
                && events.equals(List.of("apply", "commit", "effect")), "effects run after successful commit only");
    }

    private static void check(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
        checks++;
    }
}
