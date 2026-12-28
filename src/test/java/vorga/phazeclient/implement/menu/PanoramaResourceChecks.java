package vorga.phazeclient.implement.menu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Explicit client queue. No game instance, GPU or timing sleeps. */
public final class PanoramaResourceChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        previewOwnership();
        changeDuringDecode();
        closeBeforePublish();
        closeDuringDecode();
        closeDuringInstall();
        failuresAndPriority();
        System.out.println("Panorama resource checks passed: " + checks);
    }

    private static void previewOwnership() throws Exception {
        var streams = new AtomicInteger();
        var releases = new AtomicInteger();
        AutoCloseable pixels = releases::incrementAndGet;
        try (var image = PanoramaPreviews.readAndClose(streams::incrementAndGet, () -> pixels)) {
            check(image == pixels && streams.get() == 1 && releases.get() == 0,
                    "preview ownership transfers only after the source closes");
        }
        var failure = new IOException("close failed");
        try {
            PanoramaPreviews.readAndClose(() -> { throw failure; }, () -> pixels);
            throw new AssertionError("source close failure was ignored");
        } catch (IOException expected) {
            check(expected == failure && releases.get() == 2, "failed close releases the undelivered preview once");
        }
        var decodeFailure = new IOException("decode failed");
        try {
            PanoramaPreviews.readAndClose(() -> { throw failure; }, () -> { throw decodeFailure; });
            throw new AssertionError("decode failure was ignored");
        } catch (IOException expected) {
            check(expected == decodeFailure && expected.getSuppressed().length == 1
                            && expected.getSuppressed()[0] == failure && releases.get() == 2,
                    "decoder error stays primary and no unowned pixels are released");
        }
    }

    private static void changeDuringDecode() throws Exception {
        var dir = Files.createTempDirectory("phaze-panorama-");
        var archive = dir.resolve("test.zip");
        try {
            try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                for (int i = 0; i < 6; i++) {
                    zip.putNextEntry(new ZipEntry("panorama_" + i + ".png"));
                    zip.closeEntry();
                }
            }
            var catalog = new PanoramaCatalog();
            var initial = catalog.scan(dir).getFirst();
            var releases = new AtomicInteger();
            AutoCloseable pixels = releases::incrementAndGet;
            check(initial.readIfUnchanged(() -> pixels) == pixels && releases.get() == 0, "stable archive transfers ownership");
            pixels.close();
            var stale = initial.readIfUnchanged(() -> {
                Files.setLastModifiedTime(archive, FileTime.fromMillis(Files.getLastModifiedTime(archive).toMillis() + 5000));
                return pixels;
            });
            check(stale == null && releases.get() == 2, "replacement discards decoded data");
            check(initial.readIfUnchanged(() -> { throw new AssertionError("stale decode"); }) == null, "skip stale input");
            var next = catalog.scan(dir).getFirst();
            check(next.stamp() != initial.stamp(), "new revision uses its own preview key");
            try {
                next.readIfUnchanged(() -> { Files.delete(archive); return pixels; });
                throw new AssertionError("missing archive must fail revision check");
            } catch (NoSuchFileException expected) {
                check(releases.get() == 3, "failed revision check releases data");
            }
        } finally {
            Files.deleteIfExists(archive);
            Files.deleteIfExists(dir);
        }
    }

    private static void closeBeforePublish() throws Exception {
        var client = new ClientQueue();
        try (var jobs = new PanoramaJobs(() -> client)) {
            var releases = new AtomicInteger();
            var pending = jobs.submit(() -> 1, value -> { throw new AssertionError("late upload"); },
                    value -> releases.incrementAndGet(), false);
            var queued = jobs.submit(() -> 2, value -> { throw new AssertionError("cancelled upload"); });
            var unlocked = queued.completion().thenApply(ok -> !Thread.holdsLock(jobs));
            Runnable late = client.take();
            jobs.close();
            late.run();
            check(!pending.completion().getNow(true) && !queued.completion().getNow(true), "pending and queued cancelled");
            check(unlocked.getNow(false) && releases.get() == 1, "cancel outside monitor, release pending data once");
            check(!jobs.submit(() -> 3, value -> {}).accepted(), "shutdown rejects new jobs");
        }
    }

    private static void closeDuringDecode() throws Exception {
        var client = new ClientQueue();
        try (var jobs = new PanoramaJobs(() -> client)) {
            var started = new CountDownLatch(1);
            var resume = new CompletableFuture<Integer>();
            var released = new CompletableFuture<Integer>();
            var job = jobs.submit(() -> {
                started.countDown();
                return resume.join(); // A decoder that returns despite interruption.
            }, value -> { throw new AssertionError("late decode published"); }, released::complete, true);
            check(started.await(5, TimeUnit.SECONDS), "decode started");
            jobs.close();
            resume.complete(42);
            check(!job.completion().getNow(true) && released.get(5, TimeUnit.SECONDS) == 42 && client.tasks.isEmpty(),
                    "worker releases late result without posting a client callback");
        }
    }

    private static void closeDuringInstall() throws Exception {
        var client = new ClientQueue();
        try (var jobs = new PanoramaJobs(() -> client)) {
            var releases = new AtomicInteger();
            var upload = jobs.submit(() -> 1, value -> {
                check(!Thread.holdsLock(jobs), "installation can acquire registry lock safely");
                jobs.close();
                check(releases.get() == 0, "shutdown preserves borrowed pixels during installation");
            }, value -> {
                check(!Thread.holdsLock(jobs), "release outside monitor");
                releases.incrementAndGet();
            }, true);
            var result = upload.completion().thenApply(ok -> ok && releases.get() == 1 && !Thread.holdsLock(jobs));
            client.take().run();
            check(result.getNow(false), "started upload finishes outside monitor after release");
        }
    }

    private static void failuresAndPriority() throws Exception {
        var client = new ClientQueue();
        var attempts = new AtomicInteger();
        Executor rejectFirst = task -> {
            if (attempts.getAndIncrement() == 0) throw new RejectedExecutionException("test");
            client.execute(task);
        };
        try (var jobs = new PanoramaJobs(() -> rejectFirst)) {
            var released = new AtomicInteger();
            var rejected = jobs.submit(() -> 0, value -> { throw new AssertionError("rejected upload"); },
                    value -> released.incrementAndGet(), true);
            check(!rejected.completion().get(5, TimeUnit.SECONDS) && released.get() == 1, "rejected upload releases data");
            var order = new ArrayList<Integer>();
            var failed = jobs.submit(() -> 1, value -> { throw new IllegalStateException("test"); },
                    value -> released.incrementAndGet(), false);
            var normal = jobs.submit(() -> 2, order::add);
            var urgent = jobs.submit(() -> 3, order::add, value -> {}, true);
            client.take().run();
            check(!failed.completion().getNow(true) && released.get() == 2, "failed upload releases data");
            client.take().run();
            client.take().run();
            check(urgent.completion().getNow(false) && normal.completion().getNow(false) && order.equals(List.of(3, 2)),
                    "queue recovers and preserves urgent priority");
        }
    }

    private static final class ClientQueue implements Executor {
        final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable command) { tasks.add(command); }
        Runnable take() throws InterruptedException {
            Runnable task = tasks.poll(5, TimeUnit.SECONDS);
            if (task == null) throw new AssertionError("missing client callback");
            return task;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
