package vorga.phazeclient.api.system.hud;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;

import java.lang.reflect.Field;

/** Exercise the real cleanup sequence with no window, native framebuffer or GL context. */
public final class HudRenderLifecycleChecks {
    private static final class Probe extends HudBuffer {
        int releases;
        RuntimeException failOnce;

        @Override public void cleanup() {
            releases++;
            if (failOnce != null) {
                RuntimeException failure = failOnce;
                failOnce = null;
                throw failure;
            }
            super.cleanup();
        }
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        var probe = new Probe();
        var batch = BatchedHudBuffer.INSTANCE;
        Field content = BatchedHudBuffer.class.getDeclaredField("hasContent");
        content.setAccessible(true);
        content.setBoolean(batch, true);
        HudBuffer.activeCaptureTarget = 7;
        HudRenderLifecycle.releaseWorld();
        HudRenderLifecycle.releaseWorld();
        check(!batch.hasContent() && HudBuffer.activeCaptureTarget == -1, "disconnect discards stale world pixels and redirects");
        check(probe.releases == 0, "world switch retains reusable buffers");

        RuntimeException injected = new IllegalStateException("failed attachment release");
        probe.failOnce = injected;
        content.setBoolean(batch, true);
        HudBuffer.activeCaptureTarget = 9;
        try {
            HudRenderLifecycle.cleanup();
            throw new AssertionError("cleanup failure swallowed");
        } catch (RuntimeException failure) {
            check(failure == injected && failure.getSuppressed().length == 0, "first cleanup failure is preserved");
        }
        check(!batch.hasContent() && HudBuffer.activeCaptureTarget == -1, "later owners and target reset run after failure");
        HudRenderLifecycle.cleanup();
        HudRenderLifecycle.cleanup();
        check(probe.releases == 3 && !probe.hasContent(), "each reload or stop visits a reusable buffer exactly once");
        System.out.println("HUD render lifecycle checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
