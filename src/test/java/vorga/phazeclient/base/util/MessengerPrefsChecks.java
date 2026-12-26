package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.config.JsonFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class MessengerPrefsChecks {
    private MessengerPrefsChecks() {}

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory(Path.of("build"), "messenger-prefs-checks-");
        verify(root.resolve("messenger.json"));
        System.out.println("Messenger preferences checks passed");
    }

    private static void verify(Path file) throws IOException {
        String user = "a".repeat(32);
        String partial = "b".repeat(32);
        Path backup = JsonFiles.backup(file);
        MessengerPrefs original = new MessengerPrefs(file);
        original.setNote(user, "первая заметка");
        original.setPointHidden(42L, true);
        original.setDoNotDisturb(true);
        String good = Files.readString(backup);
        Files.writeString(file, "{\"notes\":{\"" + partial + "\":\"not committed\"},\"hiddenPoints\":[1, -2]}");
        MessengerPrefs restored = new MessengerPrefs(file);
        if (!restored.note(user).equals("первая заметка") || !restored.isPointHidden(42L)
                || restored.isPointHidden(1L) || !restored.note(partial).isEmpty()) {
            throw new AssertionError("Invalid preferences must not partially merge with backup data");
        }
        restored.setToasts(false);
        MessengerPrefs reopened = new MessengerPrefs(file);
        if (reopened.toasts() || !reopened.note(user).equals("первая заметка") || !reopened.isPointHidden(42L)
                || !Files.readString(backup).equals(good)) {
            throw new AssertionError("First recovery save must retain the last good backup");
        }
        Files.writeString(file, "{unreadable");
        Files.writeString(backup, "{damaged");
        MessengerPrefs temporary = new MessengerPrefs(file);
        temporary.setToasts(false);
        temporary.setNote(user, "temporary");
        if (temporary.toasts() || !temporary.note(user).equals("temporary") || !Files.readString(file).equals("{unreadable")
                || !Files.readString(backup).equals("{damaged")) {
            throw new AssertionError("User edits remain in memory without overwriting unreadable preferences");
        }
    }
}
