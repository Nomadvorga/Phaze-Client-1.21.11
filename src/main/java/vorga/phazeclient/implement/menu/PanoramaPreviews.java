package vorga.phazeclient.implement.menu;

import net.minecraft.client.texture.NativeImage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.system.cache.ClientAssetCache;
import vorga.phazeclient.mixins.NativeImageGetColorInvoker;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** CPU pixels only. The job owns returned images until publication or cancellation. */
final class PanoramaPreviews {
    private static final Logger LOG = LoggerFactory.getLogger(PanoramaPreviews.class);

    private PanoramaPreviews() {}

    @FunctionalInterface
    interface Decoder<T> {
        T read() throws IOException;
    }

    /** A failed close prevents the caller from receiving even a successfully decoded image. */
    static <T extends AutoCloseable> T readAndClose(Closeable source, Decoder<T> decoder) throws IOException {
        T image = null;
        try (source) {
            image = decoder.read();
            return image;
        } catch (IOException | RuntimeException | Error failure) {
            if (image != null) {
                try {
                    image.close();
                } catch (Exception cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    static NativeImage readImage(InputStream input) throws IOException {
        return readAndClose(input, () -> NativeImage.read(input));
    }

    static NativeImage readLocal(PanoramaCatalog.Entry archive, String token) throws Exception {
        Path cache = previewCacheFile(token, archive.stamp());
        NativeImage cached = archive.readIfUnchanged(() -> readCachedPreview(cache));
        if (cached != null) return cached;
        NativeImage decoded = archive.readIfUnchanged(() -> {
            ZipFile zip = new ZipFile(archive.path().toFile());
            return readAndClose(zip, () -> readArchive(zip));
        });
        return decoded == null ? null : cachePreview(cache, decoded, token);
    }

    static NativeImage cachePreview(Path cache, NativeImage image, String token) {
        try {
            writeCachedPreview(cache, image, token);
            return image;
        } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
        }
    }

    static NativeImage readArchive(ZipFile zip) throws IOException {
        ZipEntry icon = PanoramaArchive.findEntryIgnoreCase(zip, "icon.png");
        if (icon != null) {
            try {
                NativeImage image = readImage(zip.getInputStream(icon));
                if (image.getWidth() > 1 && image.getHeight() > 1) return prepare(image);
                image.close();
            } catch (IOException | IllegalArgumentException invalidIcon) {
                LOG.debug("Cannot decode optional panorama icon, using first face", invalidIcon);
            }
        }
        ZipEntry face = PanoramaArchive.findEntryIgnoreCase(zip, "panorama_0.png");
        if (face == null) throw new IOException("missing panorama_0.png");
        return prepare(readImage(zip.getInputStream(face)));
    }

    static NativeImage prepare(NativeImage source) {
        return downscaleSquare(cropToSquare(source), PREVIEW_CACHE_SIZE);
    }

    static final int PREVIEW_CACHE_SIZE = 256;
    private static Path previewCacheDirectory() {
        return ClientAssetCache.get().directory().resolve("panoramas");
    }

    static Path previewCacheFile(String token, long stamp) {
        return previewCacheDirectory().resolve(token + "_v2_" + ClientAssetCache.get().build()
                + "_" + Long.toHexString(stamp) + ".png");
    }

    private static void deleteCacheFile(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException error) {
            LOG.debug("Cannot remove panorama cache file {}", path, error);
        }
    }

    static NativeImage readCachedPreview(Path cacheFile) {
        if (!Files.isRegularFile(cacheFile)) {
            return null;
        }
        try {
            NativeImage cached = readImage(Files.newInputStream(cacheFile));
            if (cached.getWidth() == cached.getHeight() && cached.getWidth() <= PREVIEW_CACHE_SIZE) return cached;
            cached.close();
            deleteCacheFile(cacheFile);
            return null;
        } catch (IOException | RuntimeException error) {
            LOG.debug("Discarding unreadable panorama preview {}", cacheFile, error);
            deleteCacheFile(cacheFile);
            return null;
        }
    }

    static void writeCachedPreview(Path cacheFile, NativeImage image, String token) {
        Path temporary = null;
        try {
            Files.createDirectories(cacheFile.getParent());
            temporary = Files.createTempFile(cacheFile.getParent(), "preview-", ".tmp");
            image.writeTo(temporary);
            try {
                Files.move(temporary, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, cacheFile, StandardCopyOption.REPLACE_EXISTING);
            }
            try (var stream = Files.list(cacheFile.getParent())) {
                stream.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().startsWith(token + "_v2_"))
                        .filter(path -> !path.equals(cacheFile))
                        .forEach(PanoramaPreviews::deleteCacheFile);
            }
            ClientAssetCache.get().trim();
        } catch (IOException | RuntimeException error) {
            LOG.debug("Cannot cache panorama preview {}", cacheFile, error);
        } finally {
            if (temporary != null) deleteCacheFile(temporary);
        }
    }

    static NativeImage downscaleSquare(NativeImage source, int target) {
        int size = Math.min(source.getWidth(), source.getHeight());
        if (size <= target) {
            return source;
        }
        NativeImage out = null;
        try {
            out = new NativeImage(target, target, false);
            NativeImageGetColorInvoker reader = (NativeImageGetColorInvoker) (Object) source;
            // Partition the full extent even for sizes such as 511 -> 256.
            for (int y = 0; y < target; y++) {
                int top = y * size / target;
                int bottom = (y + 1) * size / target;
                for (int x = 0; x < target; x++) {
                    long a = 0L, b = 0L, g = 0L, r = 0L;
                    int left = x * size / target;
                    int right = (x + 1) * size / target;
                    int blockPixels = (right - left) * (bottom - top);
                    for (int sy = top; sy < bottom; sy++) {
                        for (int sx = left; sx < right; sx++) {
                            int color = reader.phaze$invokeGetColor(sx, sy);
                            a += (color >>> 24) & 0xFF;
                            b += (color >>> 16) & 0xFF;
                            g += (color >>> 8) & 0xFF;
                            r += color & 0xFF;
                        }
                    }
                    out.setColor(x, y, (int) ((a / blockPixels) << 24
                            | (b / blockPixels) << 16
                            | (g / blockPixels) << 8
                            | (r / blockPixels)));
                }
            }
            source.close();
            return out;
        } catch (RuntimeException | Error failure) {
            source.close();
            if (out != null) out.close();
            throw failure;
        }
    }

    static NativeImage cropToSquare(NativeImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int size = Math.max(1, Math.min(width, height));
        if (width == size && height == size) {
            return image;
        }
        int offsetX = Math.max(0, (width - size) / 2);
        int offsetY = Math.max(0, (height - size) / 2);
        try (image) {
            NativeImage square = new NativeImage(size, size, false);
            try {
                image.copyRect(square, offsetX, offsetY, 0, 0, size, size, false, false);
                return square;
            } catch (RuntimeException | Error failure) {
                square.close();
                throw failure;
            }
        }
    }
}
