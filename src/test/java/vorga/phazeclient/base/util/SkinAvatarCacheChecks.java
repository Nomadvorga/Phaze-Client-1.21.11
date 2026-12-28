package vorga.phazeclient.base.util;

import net.minecraft.client.texture.NativeImage;
import vorga.phazeclient.base.util.SkinAvatarService.AtlasCache;

import java.util.concurrent.atomic.AtomicLong;

/** Exercises request scheduling and cell ownership without Mojang, a game world or a GPU. */
public final class SkinAvatarCacheChecks {
    public static void main(String[] args) {
        retryAndDeduplication();
        boundedRequests();
        fullAtlas();
        preloadRace(false);
        preloadRace(true);
        uploadFailure();
        // Exercise native uploads and late callbacks for many independent cache generations.
        for (int cycle = 0; cycle < 2_048; cycle++) resourceReload();
        System.out.println("Skin avatar cache checks passed");
    }

    private static void retryAndDeduplication() {
        AtomicLong now = new AtomicLong();
        AtlasCache cache = new AtlasCache(now::get);
        String key = SkinAvatarService.normalize(" Steve_1 ");
        check("steve_1".equals(key), "case and whitespace share one key");
        check(cache.lookup(key, false) == AtlasCache.REQUEST, "start a preload");
        check(cache.lookup("steve_1", true) == 0, "draws do not duplicate an in-flight preload");
        cache.failed(key);
        now.set(AtlasCache.RETRY_NANOS - 1);
        check(cache.lookup(key, true) == 0, "failed requests are throttled");
        now.incrementAndGet();
        check(cache.lookup(key, true) == AtlasCache.REQUEST, "temporary failures expire");
        cache.publish(key, cell -> check(cell == 2, "reserved cells are untouched"));
        check(cache.lookup(key, true) == 2, "retry publishes a real head");
        check(cache.lookup(key, false) != AtlasCache.REQUEST, "preload skips resident users");

        for (int i = 0; i <= 256; i++) {
            String name = "failed" + i;
            check(cache.lookup(name, true) == AtlasCache.REQUEST, "failed requests release pending slots");
            cache.failed(name);
        }
        check(cache.lookup("failed0", true) == AtlasCache.REQUEST, "negative cache evicts old entries");
        check(cache.lookup("failed256", true) == 0, "negative cache keeps recent failures");
    }

    private static void boundedRequests() {
        AtlasCache cache = new AtlasCache(() -> 0L);
        for (int i = 0; i < AtlasCache.MAX_PRELOAD; i++) {
            check(cache.lookup("warm" + i, false) == AtlasCache.REQUEST, "preload fits budget");
        }
        check(cache.lookup("extra", false) == 0, "preload cannot fill the entire queue");
        for (int i = AtlasCache.MAX_PRELOAD; i < AtlasCache.MAX_PENDING; i++) {
            check(cache.lookup("draw" + i, true) == AtlasCache.REQUEST, "visible requests have headroom");
        }
        check(cache.lookup("extra", true) == 0, "pending requests are bounded");
        cache.failed("warm0");
        check(cache.lookup("extra", true) == AtlasCache.REQUEST, "a skipped draw retries once a slot opens");
    }

    private static AtlasCache fill(int count) {
        AtlasCache cache = new AtlasCache(() -> 0L);
        for (int i = 0; i < count; i++) {
            String name = "user" + i;
            check(cache.lookup(name, true) == AtlasCache.REQUEST, "new name schedules one fetch");
            int expected = i + 2;
            cache.publish(name, cell -> check(cell == expected, "unique cell before saturation"));
        }
        return cache;
    }

    private static void fullAtlas() {
        AtlasCache cache = fill(254);
        check(cache.lookup("user0", true) == 2, "a draw refreshes recency");
        check(cache.lookup("user1", false) != AtlasCache.REQUEST, "preloading does not refresh recency");
        check(cache.lookup("next", false) == 0, "no speculative I/O at capacity");
        check(cache.lookup("next", true) == AtlasCache.REQUEST, "the 255th user can load");
        cache.publish("next", cell -> check(cell == 3, "reuse least recently drawn cell"));
        check(cache.lookup("user0", true) == 2, "frequently drawn user survives");
        check(cache.lookup("next", true) == 3, "replacement owns its cell");
        check(cache.lookup("user1", true) == AtlasCache.REQUEST, "evicted owner never shows another face");
    }

    private static void preloadRace(boolean promoted) {
        AtlasCache cache = fill(253);
        check(cache.lookup("slow", false) == AtlasCache.REQUEST, "preload the last free slot");
        check(cache.lookup("other", false) == 0, "account for pending preloads before network I/O");
        check(cache.lookup("fast", true) == AtlasCache.REQUEST, "visible head can finish first");
        cache.publish("fast", cell -> check(cell == 255, "last free slot assigned"));
        if (promoted) check(cache.lookup("slow", true) == 0, "draw promotes pending preload");
        cache.publish("slow", cell -> check(promoted && cell == 2, "only visible heads can evict"));
        check(cache.lookup("slow", true) == (promoted ? 2 : AtlasCache.REQUEST), "no stuck preload");
    }

    private static void uploadFailure() {
        AtlasCache cache = fill(254);
        check(cache.lookup("broken", true) == AtlasCache.REQUEST, "start replacement");
        try {
            cache.publish("broken", cell -> { throw new IllegalStateException("upload failed"); });
            throw new AssertionError("upload failure must reach the service");
        } catch (IllegalStateException expected) {
            check(cache.lookup("broken", true) == 0, "failed upload enters cooldown");
            check(cache.lookup("user0", true) == AtlasCache.REQUEST, "old owner cannot read partial data");
            cache.publish("user0", cell -> check(cell == 2, "failed upload releases the cell"));
            check(cache.lookup("user1", true) == 3, "no extra eviction after a failure");
        }
    }

    private static void resourceReload() {
        AtlasCache old = fill(1);
        check(old.lookup("queued", true) == AtlasCache.REQUEST, "queue upload before reload");
        check(old.lookup("decoding", false) == AtlasCache.REQUEST, "begin decode before reload");
        NativeImage queued = new NativeImage(1, 1, false);
        check(old.stage("queued", queued), "handoff transfers a decoded head");
        old.retire();
        old.retire();
        check(queued.pointer == 0L && old.take("queued") == null, "reload releases a queued upload exactly once");
        NativeImage late = new NativeImage(1, 1, false);
        check(!old.stage("decoding", late) && late.pointer == 0L, "late decode closes before reaching the GPU");
        check(old.lookup("new", true) == 0 && old.lookup("user0", true) == 0, "retired atlas is inert");

        AtlasCache current = new AtlasCache(() -> 0L);
        check(current.lookup("queued", true) == AtlasCache.REQUEST, "reload can fetch the same username immediately");
        old.failed("queued");
        old.publish("queued", cell -> { throw new AssertionError("published to an old atlas"); });
        try (NativeImage fresh = new NativeImage(1, 1, false)) {
            check(current.stage("queued", fresh), "new generation accepts its own result");
            check(current.take("queued") == fresh && current.take("queued") == null, "client claims each upload once");
            current.publish("queued", cell -> check(cell == 2, "new atlas starts with the first user cell"));
            check(current.lookup("queued", true) == 2, "stale failure does not poison new requests");
            current.retire();
            check(fresh.pointer != 0L, "only the upload owner may close a claimed image");
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
