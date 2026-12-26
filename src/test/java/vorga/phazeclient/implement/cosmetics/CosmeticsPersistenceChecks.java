package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonObject;
import vorga.phazeclient.implement.config.JsonFiles;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class CosmeticsPersistenceChecks {
    private static int checks;

    public static void main(String[] args) throws IOException {
        Path directory = Files.createTempDirectory("phaze-cosmetics-");
        try {
            settingsRecovery(directory);
            modelPublication(directory);
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("Cosmetics persistence checks passed: " + checks);
    }

    private static void settingsRecovery(Path directory) throws IOException {
        Path file = directory.resolve("settings.json");
        Path backup = directory.resolve("settings.json.bak");
        var settings = new CosmeticsState.SettingsFile();
        JsonObject first = new JsonObject();
        first.addProperty("selectedWing", "None");
        JsonObject second = new JsonObject();
        second.addProperty("selectedWing", "angel_wings");
        check(settings.read(file) == null, "no settings on first launch");
        check(settings.write(file, first) && first.equals(settings.read(file)), "first save");
        check(settings.write(file, second) && second.equals(settings.read(file)), "second save");
        check(first.equals(JsonFiles.read(backup)), "previous settings backed up");
        Files.writeString(file, "{");
        check(first.equals(settings.read(file)), "recover malformed settings");
        check(settings.write(file, second) && first.equals(JsonFiles.read(backup)), "do not rotate a corrupt file");
        Files.delete(file);
        check(first.equals(settings.read(file)), "recover missing settings");
        Files.delete(backup);
        Files.writeString(file, "{");
        check(settings.read(file) == null && !settings.write(file, second) && Files.readString(file).equals("{"),
                "do not overwrite settings when both reads fail");
    }

    private static void modelPublication(Path directory) throws IOException {
        Path model = directory.resolve("known-model.bbmodel");
        Files.writeString(model, "old");
        try {
            CosmeticsState.BundledModel.install(new InputStream() {
                @Override public int read() throws IOException { throw new IOException("interrupted extraction"); }
            }, model);
            throw new AssertionError("failed extraction reported success");
        } catch (IOException expected) {
            check(Files.readString(model).equals("old"), "preserve existing model on failure");
        }
        CosmeticsState.BundledModel.install(new ByteArrayInputStream("new".getBytes(StandardCharsets.UTF_8)), model);
        check(Files.readString(model).equals("new"), "publish complete model");
        try (var files = Files.list(directory)) {
            check(files.noneMatch(path -> path.toString().endsWith(".tmp")), "clean up temporary files");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
