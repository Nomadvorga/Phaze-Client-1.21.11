package vorga.phazeclient.api.system.shape.implement;

import net.minecraft.client.gl.Framebuffer;

import java.util.List;
import java.util.Objects;

/** Headless lifecycle regression. Simulates a driver failure after the first target changed size. */
public final class BlurFramebuffersChecks {
    private static int checks;

    public static void main(String[] args) {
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
