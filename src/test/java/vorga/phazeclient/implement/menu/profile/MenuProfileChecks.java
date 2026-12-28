package vorga.phazeclient.implement.menu.profile;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.implement.config.JsonFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Exercise the menu's real public operations with independent module state per client. */
public final class MenuProfileChecks {
    private static int checks;

    private static final class Client {
        final Module module = new Module("fixture", ModuleCategory.OTHER);
        final TextSetting text = new TextSetting("text", "Text", "").setText("default");
        final MenuProfileManager menu;

        Client(Path directory) {
            module.setup(text);
            menu = new MenuProfileManager(directory, () -> List.of(module));
            menu.ensureInitialized();
        }

        void edit(int key, String value) {
            module.setKey(key);
            text.setText(value);
        }

        boolean matches(String name, int key, String value) {
            return menu.getActiveProfile().equals(name) && module.getKey() == key && text.getText().equals(value);
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("phaze-menu-profiles-");
        race(root.resolve("race/configs"));
        migration(root.resolve("migration/configs"));
        stagedStartup(root.resolve("stages/configs"));
        changedWhileApplying(root.resolve("apply/configs"));
        System.out.println("Menu profile adapter checks passed: " + checks);
    }

    private static void race(Path dir) throws IOException {
        Client a = new Client(dir);
        a.edit(20, "original");
        a.menu.saveCurrentProfile();
        String second = a.menu.createNewProfile();
        check("new-profile1".equals(second) && a.menu.renameProfile(second, "My game"), "new card");
        a.edit(30, "alternate");
        check(a.menu.selectProfile("DEFAULT") && a.matches("DEFAULT", 20, "original"), "switch and save old state");
        Client b = new Client(dir);
        check(b.matches("DEFAULT", 20, "original") && b.menu.getProfiles().equals(List.of("DEFAULT", "My game")),
                "second client loaded the same bytes");
        a.edit(40, "winner");
        a.menu.saveCurrentProfile();
        b.edit(50, "C++ / 100%%");
        check(!b.menu.selectProfile("My game") && b.matches("conflict-1", 50, "C++ / 100%%"),
                "stale switch keeps local values and owns a separate card");
        check(text(dir, "DEFAULT").equals("winner") && text(dir, "conflict-1").equals("C++ / 100%%")
                && text(dir, "My_game").equals("alternate"), "each card contains its own values");
        b.edit(51, "retry");
        b.menu.saveCurrentProfile();
        check(text(dir, "conflict-1").equals("retry") && new Client(dir).matches("DEFAULT", 40, "winner"),
                "subsequent save updates the separate copy without stealing the startup marker");
        check(b.menu.selectProfile("My_game") && b.matches("My game", 30, "alternate")
                && b.menu.selectProfile("my game") && !a.menu.deleteProfile("My game"),
                "case and space aliases preserve current selection");
        check(b.menu.deleteProfile("conflict-1") && !b.menu.deleteProfile("DEFAULT"), "protected default");
        check(Files.notExists(dir.resolveSibling("files/current_config.json")), "legacy selection stays separate");
    }

    private static void migration(Path dir) throws IOException {
        Path file = Files.createDirectories(dir).resolve("DEFAULT.profile");
        String bare = "{\"fixture\":{\"bind\":44,\"text\":\"one%%two++three\"}}";
        Files.writeString(file, bare);
        Client a = new Client(dir);
        check(a.matches("DEFAULT", 44, "one two/three") && Files.readString(file).equals(bare), "bare v1 profile");
        a.edit(45, "%%literal++");
        a.menu.saveCurrentProfile();
        check(new Client(dir).matches("DEFAULT", 45, "%%literal++") && Files.readString(JsonFiles.backup(file)).equals(bare),
                "v2 literal text and original v1 backup");
        Files.writeString(file, "{\"modules\":{\"fixture\":{\"bind\":\"invalid\"}}}");
        Client restored = new Client(dir);
        check(restored.matches("DEFAULT", 44, "one two/three"), "invalid bind falls back before module changes");
        restored.menu.saveCurrentProfile();
        check(Files.readString(JsonFiles.backup(file)).equals(bare) && new Client(dir).matches("DEFAULT", 44, "one two/three"),
                "semantically invalid primary never replaces the good backup");
    }

    private static void stagedStartup(Path dir) throws IOException {
        Files.createDirectories(dir);
        Path marker = Files.createDirectories(dir.resolveSibling("files")).resolve("current_config");
        Path stage = dir.resolve("My_game.profile.tmp");
        String intact = "{\"profileName\":\"My game\",\"modules\":{\"fixture\":{\"bind\":61,\"text\":\"resumed\"}}}";
        Files.writeString(stage, intact);
        Files.writeString(marker, "My game");
        Client restored = new Client(dir);
        check(restored.matches("My game", 61, "resumed") && Files.notExists(stage)
                && Files.readString(dir.resolve("My_game.profile")).equals(intact), "recover a lone .profile.tmp");
        Path interrupted = dir.resolve("DEFAULT.profile.tmp");
        String partial = "{\"modules\":";
        Files.writeString(interrupted, partial);
        Files.writeString(marker, "DEFAULT");
        Client waiting = new Client(dir);
        check(waiting.menu.getProfiles().contains("My game") && Files.readString(marker).equals("DEFAULT"),
                "a broken startup card must not auto-select another one");
        waiting.menu.saveCurrentProfile();
        check(Files.notExists(dir.resolve("DEFAULT.profile")) && Files.readString(interrupted).equals(partial),
                "an uninitialized menu never replaces an interrupted save");
        check(waiting.menu.selectProfile("My game") && waiting.matches("My game", 61, "resumed")
                && Files.readString(marker).equals("My game") && Files.readString(interrupted).equals(partial),
                "an explicit selection can leave a broken startup card without writing to it");
        waiting.edit(62, "updated");
        waiting.menu.saveCurrentProfile();
        check(new Client(dir).matches("My game", 62, "updated") && Files.readString(interrupted).equals(partial),
                "successful recovery owns only the selected card on the next save and restart");
    }

    private static void changedWhileApplying(Path dir) throws IOException {
        Client a = new Client(dir);
        a.edit(41, "target");
        String name = a.menu.createNewProfile();
        check(a.menu.selectProfile("DEFAULT"), "leave target");
        a.edit(42, "unchanged");
        Path target = dir.resolve(name + ".profile");
        String changed = Files.readString(target).replace("target", "external");
        Module.setGlobalStateChangeListener(module -> {
            if (module != a.module || module.getKey() != 41) return;
            try {
                Files.writeString(target, changed);
                a.menu.saveCurrentProfile(); // A synchronous setting callback must not save a half-applied snapshot.
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        });
        try {
            check(!a.menu.selectProfile(name) && a.matches("DEFAULT", 42, "unchanged"),
                    "mid-apply replacement rolls back visible state");
        } finally {
            Module.setGlobalStateChangeListener(null);
        }
        check(text(dir, name).equals("external") && text(dir, "DEFAULT").equals("default")
                && Files.readString(dir.resolveSibling("files/current_config")).equals("DEFAULT"),
                "no partial save or wrong marker from a reentrant callback");
        check(a.menu.selectProfile(name) && a.matches(name, 41, "external") && text(dir, "DEFAULT").equals("unchanged"),
                "retry reads the new generation");
    }

    private static String text(Path dir, String name) {
        JsonObject root = JsonFiles.readLegacyProfile(dir.resolve(name + ".profile"));
        return root.getAsJsonObject("modules").getAsJsonObject("fixture").get("text").getAsString();
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks++;
    }
}
