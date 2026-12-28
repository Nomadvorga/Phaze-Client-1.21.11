package vorga.phazeclient.implement.menu;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Exercises real ZIP and PNG data without a network connection, game instance or GPU. */
public final class PanoramaArchiveChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        byte[] archive = archive();
        Path root = Files.createTempDirectory("phaze-archive-");
        try {
            downloads(root, archive);
            imports(root, archive);
            presets();
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("Panorama archive checks passed: " + checks);
    }

    private static void downloads(Path root, byte[] archive) throws Exception {
        Path directory = Files.createDirectory(root.resolve("downloads"));
        var download = new PanoramaCatalog.Download("chateau.zip");
        for (int failure = 0; failure < 3; failure++) {
            var progress = new PanoramaDownloads.Progress();
            int mode = failure;
            var input = new ByteArrayInputStream(archive) {
                @Override public void close() throws IOException {
                    super.close();
                    if (mode == 1) throw new IOException("response close failed");
                    if (mode == 2) progress.cancel();
                }
            };
            try {
                PanoramaDownloads.stage(input, archive.length + (mode == 0 ? 1 : 0), directory, download, progress);
                throw new AssertionError("incomplete, failed or cancelled transfer was published");
            } catch (IOException expected) {
                try (var paths = Files.list(directory)) {
                    check(paths.findAny().isEmpty(), "failed transfer leaves no ZIP or staging file");
                }
            }
        }
        var progress = new PanoramaDownloads.Progress();
        Path published = PanoramaDownloads.stage(new ByteArrayInputStream(archive), archive.length, directory, download, progress);
        check(progress.fraction() == 1 && published.equals(directory.resolve("chateau.zip")), "progress and publication");
        try (var faces = PanoramaFaces.decode(published)) {
            check(faces.size() == 4, "common face size");
            for (int i = 0; i < 6; i++) {
                check(faces.face(i).getColorArgb(0, 0) == color(i, i + 1, i + 3)
                                && faces.face(i).getColorArgb(3, 3) == color(i, i + 4, i),
                        "mixed-case face names, centered crop and vertical flip");
            }
        }
        try (var zip = new ZipFile(published.toFile()); var preview = PanoramaPreviews.readArchive(zip)) {
            check(preview.getWidth() == 4 && preview.getHeight() == 4 && preview.getColorArgb(0, 0) == color(0, 1, 0),
                    "first-face preview keeps upright orientation");
        }
    }

    private static void imports(Path root, byte[] archive) throws Exception {
        Path directory = root.resolve("imports");
        Path source = Files.write(root.resolve("Forest.ZIP"), archive);
        Path invalid = Files.writeString(root.resolve("bad.zip"), "invalid");
        var catalog = new PanoramaCatalog();
        var first = catalog.importArchives(directory, List.of(source, invalid));
        check(first.ids().equals(List.of("custom:forest.zip")) && first.entries().size() == 1,
                "only valid ZIPs become custom presets");
        var second = catalog.importArchives(directory, List.of(source));
        check(second.ids().equals(List.of("custom:forest (2).zip")) && second.entries().size() == 2,
                "same-name import preserves the first file");
        var original = first.entries().getFirst();
        try (var jobs = new PanoramaJobs(() -> Runnable::run)) {
            var descriptor = new CustomPanoramaDescriptor(original, jobs);
            check(descriptor.getId().equals("custom:forest.zip") && descriptor.displayName().equals("Forest"),
                    "normalized profile ID and original display name");
            descriptor.close(null);
            descriptor.close(null);
            check(descriptor.textures.closed() && !descriptor.prepareSelection(null).getNow(true)
                            && !descriptor.prepareCube(null) && !descriptor.hasPreviewTexture(),
                    "closed descriptor ignores deferred work and can be retired twice");
        }
        Files.setLastModifiedTime(original.path(), FileTime.fromMillis(
                Files.getLastModifiedTime(original.path()).toMillis() + 5000));
        check(!original.deleteIfUnchanged() && Files.exists(original.path()), "stale deletion protects replacement");
        check(catalog.scan(directory).stream().filter(item -> item.id().equals(original.id()))
                .findFirst().orElseThrow().deleteIfUnchanged(), "fresh deletion succeeds");
    }

    private static void presets() {
        var presets = PanoramaRemoteCatalog.PRESETS;
        check(presets.size() == 19 && presets.stream().map(PanoramaRemoteCatalog.Preset::id).distinct().count() == 19
                        && presets.getFirst().id().equals("remote:chateau")
                        && presets.getLast().id().equals("remote:mc_1_21_11"), "ordered remote IDs");
        for (var preset : presets) {
            String archive = preset.archiveUri().toString();
            check(archive.endsWith("/" + preset.archiveName())
                            && preset.previewUri().toString().equals(archive.replace(".zip", "-preview.png")),
                    "preview and archive point to the same release asset");
        }
        try (var jobs = new PanoramaJobs(() -> Runnable::run)) {
            var remote = new RemotePanoramaDescriptor(presets.getFirst(), jobs, jobs);
            remote.updateInstalled(Set.of("custom:chateau (phaze 2).zip"));
            check(remote.isDownloaded(), "alternate download hides the matching card");
            remote.updateInstalled(Set.of());
            check(!remote.isDownloaded(), "deletion exposes the remote card again");
            remote.close(null);
            remote.activate(null);
            check(!remote.isDownloading(), "closed remote rejects activation");
        }
    }

    private static byte[] archive() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < 6; i++) {
                zip.putNextEntry(new ZipEntry("Panorama_" + i + ".PNG"));
                var image = new BufferedImage(6 + i * 2, 4 + i * 2, BufferedImage.TYPE_INT_ARGB);
                for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                    image.setRGB(x, y, color(i, x, y));
                }
                ImageIO.write(image, "png", zip);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static int color(int i, int x, int y) {
        return 0xff000000 | i << 16 | x << 8 | y;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
