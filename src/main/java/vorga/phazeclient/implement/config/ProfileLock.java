package vorga.phazeclient.implement.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/** One short disk transaction per profile directory. Never unlink the lock or lock a replaceable generation. */
final class ProfileLock {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileLock.class);
    // Even closing a second channel to the same file can drop this JVM's lock on some platforms.
    private static final ReentrantLock LOCAL = new ReentrantLock();
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(2);

    private ProfileLock() {}

    static <T> T run(Path directory, T failure, Supplier<T> transaction) {
        long start = System.nanoTime();
        if (LOCAL.isHeldByCurrentThread()) throw new IllegalStateException("Nested profile lock");
        try {
            if (!LOCAL.tryLock(TIMEOUT, TimeUnit.NANOSECONDS)) throw new IOException("Local profile writer busy");
            try {
                Files.createDirectories(directory);
                try (FileChannel channel = FileChannel.open(directory.resolve(".profiles.lock"), CREATE, WRITE)) {
                    while (true) {
                        try (FileLock lock = channel.tryLock()) {
                            if (lock != null) return transaction.get();
                        }
                        if (System.nanoTime() - start >= TIMEOUT) throw new IOException("Profile writer busy");
                        Thread.sleep(10);
                    }
                }
            } finally {
                LOCAL.unlock();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | OverlappingFileLockException | SecurityException ex) {
            LOG.warn("Cannot lock profiles in {}", directory, ex);
        }
        return failure;
    }
}
