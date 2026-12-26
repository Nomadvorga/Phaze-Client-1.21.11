package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Language;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.util.Arrays;

/** Independent panels share only their presentation and history format. */
public abstract class PvpStatsHud extends RectHudModule implements HudContent {
    private static final Bounds ICON = new Bounds(18, 18);
    public final SelectSetting period = new SelectSetting("Time Period", "Choose a session or calendar period")
            .value("Session", "Day", "Week", "Month", "Year", "All Time").selected("Session");
    public final BooleanSetting reset = new BooleanSetting("Reset on World Change", "Clear the session on joining a new world")
            .setValue(false).visible(() -> period.isSelected("Session"));
    public final BooleanSetting minimize = new BooleanSetting("Minimize Stats", "Hover the icon in chat to see the full panel").setValue(true);
    public final BooleanSetting displayIcon = new BooleanSetting("Display Icon", "Keep the icon beside the list").setValue(true).visible(() -> !minimize.isValue());
    public final BooleanSetting autoAlign = new BooleanSetting("Auto Align", "Align with the nearest edge").setValue(true);
    public final SelectSetting alignment = new SelectSetting("Alignment", "Align the text inside the panel")
            .value("Left", "Center", "Right").selected("Left").visible(() -> !autoAlign.isValue());
    public final BooleanSetting bold = new BooleanSetting("Bold Title", "Use a bold heading").setValue(true);
    public final BooleanSetting showPeriod = new BooleanSetting("Show Time Period", "Add the selected period to the heading").setValue(true);
    public final ColorSetting heading = new ColorSetting("Heading Color", "Title text").value(0xFFFFFF55).noAlpha();
    public final ColorSetting numbers = new ColorSetting("Number Color", "Stat values").value(0xFF55FF55).noAlpha();
    public final ColorSetting divider = new ColorSetting("Divider Color", "Separator between item types").value(0xFF808080).noAlpha();
    private final String title;
    private final Identifier icon;
    private final String[] labels;
    private final BooleanSetting[] enabledRows;
    private final Text[] rows;
    private final int[] widths;
    private final PvpHistory history;
    private WeakReference<ClientWorld> world = new WeakReference<>(null);
    private LocalDate today = LocalDate.now();
    private int ticks, count, iconWidth, panelWidth;
    private boolean right, centered;
    private String cachedPeriod;
    private int cachedHeading, cachedLabel, cachedNumber, cachedDivider, cachedMask;
    private boolean cachedBold, cachedShowPeriod, cachedUnicode, cachedJapanese;
    private double[] cachedStats;
    private Language cachedLanguage;
    private Bounds expanded;

    protected PvpStatsHud(String id, String name, String title, int recordIndex, String... labels) {
        super(id, name, 0, 0, 1);
        this.title = title;
        this.labels = labels;
        icon = Identifier.of("phaze", "textures/modules/" + id + ".png");
        history = new PvpHistory(recordIndex);
        enabledRows = new BooleanSetting[labels.length];
        rows = new Text[labels.length + 1];
        widths = new int[rows.length];
        settings().clear();
        setup(mainSection, textShadow, background, border, borderThickness, borderColor,
                new SectionSetting("History"), period, reset,
                new SectionSetting("Layout"), minimize, displayIcon, autoAlign, alignment,
                new SectionSetting("Heading"), bold, heading, showPeriod,
                new SectionSetting("Statistics"));
        pair(borderThickness, borderColor);
        pair(minimize, displayIcon);
        pair(autoAlign, alignment);
        pair(bold, heading);
        boolean splitLabel = false;
        for (int i = 0; i < labels.length; i++) {
            splitLabel |= labels[i].contains(" / ");
            enabledRows[i] = new BooleanSetting(labels[i], "Include this statistic").setValue(true);
            setup(enabledRows[i]);
        }
        setup(textColor, numbers);
        pair(textColor, numbers);
        if (splitLabel) setup(divider);
        setupHudBackground();
    }

    @Override public final void tickHud(MinecraftClient client) {
        if (ticks == 0) history.open(client.runDirectory.toPath().resolve("Phaze/files/" + getName() + ".json"));
        if (ticks % 20 == 0) today = LocalDate.now();
        if (++ticks >= 1200) { history.flush(); ticks = 0; }
        if (!world.refersTo(client.world)) {
            if (reset.isValue()) history.resetSession();
            world = new WeakReference<>(client.world);
        }
        sampleTick(client);
    }

    @Override public void deactivate() {
        history.flush();
        cachedLanguage = null;
    }
    public final void saveHistory() { history.flush(); }
    protected abstract void sampleTick(MinecraftClient client);
    protected abstract String formatStat(int index, double[] values);
    protected final void record(int index, double amount) { history.record(LocalDate.now(), index, amount); }
    protected static String percent(double hits, double total) {
        return (total <= 0 ? 0 : Math.round(100 * hits / total)) + "%";
    }

