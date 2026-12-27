package vorga.phazeclient.api.system.shape.implement;

import net.minecraft.client.gl.Framebuffer;

import java.util.List;
import java.util.Objects;

/** Headless lifecycle regression. Simulates a driver failure after the first target changed size. */
public final class BlurFramebuffersChecks {
    private static int checks;

    public static void main(String[] args) {
        cache();
        nametags();
        BlurFramebuffers targets = new BlurFramebuffers();
        List<Probe> allocated = install(targets);
        RuntimeException resize = new IllegalStateException("injected resize");
        RuntimeException release = new IllegalStateException("injected cleanup");
        allocated.get(1).resizeFailure = resize;
        allocated.get(0).deleteFailure = release;
        try {
            targets.resize(321, 181);
            throw new AssertionError("driver failure must propagate");
        } catch (RuntimeException failure) {
            check(failure == resize, "preserve original failure");
            check(failure.getSuppressed().length == 1 && failure.getSuppressed()[0] == release,
                    "attach cleanup failure to the original error");
        }
        check(targets.needsResize(321, 181), "first target alone cannot mark a partial resize complete");
        check(targets.detach().stream().allMatch(Objects::isNull), "detach all targets before retry");
        for (Probe probe : allocated) check(probe.deletes == 1, "failed cleanup must not skip later targets");

        List<Probe> replacement = install(targets);
        targets.resize(321, 181);
        check(!targets.needsResize(321, 181), "warm dimensions require no allocation");
        dimensions(targets.input, 321, 181);
        dimensions(targets.hudHalfInput, 160, 90);
        dimensions(targets.quarterB, 80, 45);
        dimensions(targets.overlay(), 321, 181);
        targets.resize(1, 1);
        for (Probe probe : replacement) dimensions(probe, 1, 1);
        check(BlurFramebuffers.delete(targets.detach(), null) == null, "release replacement targets");
        check(BlurFramebuffers.delete(targets.detach(), null) == null, "repeated cleanup is harmless");
        for (Probe probe : replacement) check(probe.deletes == 1, "no double release");
        System.out.println("Blur framebuffer lifecycle checks passed: " + checks);
    }

    private static void nametags() {
        NametagBlurState state = new NametagBlurState();
        Object player = new Object();
        state.begin(player);
        check(state.needsCapture(100, 50, -10L), "first capture");
        check(state.needsCapture(100, 50, -9L), "failed capture must retry");
        state.captured(100, 50, -9L);
        check(!state.needsCapture(100, 50, 20_000_000L), "one capture per frame");
        check(state.sample(0, 0, 0, -1L) == 0, "first sample establishes baseline");
        state.begin(player);
        check(!state.needsCapture(100, 50, 10L), "reuse captured pixels within interval");
        check(state.needsCapture(101, 50, 10L), "resize always refreshes");
        check(state.sample(1, 0, 0, 1L) == 0, "wait for full sampling interval");
        state.begin(player);
        check(state.needsCapture(100, 50, 16_666_658L), "refresh at interval boundary");
        check(state.sample(1, 0, 0, 49_999_999L) == 20, "monotonic player speed in blocks per second");
        check(state.sample(100, 0, 0, 149_999_999L) == 20, "same frame shares one speed");
        state.begin(new Object());
        check(state.sample(500, 0, 0, 249_999_999L) == 0, "new player cannot inherit movement");
        state.captured(100, 50, 249_999_999L);
        state.begin(null);
        check(state.needsCapture(100, 50, 250_000_000L), "disable revokes old pixels");
    }

    private static void cache() {
        HudBlurCache cache = new HudBlurCache();
        Blur.BlurRegion region = new Blur.BlurRegion(10, 10, 20, 20), write = new Blur.BlurRegion(6, 6, 28, 28);
        int slot = cache.select(2, 12.0F, region, write, 1L);
        cache.remember(slot, 2, 12.0F, region, write);
        check(cache.hasPrepared(2, 12.0F, region, 1L), "prepared region hit");
        check(!cache.hasPrepared(2, 12.001F, region, 1L), "radius change cannot read a stale blur");
        check(!cache.hasPrepared(2, 12.0F, region, 2L), "new world source cannot reuse old pixels");
        Blur.BlurRegion moved = new Blur.BlurRegion(11, 10, 20, 20);
        check(!cache.hasPrepared(2, 12.0F, moved, 1L), "moving and growing HUD falls back to live preparation");
        Blur.BlurRegion neighbour = new Blur.BlurRegion(31, 6, 5, 5);
        check(!cache.discardOverlapping(slot, new Blur.BlurRegion(100, 60, 8, 9), 1), "disjoint writes leave the GUI batch intact");
        check(cache.discardOverlapping(slot, neighbour, 1), "flush before overwriting a queued blur slot");
        check(!cache.hasPrepared(2, 12.0F, region, 1L), "overlapping half-resolution guard invalidates metadata");
        for (int i = 0; i < 17; i++) {
            Blur.BlurRegion part = new Blur.BlurRegion(i * 2, 0, 20, 20);
            cache.remember(slot, 2, 24.0F, part, part);
        }
        for (int i = 0; i < 17; i++) {
            Blur.BlurRegion part = new Blur.BlurRegion(i * 2, 0, 20, 20);
            check(cache.hasPrepared(2, 24.0F, part, 1L), "overlapping same-radius group retains every prepared region");
        }
        cache.select(2, 12.0F, region, write, 2L);
        check(!cache.hasPrepared(2, 24.0F, new Blur.BlurRegion(0, 0, 20, 20), 1L), "source revision invalidates all regions");
    }

    private static List<Probe> install(BlurFramebuffers targets) {
        List<Probe> probes = java.util.stream.IntStream.range(0, 10).mapToObj(i -> new Probe()).toList();
        targets.input = probes.get(0);
        targets.immediateInput = probes.get(1);
        targets.menuInput = probes.get(2);
        targets.hudHalfInput = probes.get(3);
        targets.nametagInput = probes.get(4);
        targets.halfA = probes.get(5);
        targets.halfB = probes.get(6);
        targets.quarterA = probes.get(7);
        targets.quarterB = probes.get(8);
        targets.menuOverlayInput = probes.get(9);
        return probes;
    }

    private static void dimensions(Framebuffer target, int width, int height) {
        check(target.textureWidth == width && target.textureHeight == height, "incorrect framebuffer dimensions");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static final class Probe extends Framebuffer {
        RuntimeException resizeFailure, deleteFailure;
        int deletes;

        Probe() { super("probe", false); }

        @Override public void resize(int width, int height) {
            if (resizeFailure != null) throw resizeFailure;
            textureWidth = width;
            textureHeight = height;
        }

        @Override public void delete() {
            deletes++;
            if (deleteFailure != null) throw deleteFailure;
        }
    }
}
