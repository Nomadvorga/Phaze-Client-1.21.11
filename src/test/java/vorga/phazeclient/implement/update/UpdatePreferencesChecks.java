package vorga.phazeclient.implement.update;

import java.nio.file.Files;
import java.nio.file.Path;

/** Checks persisted notice choices across restarts and installed client versions. */
public final class UpdatePreferencesChecks {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("phaze-update-preferences-");
        Path file = directory.resolve("updates.json");
        try {
            UpdatePreferences preferences = new UpdatePreferences(file, "1.2");
            check(!preferences.isIgnored("1.21"), "fresh installations show available updates");
            preferences.ignore("1.21");
            check(preferences.isIgnored("1.21"), "the selected release is suppressed");

            UpdatePreferences restarted = new UpdatePreferences(file, "1.2");
            check(restarted.isIgnored("1.21"), "suppression survives a client restart");
            check(restarted.isIgnored("1.22"), "suppression lasts until installing a new client version");

            UpdatePreferences upgraded = new UpdatePreferences(file, "1.21");
            check(!upgraded.isIgnored("1.22"), "installing a different client version restores notices");
            check(!new UpdatePreferences(file, "1.21").isIgnored("1.22"),
                    "cleared suppression stays cleared after restarting the upgraded client");
            check(!new UpdatePreferences(file, "1.2").isIgnored("1.22"),
                    "an old suppression is not resurrected by a later downgrade");

            Files.writeString(file, "{\"ignoredVersion\":\"1.21\"}");
            check(new UpdatePreferences(file, "1.2").isIgnored("1.21"),
                    "existing per-release preferences are retained when migrating");
            check(new UpdatePreferences(file, "1.2").isIgnored("1.22"),
                    "migrated preferences persist for the installed version");
            check(!new UpdatePreferences(file, "1.21").isIgnored("1.22"),
                    "migrated preferences expire after installation of a new version");
            Files.writeString(file, "{\"ignoredVersion\":\"1.21\"}");
            check(!new UpdatePreferences(file, "1.21").isIgnored("1.22"),
                    "a legacy preference does not suppress notices if its release is already installed");
        } finally {
            Files.deleteIfExists(file.resolveSibling("updates.json.tmp"));
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
        System.out.println("Update preferences checks passed: persistence, restart, client upgrade and migration");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