    /** Only an expanded list has a separate square beside its text. */
    public int attachedIconSize() { return count > 0 ? iconWidth : 0; }
    public int iconX() { return right && count > 0 ? panelWidth : 0; }
    public int listX() { return right ? 0 : attachedIconSize(); }
    public int listRightInset() { return right ? attachedIconSize() : 0; }

    public boolean containsPoint(double x, double y) {
        double scale = getRenderHudScale();
        if (x < 0 || y < 0 || x >= getHudLayoutWidth() || y >= getHudLayoutHeight()) return false;
        return attachedIconSize() == 0 || y < iconWidth * scale
                || (x >= listX() * scale && x < (listX() + panelWidth) * scale);
    }

    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (client.player == null && !editing) return null;
        boolean compact = minimize.isValue() && !((editing || client.currentScreen instanceof ChatScreen)
                && containsPoint(client.mouse.getX() - getHudX(), client.mouse.getY() - getHudY()));
        count = 0;
        iconWidth = minimize.isValue() || displayIcon.isValue() ? ICON.width() : 0;
        if (compact) return ICON;
        right = autoAlign.isValue() ? getHudX() + getHudLayoutWidth() / 2 > client.getWindow().getWidth() / 2f : alignment.isSelected("Right");
        centered = !autoAlign.isValue() && alignment.isSelected("Center");
        int mask = 0;
        for (int i = 0; i < enabledRows.length; i++) if (enabledRows[i].isValue()) mask |= 1 << i;
        if (mask == 0) return null;
        String selected = period.getSelected();
        double[] data = history.select(selected, today);
        // History reuses its arrays, so compare their values instead of their identity.
        if (mask != cachedMask || !selected.equals(cachedPeriod) || !Arrays.equals(cachedStats, data)
                || cachedBold != bold.isValue() || cachedShowPeriod != showPeriod.isValue()
                || cachedHeading != heading.getColor() || cachedLabel != textColor.getColor()
                || cachedNumber != numbers.getColor() || cachedDivider != divider.getColor()
                || cachedLanguage != Language.getInstance() || cachedUnicode != client.options.getForceUnicodeFont().getValue()
                || cachedJapanese != client.options.getJapaneseGlyphVariants().getValue()) {
            rebuildRows(client, selected, mask, data);
        }
        count = 1 + Integer.bitCount(mask);
        if (expanded == null || expanded.width() != panelWidth + iconWidth || expanded.height() != 6 + 10 * count) {
            expanded = new Bounds(panelWidth + iconWidth, 6 + 10 * count);
        }
        return expanded;
    }

    private void rebuildRows(MinecraftClient client, String selected, int mask, double[] data) {
        cachedMask = mask;
        cachedPeriod = selected;
        if (cachedStats == null) cachedStats = new double[data.length];
        System.arraycopy(data, 0, cachedStats, 0, data.length);
        cachedBold = bold.isValue();
        cachedShowPeriod = showPeriod.isValue();
        cachedHeading = heading.getColor();
        cachedLabel = textColor.getColor();
        cachedNumber = numbers.getColor();
        cachedDivider = divider.getColor();
        cachedLanguage = Language.getInstance();
        cachedUnicode = client.options.getForceUnicodeFont().getValue();
        cachedJapanese = client.options.getJapaneseGlyphVariants().getValue();
        String span = cachedShowPeriod ? " (" + selected + ")" : "";
        rows[count++] = Text.literal(title + span).styled(style -> style.withBold(cachedBold)).withColor(cachedHeading & 0xFFFFFF);
        for (int i = 0; i < labels.length; i++) {
            if ((mask & (1 << i)) == 0) continue;
            String name = labels[i];
            int split = name.indexOf(" / ");
            var line = Text.empty().withColor(cachedLabel & 0xFFFFFF);
            if (split < 0) line.append(name);
            else line.append(name.substring(0, split)).append(Text.literal(" / ").withColor(cachedDivider & 0xFFFFFF)).append(name.substring(split + 3));
            rows[count++] = line.append(": ").append(Text.literal(formatStat(i, data)).withColor(cachedNumber & 0xFFFFFF));
        }
        panelWidth = 0;
        for (int i = 0; i < count; i++) {
            widths[i] = client.textRenderer.getWidth(rows[i]);
            panelWidth = Math.max(panelWidth, widths[i] + 6);
        }
    }

    @Override public void paint(DrawContext ctx, MinecraftClient client, boolean editing) {
        if (iconWidth > 0) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, icon, iconX(),
                0, 0, 0, ICON.width(), ICON.height(), 256, 256, 256, 256);
        for (int i = 0; i < count; i++) {
            int space = panelWidth - widths[i];
            int x = right ? space - 3 : iconWidth + (centered ? space / 2 : 3);
            ctx.drawText(client.textRenderer, rows[i], x, 3 + i * 10, 0xFFFFFFFF, textShadow.isValue());
        }
    }
}
