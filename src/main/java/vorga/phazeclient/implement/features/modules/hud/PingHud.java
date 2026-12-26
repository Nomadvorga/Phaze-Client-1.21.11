package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.text.Text;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

public final class PingHud extends RectHudModule {
    private static final PingHud INSTANCE = new PingHud();

    public static PingHud getInstance() {
        return INSTANCE;
    }

    public final ValueSetting updateInterval = new ValueSetting("Update Interval", "Seconds between latency samples")
            .range(1, 120).setValue(20);
    public final SelectSetting pingMode = new SelectSetting("Ping Mode", "Display the last reading or a rolling average")
            .value("Latest", "Average").selected("Latest");
    public final ValueSetting averageSamples = new ValueSetting("Average Samples", "Number of recent latency samples to average")
            .range(2, 20).setValue(3).visible(() -> pingMode.isSelected("Average"));
    public final BooleanSetting pingSpikeDetection = new BooleanSetting("Ping Spike Detection", "Show a change in latency for five seconds").setValue(false);
    public final ValueSetting mediumSpikeThreshold = new ValueSetting("Medium Spike", "Minimum change in percent")
            .range(1, 200).setValue(20).visible(pingSpikeDetection::isValue);
    public final ValueSetting largeSpikeThreshold = new ValueSetting("Large Spike", "Minimum change in percent for the large spike color")
            .range(1, 200).setValue(50).visible(pingSpikeDetection::isValue);
    public final ColorSetting mediumSpikeColor = new ColorSetting("Medium Spike Color", "Moderate changes in ping")
            .value(0xFFFF9100).noAlpha().visible(pingSpikeDetection::isValue);
    public final ColorSetting largeSpikeColor = new ColorSetting("Large Spike Color", "Large changes in ping")
            .value(0xFFFF5555).noAlpha().visible(pingSpikeDetection::isValue);
    public final BooleanSetting showMs = new BooleanSetting("Show ms", "Append the unit to latency").setValue(true);
    public final BooleanSetting showPingPrefix = new BooleanSetting("Show Ping Prefix", "Include a label with the value").setValue(true);
    public final TextSetting pingPrefix = new TextSetting("Ping Prefix", "Label for latency").setText("Ping: ")
            .setMax(10).visible(showPingPrefix::isValue);
    public final ColorSetting pingPrefixColor = new ColorSetting("Prefix Color", "Color of the latency label")
            .value(0xFFFFFFFF).noAlpha().visible(showPingPrefix::isValue);
    public final BooleanSetting reverseOrder = new BooleanSetting("Reverse Order", "Show the label after the latency").setValue(false)
            .visible(showPingPrefix::isValue);
    public final BooleanSetting dynamicPingColor = new BooleanSetting("Dynamic Ping Color", "Color ping by thresholds").setValue(true);
    public final BooleanSetting overridePingTextColor = new BooleanSetting("Override Ping Text Color", "Use Text Color for the number regardless of latency")
            .setValue(false);
    public final ColorSetting pingNumberColor = new ColorSetting("Ping Number Color", "Fixed color for the latency value")
            .value(0xFFFFFF55).noAlpha().visible(() -> !overridePingTextColor.isValue() && !dynamicPingColor.isValue());
    public final ColorSetting lowPingNumberColor = latencyColor("Low Ping Color", "Under 65 ms", 0xFF55FF55);
    public final ColorSetting mediumPingNumberColor = latencyColor("Medium Ping Color", "65 to 119 ms", 0xFFFFFF55);
    public final ColorSetting highPingNumberColor = latencyColor("High Ping Color", "120 to 249 ms", 0xFFFF5555);
    public final ColorSetting extremePingNumberColor = latencyColor("Extreme Ping Color", "250 ms or more", 0xFFAA0000);
    public final BooleanSetting signalBars = new BooleanSetting("Signal Bars", "Show signal strength above latency").setValue(false);
    public final BooleanSetting iconShadow = new BooleanSetting("Icon Shadow", "Draw a shadow under the signal bars")
            .setValue(true).visible(signalBars::isValue);
    public final BooleanSetting dynamicIconColor = new BooleanSetting("Dynamic Icon Color", "Match active bars to latency thresholds")
            .setValue(false).visible(signalBars::isValue);
    public final ColorSetting pingIconColor = new ColorSetting("Icon Color", "Active signal bars").value(0xFF55FF55)
            .visible(() -> signalBars.isValue() && !dynamicIconColor.isValue());
    public final ColorSetting pingIconBackgroundColor = new ColorSetting("Icon Background Color", "Inactive signal bars")
            .value(0xFF606060).visible(signalBars::isValue);

    public final BooleanSetting nametagPing = new BooleanSetting("Nametag Ping", "Display latency next to player names").setValue(false);
    public final BooleanSetting pingAbove = new BooleanSetting("Ping Above", "Place ping above the name instead of below")
            .setValue(true).visible(nametagPing::isValue);

    private final int[] samples = new int[20];
    private int count, cursor, connectionId;
    private int latest = -1, previousReading = -1, spike;
    private long lastSampleNanos, spikeAtNanos;

    private ColorSetting latencyColor(String label, String description, int rgb) {
        return new ColorSetting(label, description).value(rgb).noAlpha()
                .visible(() -> (!overridePingTextColor.isValue() && dynamicPingColor.isValue())
                        || (signalBars.isValue() && dynamicIconColor.isValue()));
    }

