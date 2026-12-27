package vorga.phazeclient.testsupport;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;

import java.util.Arrays;
import java.util.Map;

/** Drives only the isolated Fabric test client. One action at render TAIL affects the next full frame. */
public final class HudFrameExercise {
    private static final long SWITCH_NS = 250_000_000L;
    private final boolean turn, control;
    private boolean chat, pending;
    private long first, switched;
    private float targetYaw, capturedYaw;
    private boolean haveYaw;
    private long samples, changed, stale;
    private double totalError, maxError;
    private final Timings opens = new Timings(), closes = new Timings();
    private final Timings openScreen = new Timings(), closeScreen = new Timings();
    private final Timings openHud = new Timings(), closeHud = new Timings();
    private long hudAtSwitch, screenNanos;

    private HudFrameExercise(boolean turn, boolean control) {
        this.turn = turn;
        this.control = control;
    }

    public static HudFrameExercise forScene(String scene) {
        return switch (scene) {
            case "turn", "turn-max" -> new HudFrameExercise(true, false);
            case "open", "open-off" -> new HudFrameExercise(false, scene.equals("open-off"));
            default -> null;
        };
    }

    public boolean chat() { return chat; }
    public float yaw() { return targetYaw; }

    void observed(MinecraftClient client, long now, boolean fresh, boolean background, long hudNanos) {
        if (turn) {
            float yaw = client.player.getYaw();
            if (background) {
                if (haveYaw && yaw != capturedYaw) changed++;
                capturedYaw = yaw;
                haveYaw = true;
            }
            if (haveYaw) {
                double error = Math.abs(yaw - capturedYaw);
                totalError += error;
                maxError = Math.max(maxError, error);
                samples++;
            }
        } else if (pending) {
            (chat ? opens : closes).add(now - switched);
            (chat ? openScreen : closeScreen).add(screenNanos);
            (chat ? openHud : closeHud).add(hudNanos - hudAtSwitch);
            if (!control && !(fresh && background)) stale++;
            pending = false;
        }
    }

    void next(MinecraftClient client, long now, long hudNanos) {
        if (first == 0) first = switched = now;
        if (turn) {
            // Sweep across the striped wall, peak angular speed 360 degrees/s.
            targetYaw = (float) (30.0 * Math.sin((now - first) * 12.0e-9));
            client.player.setYaw(targetYaw);
            client.player.lastYaw = targetYaw;
        } else if (now - switched >= SWITCH_NS) {
            switched = now;
            chat = !chat;
            pending = true;
            hudAtSwitch = hudNanos;
            boolean measure = HudEffectsBenchmarkProbe.recordingDiagnostics();
            long start = measure ? System.nanoTime() : 0;
            client.setScreen(chat ? new ChatScreen("", false) : null);
            if (measure) screenNanos = System.nanoTime() - start;
        }
    }

    public void restore(MinecraftClient client) {
        if (turn && client.player != null) {
            client.player.setYaw(0);
            client.player.lastYaw = 0;
        } else if (chat && client.currentScreen instanceof ChatScreen) {
            client.setScreen(null);
        }
    }

    void report(Map<String, Object> result) {
        if (turn) {
            result.put("motionSamples", samples);
            result.put("changedBlurAngles", changed);
            result.put("meanBlurYawGapDegrees", totalError / Math.max(1, samples));
            result.put("maxBlurYawGapDegrees", maxError);
            result.put("exerciseVerified", samples > 0 && changed > 0);
        } else {
            result.put("openFrameMs", opens.statistics());
            result.put("closeFrameMs", closes.statistics());
            result.put("openScreenMs", openScreen.statistics());
            result.put("closeScreenMs", closeScreen.statistics());
            result.put("openHudMs", openHud.statistics());
            result.put("closeHudMs", closeHud.statistics());
            result.put("staleTransitions", stale);
            result.put("exerciseVerified", opens.count > 0 && closes.count > 0 && stale == 0);
        }
    }

    private static final class Timings {
        private long[] durations = new long[64];
        private int count;

        void add(long nanos) {
            if (count == durations.length) durations = Arrays.copyOf(durations, count * 2);
            durations[count++] = nanos;
        }

        Map<String, Object> statistics() {
            if (count == 0) return Map.of("count", 0);
            long[] values = Arrays.copyOf(durations, count);
            Arrays.sort(values);
            return Map.of("count", count,
                    "median", (values[(count - 1) / 2] + (double) values[count / 2]) / 2e6,
                    "p95", values[(int) Math.ceil(0.95 * count) - 1] / 1e6, "max", values[count - 1] / 1e6);
        }
    }
}
