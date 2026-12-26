package vorga.phazeclient.implement.features.modules.hud;

public final class TpsHudChecks {
    public static void main(String[] args) {
        TpsHud hud = TpsHud.getInstance();
        hud.resetSamples();
        hud.recordSample(100, 0L);
        hud.recordSample(101, 100_000_000L);
        expect(hud, 20, "sub-200 ms interval");
        hud.recordSample(102, 200_000_000L);
        expect(hud, 10, "200 ms from initial baseline");
        hud.recordSample(103, 250_000_000L);
        hud.recordSample(1, 300_000_000L);
        expect(hud, 20, "time reversal even inside a short interval");
        hud.recordSample(13, 1_300_000_000L);
        expect(hud, 12, "new world baseline");
        hud.resetSamples();
        hud.recordSample(999, 2_000_000_000L);
        expect(hud, 20, "reconnect to an older server with more elapsed ticks");
        hud.recordSample(1029, 3_000_000_000L);
        expect(hud, 20, "spike above 20.5");
        for (int i = 1; i <= TpsHud.SAMPLE_WINDOW * 3; i++) {
            hud.recordSample(1029 + i * 15L, (3 + i) * 1_000_000_000L);
            expect(hud, i < TpsHud.SAMPLE_WINDOW ? (20.0 + 15 * i) / (i + 1) : 15, "window at " + i);
        }
        if (hud.getColor() != 0xFFFFFF55) throw new AssertionError("15 TPS colour");
        System.out.println("TPS window, rollover, colour and reconnect checks passed");
    }

    private static void expect(TpsHud hud, double expected, String message) {
        double actual = hud.getSmoothedTps();
        if (!(Math.abs(actual - expected) < 1e-9)) throw new AssertionError(message + ": " + actual);
    }
}