    private PingHud() {
        super("ping_hud", "Ping", 22.0f, 190.0f, 1.0f);
        setupTextPanel(0, 0);
        settings().remove(textColor);
        dynamicPingColor.visible(() -> !overridePingTextColor.isValue());
        textColor.visible(overridePingTextColor::isValue);
        setup(new SectionSetting("Latency"), pingMode, updateInterval, averageSamples,
                new SectionSetting("Ping Changes"), pingSpikeDetection, mediumSpikeThreshold, mediumSpikeColor, largeSpikeThreshold, largeSpikeColor,
                new SectionSetting("Ping Display"), showMs, showPingPrefix, reverseOrder, pingPrefix, pingPrefixColor,
                new SectionSetting("Ping Colors"), overridePingTextColor, textColor, dynamicPingColor, pingNumberColor,
                lowPingNumberColor, mediumPingNumberColor, highPingNumberColor, extremePingNumberColor,
                new SectionSetting("Signal"), signalBars, iconShadow, dynamicIconColor, pingIconColor, pingIconBackgroundColor,
                new SectionSetting("Nametag"), nametagPing, pingAbove);
        pair(updateInterval, averageSamples);
        pair(mediumSpikeThreshold, mediumSpikeColor);
        pair(largeSpikeThreshold, largeSpikeColor);
        pair(showPingPrefix, reverseOrder);
        pair(pingPrefix, pingPrefixColor);
        pair(overridePingTextColor, textColor);
        pair(dynamicPingColor, pingNumberColor);
        pair(lowPingNumberColor, mediumPingNumberColor);
        pair(highPingNumberColor, extremePingNumberColor);
        pair(signalBars, iconShadow);
        pair(dynamicIconColor, pingIconColor);
        pair(nametagPing, pingAbove);
    }

    public Text nametagLine(int latency, boolean self) {
        if (self && getCachedPing() >= 0) latency = getCachedPing();
        var value = Text.literal(numberText(latency)).withColor(numberColor(latency) & 0xFFFFFF);
        if (self) {
            String spike = spikeText(System.nanoTime());
            if (!spike.isEmpty()) value.append(Text.literal(spike).withColor(spikeColor() & 0xFFFFFF));
        }
        var prefix = Text.literal(label()).withColor(prefixColor() & 0xFFFFFF);
        return reverseOrder.isValue() ? value.append(prefix) : prefix.append(value);
    }

    public String label() {
        if (!showPingPrefix.isValue()) return "";
        String value = pingPrefix.getText();
        if (value == null || value.isBlank()) return "";
        value = value.strip();
        if (!reverseOrder.isValue()) return value + " ";
        return " " + (value.endsWith(":") ? value.substring(0, value.length() - 1) : value);
    }

    public int prefixColor() { return pingPrefixColor.getColor(); }

    public String numberText(int ping) {
        return (ping < 0 ? "..." : Integer.toString(ping)) + (showMs.isValue() ? " ms" : "");
    }

    private int thresholdColor(int ping) {
        if (ping < 0) return pingNumberColor.getColor();
        return (ping < 65 ? lowPingNumberColor : ping < 120 ? mediumPingNumberColor
                : ping < 250 ? highPingNumberColor : extremePingNumberColor).getColor();
    }

    public int numberColor(int ping) {
        if (overridePingTextColor.isValue()) return textColor.getColor();
        return dynamicPingColor.isValue() ? thresholdColor(ping) : pingNumberColor.getColor();
    }

    public int barColor(int ping) {
        return dynamicIconColor.isValue() ? thresholdColor(ping) : pingIconColor.getColor();
    }

    public int getCachedPing() {
        if (!pingMode.isSelected("Average") || count == 0) return latest;
        int n = Math.min(count, Math.max(2, averageSamples.getInt()));
        long total = 0;
        for (int i = 1; i <= n; i++) total += samples[(cursor + samples.length - i) % samples.length];
        return (int) Math.round((double) total / n);
    }

    // Use the client's published latency. No extra connection or probes are necessary.
    public void updatePing(int latency, int connection, long now) {
        if (connectionId != connection) {
            resetPingCache();
            connectionId = connection;
        }
        if (latency < 0) return;
        boolean sampleDue = latest <= 0 || now - lastSampleNanos >= updateInterval.getInt() * 1_000_000_000L;
        if (previousReading > 0 && pingSpikeDetection.isValue() && latency != previousReading) {
            int delta = (int) ((latency - previousReading) * 100.0 / previousReading);
            if (Math.abs(delta) >= Math.min(mediumSpikeThreshold.getInt(), largeSpikeThreshold.getInt())) {
                spike = delta;
                spikeAtNanos = now;
                sampleDue = true;
            }
        }
        previousReading = latency;
        if (!sampleDue || (latest == 0 && latency == 0)) return;
        latest = latency;
        lastSampleNanos = now;
        if (latency == 0) return;
        samples[cursor] = latency;
        cursor = (cursor + 1) % samples.length;
        count = Math.min(samples.length, count + 1);
    }

    public String spikeText(long now) {
        if (!pingSpikeDetection.isValue() || spike == 0 || now - spikeAtNanos >= 5_000_000_000L) return "";
        return " (" + (spike > 0 ? "+" : "") + spike + "%)";
    }

    public int spikeColor() {
        return (Math.abs(spike) >= largeSpikeThreshold.getInt() ? largeSpikeColor : mediumSpikeColor).getColor();
    }

    public void resetPingCache() {
        count = cursor = spike = 0;
        latest = previousReading = -1;
    }

    @Override
    public void deactivate() {
        resetPingCache();
        super.deactivate();
    }

    @Override
    public String getDescription() {
        return "Shows server ping on HUD";
    }

    @Override
    public String getIcon() {
        return "ping_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
