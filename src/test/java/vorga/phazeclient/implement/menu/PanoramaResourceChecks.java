package vorga.phazeclient.implement.menu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipOutputStream;

/** Explicit client queue. No game instance, GPU or timing sleeps. */
public final class PanoramaResourceChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        previewOwnership();
        changeDuringDecode();
        distinctTextureIds();
        downloadCollision();
        transientResourceFailures();
        boundedRetries();
        closeBeforePublish();
        closeDuringDecode();
        closeDuringInstall();
        parallelPreviews();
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

    private static void writeArchive(Path archive) throws IOException {
        writeArchive(archive, 0);
    }

    private static void writeArchive(Path archive, int firstFace) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            for (int i = firstFace; i < 6; i++) {
                zip.putNextEntry(new ZipEntry("panorama_" + i + ".png"));
                zip.closeEntry();
            }
        }
    }

    private static void changeDuringDecode() throws Exception {
        var dir = Files.createTempDirectory("phaze-panorama-");
        var archive = dir.resolve("test.zip");
        try {
            writeArchive(archive);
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

    private static void distinctTextureIds() throws Exception {
        var dir = Files.createTempDirectory("phaze-panorama-ids-");
        var left = dir.resolve("!~.zip");
        var right = dir.resolve("#@.zip");
        try {
            writeArchive(left);
            writeArchive(right);
            var entries = new PanoramaCatalog().scan(dir);
            check(entries.size() == 2 && entries.getFirst().id().hashCode() == entries.getLast().id().hashCode(),
                    "two archive names collapse to the same sanitized stem and Java hash");
            var first = PanoramaTextures.local(entries.getFirst().id());
            var second = PanoramaTextures.local(entries.getLast().id());
            var restored = PanoramaTextures.local(new PanoramaCatalog().scan(dir).getFirst().id());
            check(!first.cubeBase.equals(second.cubeBase), "distinct ZIPs must not share a cube");
            check(!first.previewId.equals(second.previewId), "distinct ZIPs must not share a preview");
            check(first.cubeBase.equals(restored.cubeBase), "rescanning preserves the cube ID");
            check(first.previewId.equals(restored.previewId), "rescanning preserves the preview ID");
        } finally {
            Files.deleteIfExists(left);
            Files.deleteIfExists(right);
            Files.deleteIfExists(dir);
        }
    }

    private static void downloadCollision() throws Exception {
        var dir = Files.createTempDirectory("phaze-download-");
        var primary = dir.resolve("chateau.zip");
        var first = dir.resolve("chateau (Phaze 1).zip");
        var second = dir.resolve("chateau (Phaze 2).zip");
        var pending = dir.resolve("download.part");
        try {
            var download = new PanoramaCatalog.Download("chateau.zip");
            var catalog = new PanoramaCatalog();
            writeArchive(primary, 1); // A valid ZIP, but missing panorama_0.png.
            byte[] original = Files.readAllBytes(primary);
            check(catalog.scan(dir).isEmpty() && download.existing(dir) == null,
                    "an invalid namesake must not block the download");
            Files.writeString(pending, "bad response");
            try {
                download.publish(pending, dir);
                throw new AssertionError("invalid download published");
            } catch (ZipException expected) {
                check(Files.notExists(first), "validate downloaded data before publication");
            }
            writeArchive(pending);
            Files.writeString(first, "concurrent import");
            var published = download.publish(pending, dir);
            check(published.equals(second) && Files.notExists(pending), "skip occupied names on publication");
            check(Arrays.equals(Files.readAllBytes(primary), original) && Files.readString(first).equals("concurrent import"),
                    "both user files survive a competing publication");
            var entries = catalog.scan(dir);
            String id = PanoramaCatalog.idForArchiveName(published.getFileName().toString());
            check(entries.size() == 1 && entries.getFirst().id().equals(id), "select the actual published name");
            var restored = new PanoramaCatalog.Download("chateau.zip");
            var fresh = new PanoramaCatalog().scan(dir).getFirst();
            check(id.equals(restored.installedId(Set.of(fresh.id()))) && published.equals(restored.existing(dir)),
                    "rediscover the alternate ZIP across a restart without redownloading");
            check(restored.installedId(Set.of("custom:chateau (2).zip", "custom:castle (phaze 2).zip")) == null,
                    "unrelated imports do not hide the download");
        } finally {
            Files.deleteIfExists(pending);
            Files.deleteIfExists(second);
            Files.deleteIfExists(first);
            Files.deleteIfExists(primary);
            Files.deleteIfExists(dir);
        }
    }

    private static void transientResourceFailures() throws Exception {
        var dir = Files.createTempDirectory("phaze-retry-");
        var archive = dir.resolve("test.zip");
        var client = new ClientQueue();
        var clock = new AtomicLong();
        var retry = new PanoramaJobs.Retry(clock::get);
        var releases = new AtomicInteger();
        record Pixels(AtomicInteger releases) implements AutoCloseable {
            @Override public void close() { releases.incrementAndGet(); }
        }
        try (var jobs = new PanoramaJobs(() -> client)) {
            writeArchive(archive);
            var catalog = new PanoramaCatalog();
            var entry = catalog.scan(dir).getFirst();
            var locked = retry.track(jobs.submit(() -> entry.<Pixels>readIfUnchanged(() -> {
                throw new IOException("temporarily locked");
            }), pixels -> { throw new AssertionError("installed missing pixels"); }, Pixels::close, true));
            client.take().run();
            clock.set(999);
            check(!locked.getNow(true) && !retry.ready(false) && !retry.ready(true), "debounce failed read");
            clock.set(1000);
            check(retry.ready(false), "retry the same archive after a transient read failure");
            var failed = retry.track(jobs.submit(() -> entry.readIfUnchanged(() -> new Pixels(releases)),
                    pixels -> { throw new IllegalStateException("temporary upload failure"); }, Pixels::close, true));
            client.take().run();
            clock.set(2999);
            check(!failed.getNow(true) && !retry.ready(false) && releases.get() == 1, "back off after failed upload");
            clock.set(3000);
            check(retry.ready(false) && catalog.scan(dir).getFirst() == entry, "retry without a new archive revision");
            var installed = retry.track(jobs.submit(() -> entry.readIfUnchanged(() -> new Pixels(releases)),
                    pixels -> check(releases.get() == 1, "retry installs live pixels"), Pixels::close, true));
            client.take().run();
            check(installed.getNow(false) && releases.get() == 2, "successful retry releases the second resource");
        } finally {
            Files.deleteIfExists(archive);
            Files.deleteIfExists(dir);
        }
    }

    private static void boundedRetries() {
        var clock = new AtomicLong();
        var preview = new PanoramaJobs.Retry(clock::get);
        var faces = new PanoramaJobs.Retry(clock::get);
        var failed = new PanoramaJobs.Submission<>(true, CompletableFuture.completedFuture(false));
        preview.track(new PanoramaJobs.Submission<>(false, CompletableFuture.completedFuture(false)));
        check(!preview.ready(false) && faces.ready(false), "a full preview queue does not throttle faces");
        for (long time : new long[] {1000, 2000, 4000}) {
            clock.set(time);
            check(preview.ready(false), "allow three accepted attempts despite queue pressure");
            preview.track(failed);
        }
        clock.set(7999);
        check(!preview.ready(true), "manual retry still observes the cooldown");
        clock.set(8000);
        check(!preview.ready(false) && preview.ready(true), "only explicit selection retries an exhausted resource");
        clock.set(100_000);
        check(!preview.ready(false) && faces.ready(false), "permanent errors cannot loop on rescan");
        preview.track(new PanoramaJobs.Submission<>(true, CompletableFuture.completedFuture(true)));
        preview.track(failed);
        clock.addAndGet(1000);
        check(preview.ready(false), "success resets the resource retry budget");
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

    private static void parallelPreviews() throws Exception {
        var client = new ClientQueue();
        var reads = new AtomicInteger();
        var releases = new AtomicInteger();
        var uploads = new AtomicInteger();
        try (var jobs = new PanoramaJobs(() -> client, 2, "Test previews")) {
            var tasks = new ArrayList<CompletableFuture<Boolean>>();
            for (int i = 0; i < 4; i++) {
                tasks.add(jobs.submit(reads::incrementAndGet, value -> uploads.incrementAndGet(),
                        value -> releases.incrementAndGet(), false).completion());
            }
            var first = client.take();
            var second = client.take();
            check(reads.get() == 2 && releases.get() == 0, "paused client bounds both preview workers");
            first.run();
            var third = client.take();
            check(reads.get() == 3 && uploads.get() == 1 && releases.get() == 1, "one upload frees one slot");
            jobs.close();
            second.run();
            third.run();
            check(tasks.stream().allMatch(CompletableFuture::isDone)
                            && tasks.stream().filter(task -> task.getNow(false)).count() == 1,
                    "shutdown completes all accepted previews, even queued jobs");
            check(reads.get() == 3 && releases.get() == 3 && uploads.get() == 1,
                    "late callbacks cannot upload or release pending previews twice");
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
