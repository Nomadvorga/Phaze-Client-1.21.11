package vorga.phazeclient.api.system.shape.implement;

import net.minecraft.client.gl.Framebuffer;

import java.util.List;
import java.util.Objects;

/** Headless lifecycle regression. Simulates a driver failure after the first target changed size. */
public final class BlurFramebuffersChecks {
    private static int checks;

    public static void main(String[] args) {
        cache();
        cadence();
        schedule();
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
        dimensions(targets.labelSource(2), 160, 90);
        dimensions(targets.labelSource(4), 80, 45);
        dimensions(targets.labelSource(2), 160, 90);
        dimensions(targets.overlay(), 321, 181);
        targets.resize(1, 1);
        dimensions(targets.nametagInput, 160, 90);
        dimensions(targets.labelSource(4), 1, 1);
        for (Probe probe : replacement) dimensions(probe, 1, 1);
        Probe label = replacement.get(4);
        label.resizeFailure = resize;
        targets.resize(321, 181);
        try {
            targets.labelSource(4);
            throw new AssertionError("Expected label target resize failure");
        } catch (RuntimeException failure) {
            check(failure == resize && targets.nametagInput == null && label.deletes == 1,
                    "detach only failed label target and preserve the original error");
        }
        dimensions(targets.hudHalfInput, 160, 90);
        check(BlurFramebuffers.delete(targets.detach(), null) == null, "release replacement targets");
        check(BlurFramebuffers.delete(targets.detach(), null) == null, "repeated cleanup is harmless");
        for (Probe probe : replacement) check(probe.deletes == 1, "no double release");
        System.out.println("Blur framebuffer lifecycle checks passed: " + checks);
    }

    private static void schedule() {
        var schedule = new HudBlurSchedule();
        var first = new Blur.BlurRegion(4, 8, 40, 19);
        var second = new Blur.BlurRegion(287, 152, 34, 29);
        schedule.beginFrame();
        check(schedule.request(68, first) == 24 && schedule.request(68, second) == 24, "saturation shares a kernel");
        schedule.endFrame();
        schedule.captureLive(1_000_000L, 0, 0, 0, 0, 0);
        var groups = schedule.groups(321, 181, 160, 90);
        check(groups.size() == 1 && groups.getFirst().regions().equals(List.of(first, second)), "group preserves original masks");
        check(schedule.groups(321, 181, 160, 90).isEmpty(), "prepare only once per capture");
        var group = groups.getFirst();
        check(group.writes().getFirst().contains(first) && group.writes().getLast().contains(second)
                        && group.union().contains(group.writes().getFirst()) && group.union().contains(group.writes().getLast()),
                "slot reservation includes every half-size filter guard on odd targets");
        int slot = schedule.select(group.union());
        check(!schedule.discardOverlaps(slot, group.union(), 2) && schedule.find(24, first) < 0,
                "reserving a write never publishes unfinished pixels");
        schedule.publish(slot, group);
        check(schedule.find(24, first) == slot && schedule.find(24, second) == slot, "completed group visible to both masks");
        schedule.captureLive(9_000_000L, 0, 0, 0, 0, 0);
        check(schedule.groups(321, 181, 160, 90) == groups && schedule.retained(group) && schedule.find(24, first) == slot,
                "stationary capture preserves only eligible pixels and reuses geometry");
        schedule.captureLive(17_000_000L, 3, 0, 0, 0, 0);
        check(schedule.groups(321, 181, 160, 90) == groups && schedule.find(24, first) < 0,
                "camera cut invalidates pixels independently of geometry");
        schedule.captureFresh();
        check(schedule.groups(321, 181, 160, 90) == groups && !schedule.retained(group), "owned copy always filters again");
        schedule.invalidatePixels();
        schedule.selectLayout(true, true);
        check(schedule.groups(321, 181, 160, 90).equals(groups), "first chat visit seeds world hints");
        schedule.invalidatePixels();
        schedule.selectLayout(false, true);
        check(schedule.groups(321, 181, 160, 90) == groups, "world geometry survives chat");
        schedule.captureFresh();
        check(schedule.groups(323, 183, 161, 91) != groups, "target size participates in the geometry key");
        schedule.reset();
        check(schedule.groups(321, 181, 160, 90).isEmpty() && schedule.find(24, first) < 0, "cleanup revokes all plans");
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
        int slot = cache.selectWrite(write, 1L);
        cache.remember(slot, 2, 12.0F, region, write);
        check(cache.preparedSlot(2, 12.0F, region, 1L) >= 0, "prepared region hit");
        check(cache.preparedSlot(2, 12.001F, region, 1L) < 0, "radius change cannot read a stale blur");
        check(cache.preparedSlot(2, 12.0F, region, 2L) < 0, "new world source cannot reuse old pixels");
        Blur.BlurRegion moved = new Blur.BlurRegion(11, 10, 20, 20);
        check(cache.preparedSlot(2, 12.0F, moved, 1L) < 0, "moving and growing HUD falls back to live preparation");
        Blur.BlurRegion neighbour = new Blur.BlurRegion(31, 6, 5, 5);
        check(!cache.discardOverlapping(slot, new Blur.BlurRegion(100, 60, 8, 9), 1), "disjoint writes leave the GUI batch intact");
        check(cache.discardOverlapping(slot, neighbour, 1), "flush before overwriting a queued blur slot");
        check(cache.preparedSlot(2, 12.0F, region, 1L) < 0, "overlapping half-resolution guard invalidates metadata");
        for (int i = 0; i < 17; i++) {
            Blur.BlurRegion part = new Blur.BlurRegion(i * 2, 0, 20, 20);
            cache.remember(slot, 2, 24.0F, part, part);
        }
        for (int i = 0; i < 17; i++) {
            Blur.BlurRegion part = new Blur.BlurRegion(i * 2, 0, 20, 20);
            check(cache.preparedSlot(2, 24.0F, part, 1L) >= 0, "overlapping same-radius group retains every prepared region");
        }
        cache.selectWrite(write, 2L);
        check(cache.preparedSlot(2, 24.0F, new Blur.BlurRegion(0, 0, 20, 20), 1L) < 0, "source revision invalidates all regions");
    }

