package vorga.phazeclient.implement.menu;

import net.minecraft.client.texture.NativeImage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/** Blocking network and cache I/O. Called only by the remote job queues. */
final class PanoramaDownloads {
    private PanoramaDownloads() {}

    static final class Progress {
        private volatile long total = -1;
        private volatile long bytes;
        private volatile boolean cancelled;

        void cancel() { cancelled = true; }

        private void checkActive() throws IOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("panorama download cancelled");
        }

        float fraction() {
            long size = total;
            return size > 0 ? Math.min(1.0F, bytes / (float) size) : 0.0F;
        }
    }

    static NativeImage preview(String token, URI uri, boolean cachedOnly) throws IOException {
        Path cache = PanoramaPreviews.previewCacheFile(token, 0L);
        NativeImage image = PanoramaPreviews.readCachedPreview(cache);
        if (image != null || cachedOnly) return image;
        HttpURLConnection connection = openDownload(uri);
        NativeImage decoded = PanoramaPreviews.readAndClose(connection::disconnect,
                () -> PanoramaPreviews.readImage(connection.getInputStream()));
        return PanoramaPreviews.cachePreview(cache, PanoramaPreviews.prepare(decoded), token);
    }

    static Path archive(Path directory, PanoramaCatalog.Download download, URI uri, Progress progress) throws IOException {
        progress.checkActive();
        Files.createDirectories(directory);
        Path existing = download.existing(directory);
        if (existing != null) return existing;
        progress.checkActive();
        HttpURLConnection connection = openDownload(uri);
        try {
            long total = connection.getContentLengthLong();
            return stage(connection.getInputStream(), total, directory, download, progress);
        } finally {
            connection.disconnect();
        }
    }

    static Path stage(InputStream input, long total, Path directory, PanoramaCatalog.Download download, Progress progress)
            throws IOException {
        Path temporary = null;
        try {
            progress.total = total;
            try (input) {
                progress.checkActive();
                temporary = Files.createTempFile(directory, "panorama-", ".part");
                try (OutputStream output = Files.newOutputStream(temporary)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = input.read(buffer)) >= 0) {
                        progress.checkActive();
                        output.write(buffer, 0, read);
                        progress.bytes += read;
                    }
                }
            }
            if (total >= 0 && total != progress.bytes) throw new IOException("incomplete panorama");
            progress.checkActive();
            return download.publish(temporary, directory);
        } finally {
            PanoramaArchive.discard(temporary);
        }
    }

    private static HttpURLConnection openDownload(URI uri) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("panorama download cancelled");
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        connection.setInstanceFollowRedirects(true);
        connection.setUseCaches(false);
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + status);
            return connection;
        } catch (IOException | RuntimeException error) {
            connection.disconnect();
            throw error;
        }
    }
}
