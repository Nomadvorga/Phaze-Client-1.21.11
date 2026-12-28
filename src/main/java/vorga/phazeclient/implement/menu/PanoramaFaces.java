package vorga.phazeclient.implement.menu;

import net.minecraft.client.texture.NativeImage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.zip.ZipFile;

/** Owns the CPU copy only until PanoramaJobs publishes or cancels its upload. */
final class PanoramaFaces implements AutoCloseable {
    private final NativeImage[] faces = new NativeImage[6];
    private int size = Integer.MAX_VALUE;

    private PanoramaFaces() { }

    int size() { return size; }
    NativeImage face(int index) { return faces[index]; }

    /** Open the ZIP only once. Transform CPU pixels before handing the six GPU-ready faces to the client. */
    static PanoramaFaces decode(Path path) throws IOException {
        PanoramaFaces result = new PanoramaFaces();
        NativeImage[] faces = result.faces;
        try (ZipFile zip = new ZipFile(path.toFile())) {
            for (int i = 0; i < faces.length; i++) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("panorama decode cancelled");
                String name = "panorama_" + i + ".png";
                var entry = PanoramaArchive.findEntryIgnoreCase(zip, name);
                if (entry == null) throw new IOException("missing " + name);
                try (var input = zip.getInputStream(entry)) {
                    faces[i] = NativeImage.read(input);
                    result.size = Math.min(result.size, Math.min(faces[i].getWidth(), faces[i].getHeight()));
                }
            }
            int size = result.size;
            if (size < 1) throw new IOException("empty panorama face");
            for (int i = 0; i < faces.length; i++) {
                NativeImage source = faces[i];
                int left = (source.getWidth() - size) / 2;
                int top = (source.getHeight() - size) / 2;
                faces[i] = null;
                try (source) {
                    faces[i] = new NativeImage(source.getFormat(), size, size, false);
                    source.copyRect(faces[i], left, top, 0, 0, size, size, false, true);
                }
            }
            return result;
        } catch (IOException | RuntimeException | Error failure) {
            result.close();
            throw failure;
        }
    }

    @Override public void close() {
        for (int i = 0; i < faces.length; i++) {
            if (faces[i] != null) faces[i].close();
            faces[i] = null;
        }
    }
}
