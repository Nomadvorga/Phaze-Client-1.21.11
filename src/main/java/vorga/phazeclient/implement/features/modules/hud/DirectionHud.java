package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.implement.waypoints.WaypointRenderer;
import vorga.phazeclient.mixins.TeamViewTabAccessor;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public final class DirectionHud extends RectHudModule implements HudContent {
    private static final DirectionHud INSTANCE = new DirectionHud();
    public static DirectionHud getInstance() { return INSTANCE; }
    private static final Bounds SIMPLE = new Bounds(24, 24), LEGACY = new Bounds(65, 12), DIAL = new Bounds(128, 128);
    private Bounds stripBounds;

    public final SelectSetting style = new SelectSetting("HUD Style", "Choose a strip, direction label or rotating needle")
            .value("Normal", "Legacy", "Simple", "Compass").selected("Normal");
    public final ValueSetting hudLength = new ValueSetting("Width", "Length of the direction strip")
            .range(168, 448).step(1).setValue(280).visible(this::strip);
    public final BooleanSetting showWithTab = new BooleanSetting("Show With Tab", "Keep the compass visible beside the player list").setValue(false);
    public final BooleanSetting bold = new BooleanSetting("Bold Directions", "Use heavier letters for compass points").setValue(false).visible(this::strip);
    public final BooleanSetting showIntermediate = new BooleanSetting("Show Intermediate", "Include diagonal directions").setValue(true);
    public final BooleanSetting showMarker = new BooleanSetting("Show Marker", "Mark the center of the scale").setValue(true)
            .visible(() -> strip() || legacy());
    public final BooleanSetting showDegreeNumber = new BooleanSetting("Show Marker Value", "Show the camera angle above the strip")
            .setValue(true).visible(this::strip);
    public final ColorSetting markerColor = new ColorSetting("Marker Color", "Tint the center indicator and degree value")
            .value(0xFFFFFFFF).noAlpha().visible(() -> (showMarker.isVisible() && showMarker.isValue()) || (strip() && showDegreeNumber.isValue()));
    public final ValueSetting smoothness = new ValueSetting("Smoothness", "Use 1 for immediate camera tracking")
            .range(1, 20).step(1).setValue(1);
    public final SelectSetting teammates = position("Teammates", "Above");
    public final SelectSetting waypoints = position("Waypoints", "Above");
    public final SelectSetting external = position("External Markers", "Below");
    public final BooleanSetting showTeammates = onDial("Show Teammates", "Show visible members of your team");
    public final BooleanSetting showWaypoints = onDial("Show Waypoints", "Show your saved points");
    public final BooleanSetting showExternal = onDial("Show External Markers", "Show temporary pins and shared points");

    private final List<WeakReference<AbstractClientPlayerEntity>> allies = new ArrayList<>();
    private WeakReference<ClientWorld> world = new WeakReference<>(null);
    private long lastFrame;
    private float heading;

    private DirectionHud() {
        super("direction_hud", "Direction", 0, 17, 1);
        settings().clear();
        background.setDefaultValue(false);
        background.reset();
        textShadow.setDefaultValue(false);
        textShadow.reset();
        background.visible(() -> !legacy());
        border.visible(this::drawsBackground);
        borderColor.visible(() -> drawsBackground() && border.isValue());
        borderThickness.visible(borderColor::isVisible);
        backgroundPreset.visible(this::drawsBackground);
        colorBrightness.visible(() -> drawsBackground() && !isVanillaPreset() && !isCustomColorPreset());
        customBackgroundColor.visible(() -> drawsBackground() && isCustomColorPreset());
        backgroundOpacity.visible(() -> drawsBackground() && !isVanillaPreset());
        backgroundBlurRadius.visible(this::drawsBackground);
        cornerRounding.visible(this::drawsBackground);
        setup(mainSection, style, showWithTab, background, border, borderThickness, borderColor,
                new SectionSetting("Compass Settings"), hudLength, smoothness, showIntermediate, bold,
                textShadow, textColor, showMarker, showDegreeNumber, markerColor,
                new SectionSetting("Map Markers"), teammates, waypoints, external, showTeammates, showWaypoints, showExternal);
        pair(showWithTab, background);
        pair(borderThickness, borderColor);
        pair(hudLength, smoothness);
        pair(showIntermediate, bold);
        pair(textShadow, textColor);
        pair(showMarker, showDegreeNumber);
        pair(teammates, waypoints);
        pair(showTeammates, showWaypoints);
        setupHudBackground();
    }

    private SelectSetting position(String name, String initial) {
        return new SelectSetting(name, "Place above or below the strip, or hide")
                .value("Above", "Below", "None").selected(initial).visible(this::strip);
    }
    private BooleanSetting onDial(String name, String hint) {
        return new BooleanSetting(name, hint).setValue(true).visible(this::dial);
    }
    private boolean strip() { return style.isSelected("Normal"); }
    private boolean dial() { return style.isSelected("Compass"); }
    private boolean legacy() { return style.isSelected("Legacy"); }
    @Override public boolean drawsBackground() { return !legacy() && background.isValue(); }
    @Override public int getResolvedBackgroundColor(MinecraftClient client) {
        return isVanillaPreset() ? 0x6F000000 : super.getResolvedBackgroundColor(client);
    }
    @Override public String getIcon() { return "direction_hud.png"; }
    @Override public String getDescription() { return "Shows your heading, nearby teammates and marked destinations"; }

    @Override float topOverhang() { return topInset() * getRenderHudScale(); }
    @Override float bottomOverhang() { return bottomInset() * getRenderHudScale(); }

    public int topInset() {
        if (!strip()) return 0;
        if (showDegreeNumber.isValue()) return 16;
        if (teammates.isSelected("Above")) return 10;
        if (waypoints.isSelected("Above") || external.isSelected("Above")) return 7;
        return showMarker.isValue() ? 6 : 0;
    }
    public int bottomInset() {
        if (!strip()) return 0;
        if (teammates.isSelected("Below")) return 9;
        return waypoints.isSelected("Below") || external.isSelected("Below") ? 7 : 0;
    }
    private int width() { return Math.clamp(hudLength.getInt(), 168, 448); }
    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (!editing && !showWithTab.isValue() && ((TeamViewTabAccessor) client.inGameHud.getPlayerListHud()).phaze$isPlayerListVisible()) return null;
        return switch (style.getSelected()) {
            case "Simple" -> SIMPLE;
            case "Legacy" -> LEGACY;
            case "Compass" -> DIAL;
            default -> {
                int w = width();
                if (stripBounds == null || stripBounds.width() != w) stripBounds = new Bounds(w, 29);
                yield stripBounds;
            }
        };
    }

    @Override public void deactivate() {
        allies.clear();
        world.clear();
        lastFrame = 0;
    }
    @Override public void tickHud(MinecraftClient client) {
        allies.clear();
        if (!world.refersTo(client.world)) {
            world = new WeakReference<>(client.world);
            lastFrame = 0;
        }
        if (client.player == null || client.world == null || !enabled(teammates, showTeammates)) return;
        var team = client.player.getScoreboardTeam();
        if (team == null) return;
        for (var player : client.world.getPlayers()) {
            if (player == client.player || player.getScoreboardTeam() != team || player.isSpectator() || !player.isAlive()
                    || player.isInvisibleTo(client.player) || !client.player.canSee(player)) continue;
            var entry = client.player.networkHandler.getPlayerListEntry(player.getUuid());
            if (entry != null && client.player.networkHandler.getListedPlayerListEntries().contains(entry)) {
                allies.add(new WeakReference<>(player));
            }
        }
    }

    private boolean enabled(SelectSetting position, BooleanSetting toggle) {
        return dial() ? toggle.isValue() : strip() && !position.isSelected("None");
    }

    @Override public void paint(DrawContext ctx, MinecraftClient client, boolean editing) {
        long now = System.nanoTime();
        float target = client.gameRenderer.getCamera().getYaw();
        float elapsed = (now - lastFrame) * 1e-9f;
        float lag = (smoothness.getValue() - 1) * .012f;
        heading = DirectionScale.normalize(lastFrame == 0 || elapsed > .3f || lag <= 0 ? target
                : heading + MathHelper.wrapDegrees(target - heading) * (float) -Math.expm1(-elapsed / lag));
        lastFrame = now;
        boolean round = dial();
        int span = round ? 128 : width();
        DirectionScale.draw(ctx, client, this, heading, span);
        if ((!round && !strip()) || client.player == null || client.world == null) return;
        double x = client.player.getX(), z = client.player.getZ();
        WaypointRenderer.BearingVisitor point = enabled(waypoints, showWaypoints) ? (px, pz, color) ->
                DirectionScale.pin(ctx, px - x, pz - z, heading, span, round, waypoints.isSelected("Above"), color, false, null) : null;
        WaypointRenderer.BearingVisitor pin = enabled(external, showExternal) ? (px, pz, color) ->
                DirectionScale.pin(ctx, px - x, pz - z, heading, span, round, external.isSelected("Above"), color, true, null) : null;
        if (point != null || pin != null) WaypointRenderer.visitBearings(client.world, point, pin);
        if (pin != null) MarkersHud.getInstance().visitPins(client.world, pin);
        if (!enabled(teammates, showTeammates) || !world.refersTo(client.world)) return;
        for (int i = 0; i < allies.size(); i++) {
            var player = allies.get(i).get();
            if (player == null || player.isRemoved()) continue;
            DirectionScale.pin(ctx, player.getX() - x, player.getZ() - z, heading, span, round,
                    teammates.isSelected("Above"), player.getTeamColorValue(), false, player);
        }
    }
}
