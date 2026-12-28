package vorga.phazeclient.implement.features.modules.chat;

import io.github.imurx.arboard.Clipboard;
import io.github.imurx.arboard.ImageData;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.system.MemoryUtil;
import vorga.phazeclient.api.system.logging.FailureNotice;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.WorkerShutdown;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Vanilla owns the screenshot and may close it immediately after the capture callback. */
public final class ScreenshotClipboard {
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), task -> {
                Thread thread = new Thread(task, "Phaze-Screencopy");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.DiscardOldestPolicy()) {
        @Override protected void terminated() {
            if (clipboard != null) {
                clipboard.close();
                clipboard = null;
            }
        }
    };
    private static final AtomicLong LAST_WRITE = new AtomicLong();
    private static long lastError;
    private static Clipboard clipboard;
    private static boolean nativeUnavailable;

    private ScreenshotClipboard() {}

    public static void shutdown() {
        WorkerShutdown.stop(WORKER);
    }

    record Snapshot(int width, int height, byte[] rgba) {
        static Snapshot capture(NativeImage image) {
            int width = image.getWidth(), height = image.getHeight();
            if (image.getFormat() != NativeImage.Format.RGBA || image.imageId() == 0L) {
                throw new IllegalArgumentException("Expected an open RGBA screenshot");
            }
            byte[] rgba = new byte[Math.multiplyExact(Math.multiplyExact(width, height), 4)];
            MemoryUtil.memByteBuffer(image.imageId(), rgba.length).get(rgba);
            return new Snapshot(width, height, rgba);
        }
    }

    static void copy(NativeImage image, Consumer<Text> receiver) {
        if (WORKER.isShutdown() || image == null || image.getWidth() <= 0 || image.getHeight() <= 0) return;
        long now = System.currentTimeMillis(), previous = LAST_WRITE.get();
        if (now - previous < 250L || !LAST_WRITE.compareAndSet(previous, now)) return;
        Snapshot shot = Snapshot.capture(image);
        // Serialize access to the native handle. Only the newest pending shot matters for the clipboard.
        WORKER.execute(() -> publish(shot, receiver));
    }

    private static void publish(Snapshot shot, Consumer<Text> receiver) {
        try {
            if (WORKER.isShutdown()) return;
            if (!nativeUnavailable) {
                try {
                    if (clipboard == null) clipboard = new Clipboard();
                    ImageData data = new ImageData(shot.width(), shot.height(), shot.rgba());
                    try { clipboard.setImage(data); }
                    finally { data.close(); }
                    return;
                } catch (LinkageError unavailable) {
                    nativeUnavailable = true;
                }
            }
            if (!WORKER.isShutdown() && !copyViaWindowsBridge(shot)) {
                report(receiver, Lang.t("alert.screencopy.bridge_unavailable"));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException | LinkageError failure) {
            report(receiver, Lang.t("alert.screencopy.failed") + failure.getClass().getSimpleName());
        }
    }

    private static void report(Consumer<Text> receiver, String message) {
        long now = System.currentTimeMillis();
        if (WORKER.isShutdown() || receiver == null || now - lastError < 3000L) return;
        lastError = now;
        receiver.accept(Text.literal(message).formatted(Formatting.RED));
    }

    private static boolean copyViaWindowsBridge(Snapshot shot) throws IOException, InterruptedException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) return false;
        Path temp = Files.createTempFile("phaze_screencopy_", ".png");
        try (NativeImage image = new NativeImage(shot.width(), shot.height(), false)) {
            MemoryUtil.memByteBuffer(image.imageId(), shot.rgba().length).put(shot.rgba());
            image.writeTo(temp);
            String p = temp.toAbsolutePath().toString().replace("'", "''");
            String script =
                    "$path='" + p + "'; " +
                    "Add-Type -AssemblyName PresentationCore; " +
                    "$fs=[System.IO.File]::OpenRead($path); " +
                    "try { " +
                    "$dec=[System.Windows.Media.Imaging.PngBitmapDecoder]::new($fs,[System.Windows.Media.Imaging.BitmapCreateOptions]::PreservePixelFormat,[System.Windows.Media.Imaging.BitmapCacheOption]::OnLoad); " +
                    "[System.Windows.Clipboard]::SetImage($dec.Frames[0]); " +
                    "} finally { $fs.Close() }";
            Process proc = new ProcessBuilder("powershell.exe", "-NoProfile", "-STA", "-Command", script)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            try {
                return proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0;
            } finally {
                if (proc.isAlive()) proc.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
            }
        } finally {
            try { Files.deleteIfExists(temp); }
            catch (IOException | SecurityException cleanup) { FailureNotice.SCREENSHOT_CLEANUP.warnOnce(cleanup); }
        }
    }
}