    private static void cadence() {
        HudBlurCadence clock = new HudBlurCadence();
        long tick = 1_000_000_000L / 120;
        for (float requested : new float[]{12, 16.125f, 24, 43.5f, 68}) {
            clock.reset();
            boolean reused = false;
            int updates = 0;
            for (int i = 1; i <= 120; i++) {
                float threshold = clock.begin(i * tick, 5, 6, 7, 8, 9);
                boolean keep = Math.min(24, requested) >= threshold;
                check(!keep || !reused, "never carry blur through two captures");
                if (!keep) updates++;
                reused = keep;
                clock.observe(requested);
            }
            check(updates == (requested < 16 ? 120 : requested < 43.5f ? 100 : 60), "radius-specific cadence");
        }
        clock.reset();
        clock.begin(tick, 0, 0, 0, 0, 0);
        clock.observe(68); clock.observe(24);
        check(clock.begin(2 * tick, 0, 0, 0, 0, 0) > 24, "mixed saturated kernel follows faster consumer");
        check(clock.begin(3 * tick, 2, 0, 0, 0, 0) > 24, "fast camera turn forces fresh pixels");
        check(clock.begin(4 * tick, 2, 0, 0.25, 0, 0) > 24, "fast translation forces fresh pixels");
        check(clock.begin(7 * tick, 2, 0, 0.25, 0, 0) > 24, "after a stall refresh immediately");
        check(clock.begin(8 * tick, 2, 0, 0.25, 0, 0) == 24, "steady camera resumes reuse");

        HudBlurCache cache = new HudBlurCache();
        var a = new Blur.BlurRegion(1, 1, 10, 10);
        var b = new Blur.BlurRegion(40, 1, 20, 20);
        int slot = cache.selectWrite(a, 1);
        cache.remember(slot, 2, 16, a, a);
        cache.remember(slot, 2, 24, b, b);
        cache.advance(2, 24);
        check(cache.preparedSlot(2, 16, a, 2) < 0 && cache.preparedSlot(2, 24, b, 2) >= 0, "only strong region survives");
        check(cache.preparedSlot(2, 24, a, 2) < 0, "uncovered region requires fresh filtering");
        check(cache.preparedSlot(2, 23.99f, b, 2) < 0, "different kernel cannot borrow pixels");
        cache.advance(4, 16);
        check(cache.preparedSlot(2, 24, b, 4) < 0, "skipped revision revokes every region");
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
