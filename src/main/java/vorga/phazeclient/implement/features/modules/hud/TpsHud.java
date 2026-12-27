package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.ConnectionScoped;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class TpsHud extends RectHudModule implements ConnectionScoped {
    private static final TpsHud INSTANCE = new TpsHud();

    public static final int SAMPLE_WINDOW = 60;

    public final SectionSetting generalSection = new SectionSetting("TPS");
    public final BooleanSetting colorByTps = new BooleanSetting(
            "Color By TPS",
            "Tint the TPS reading green / yellow / red based on tier"
    ).setValue(true);

    private final double[] samples = new double[SAMPLE_WINDOW];
    private int nextSample;
    private int sampleCount;
    private double sampleSum;
    private boolean hasBaseline;
    private long lastSampleNanos;
    private long lastWorldTime;

    private TpsHud() {
        super("tps_hud", "TPS", 22.0F, 22.0F, 1.0F);
        setupTextPanel();
        removeSetting(textColor);
        textColor.visible(() -> !colorByTps.isValue());
        setup(generalSection, colorByTps, textColor);
        pair(colorByTps, textColor);
    }

    public static TpsHud getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Estimates server TPS based on world-time advancement";
    }

    @Override
    public String getIcon() {
        return "tps_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    public void recordSample(long currentWorldTime) {
        recordSample(currentWorldTime, System.nanoTime());
    }

    public void resetSamples() {
        nextSample = sampleCount = 0;
        sampleSum = 0;
        hasBaseline = false;
    }

    void recordSample(long currentWorldTime, long now) {
        if (hasBaseline && currentWorldTime < lastWorldTime) resetSamples();
        if (hasBaseline) {
            long elapsedNanos = now - lastSampleNanos;
            if (elapsedNanos < 200_000_000L) return;
            double tps = (currentWorldTime - lastWorldTime) / (elapsedNanos / 1_000_000_000.0);
            if (tps > 20.5) tps = 20.0;
            if (sampleCount == SAMPLE_WINDOW) sampleSum -= samples[nextSample];
            else sampleCount++;
            samples[nextSample] = tps;
            sampleSum += tps;
            nextSample = (nextSample + 1) % SAMPLE_WINDOW;
        }
        hasBaseline = true;
        lastSampleNanos = now;
        lastWorldTime = currentWorldTime;
    }

    public double getSmoothedTps() {
        return sampleCount == 0 ? 20.0 : sampleSum / sampleCount;
    }

    public String getFormattedText() {
        return String.format("TPS: %.1f", getSmoothedTps());
    }

    public int getColor() {
        if (!colorByTps.isValue()) return 0xFFFFFFFF;
        double tps = getSmoothedTps();
        if (tps >= 18.0) return 0xFF55FF55;
        if (tps >= 15.0) return 0xFFFFFF55;
        return 0xFFFF5555;
    }

    @Override
    public void resetConnectionState() {
        resetSamples();
    }
}
