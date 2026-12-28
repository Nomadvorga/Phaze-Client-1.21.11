package vorga.phazeclient.implement.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** Stage beside the destination. A failed import must not publish or overwrite a user's ZIP. */
final class PanoramaArchive {
    private static final Logger LOG = LoggerFactory.getLogger(PanoramaArchive.class);

    private PanoramaArchive() {}

    static void importFile(Path source, Path target) throws IOException {
        Path pending = Files.createTempFile(target.getParent(), "panorama-", ".part");
        try {
            Files.copy(source, pending, StandardCopyOption.REPLACE_EXISTING);
            publish(pending, target);
        } finally {
            discard(pending);
        }
    }

    static void publish(Path pending, Path target) throws IOException {
        validate(pending);
        Files.move(pending, target);
    }

    static void discard(Path pending) {
        if (pending == null) return;
        try {
            Files.deleteIfExists(pending);
        } catch (IOException | SecurityException error) {
            LOG.debug("Could not remove temporary panorama file", error);
        }
    }

    static void validate(Path archivePath) throws IOException {
        try (ZipFile zip = new ZipFile(archivePath.toFile())) {
            for (int i = 0; i < 6; i++) {
                if (findEntryIgnoreCase(zip, "panorama_" + i + ".png") == null) {
                    throw new ZipException("missing panorama_" + i + ".png");
                }
            }
        }
    }

    static ZipEntry findEntryIgnoreCase(ZipFile zip, String entryName) {
        String target = entryName.toLowerCase(Locale.ROOT);
        return zip.stream()
                .filter(entry -> !entry.isDirectory())
                .filter(entry -> entry.getName().toLowerCase(Locale.ROOT).equals(target))
                .findFirst()
                .orElse(null);
    }
}
