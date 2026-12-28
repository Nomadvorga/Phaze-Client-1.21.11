package vorga.phazeclient.fps;

/** Flag the observed 50 ms cadence. The source of the pacing is unknown. */
public final class SampleQuality {
    private SampleQuality() {}

    public static boolean suspectedFrameCap(int frames, double fps, double medianMs) {
        return frames >= 20 && Math.abs(fps - 20) <= 0.2 && Math.abs(medianMs - 50) <= 1;
    }
}
