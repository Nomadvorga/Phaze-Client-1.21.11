package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.implement.features.modules.hud.MinimapSurface.View;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.features.modules.chat.StreamerMode;
import vorga.phazeclient.implement.features.modules.world.Waypoints;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.messenger.ChatWorld;
import vorga.phazeclient.implement.waypoints.Waypoint;
import vorga.phazeclient.implement.waypoints.WaypointStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MinimapHud extends RectHudModule implements HudContent {
    private static final MinimapHud INSTANCE = new MinimapHud();
    private static final String[] CARDINALS = {"N", "E", "S", "W"};
    public final ValueSetting mapWidth = new ValueSetting("Map Width", "Width in chunks at normal zoom").range(1, 16).setValue(8);
    public final SelectSetting shape = new SelectSetting("Map Shape", "Outline of the map").value("Square", "Circle").selected("Square");
    public final ValueSetting mapHeight = new ValueSetting("Map Height", "Height in chunks at normal zoom").range(1, 16).setValue(8)
            .visible(() -> !shape.isSelected("Circle"));
    public final ValueSetting zoom = new ValueSetting("Map Zoom", "Magnify terrain inside the map").range(1f, 2f).step(.05f).setValue(1);
    public final BooleanSetting rotate = new BooleanSetting("Rotate With Player", "Keep the direction of travel at the top").setValue(true);
    public final BooleanSetting fitText = new BooleanSetting("Fit Text To Width", "Shrink long lines to the map width").setValue(true);
    public final BooleanSetting mapBorder = new BooleanSetting("Border", "Outline the terrain").setValue(true);
    public final ValueSetting rimWidth = new ValueSetting("Border Thickness", "Width of the map edge").range(1, 5).setValue(1).visible(mapBorder::isValue);
    public final BooleanSetting compass = new BooleanSetting("Compass", "Show cardinal directions").setValue(true);
    public final BooleanSetting compassShadow = new BooleanSetting("Compass Shadow", "Shadow under cardinal directions")
            .setValue(true).visible(compass::isValue);
    public final ColorSetting compassColor = new ColorSetting("Compass Color", "Cardinal directions").value(-1).visible(compass::isValue);
    public final BooleanSetting showCoordinates = new BooleanSetting("Show Coordinates", "Display the current position").setValue(true);
    public final BooleanSetting showBiome = new BooleanSetting("Show Biome", "Display the current biome").setValue(false);
    public final BooleanSetting presetBiomeColor = new BooleanSetting("Preset Biome Color", "Use the biome's natural grass color").setValue(true).visible(showBiome::isValue);
    public final BooleanSetting showClock = new BooleanSetting("Show Clock", "Show world day and time").setValue(false);
    public final BooleanSetting militaryTime = new BooleanSetting("24-Hour Time", "Display hours from 00 to 23").setValue(false).visible(showClock::isValue);
    public final BooleanSetting showAmPm = new BooleanSetting("Show AM/PM", "Include a time suffix").setValue(true)
            .visible(() -> showClock.isValue() && !militaryTime.isValue());
    public final BooleanSetting distant = new BooleanSetting("Show Distant Waypoints", "Pin distant saved waypoints to the map edge").setValue(true);
    public final SelectSetting playerMarker = new SelectSetting("Player Marker", "Your position on the map")
            .value("None", "Circle", "Triangle", "Cross", "Head").selected("Triangle");
    public final ValueSetting playerRadius = new ValueSetting("Player Marker Radius", "Radius of the position marker").range(1, 10).setValue(5)
            .visible(() -> !playerMarker.isSelected("None"));
    public final ColorSetting playerColor = new ColorSetting("Player Marker Color", "Color of your marker").value(0xFF0000FF)
            .visible(() -> !playerMarker.isSelected("None") && !playerMarker.isSelected("Head"));
    public final SelectSetting entityMarker = new SelectSetting("Entity Marker", "Visible creatures in singleplayer")
            .value("None", "Circle", "Triangle", "Head").selected("Head").visible(MinimapHud::showMobSettings);
    public final ValueSetting entityRadius = new ValueSetting("Entity Marker Radius", "Radius of creature symbols").range(1, 10).setValue(1)
            .visible(() -> showMobSettings() && !entityMarker.isSelected("None"));
    public final ValueSetting entityOpacity = new ValueSetting("Entity Marker Opacity", "Visibility of creature symbols").range(0f, 1f).step(.05f).setValue(1)
            .visible(this::showSymbolSettings);
    public final BooleanSetting entityShadow = new BooleanSetting("Entity Marker Shadow", "Shadow under creature symbols").setValue(true)
            .visible(this::showSymbolSettings);
    public final BindSetting fullView = new BindSetting("Full View", "Open or close the terrain map").setKey(GLFW.GLFW_KEY_UNKNOWN);

    private final MinimapSurface surface = new MinimapSurface();
    private final MinimapFaces faces = new MinimapFaces();
    private final MinimapWaypoints pins = new MinimapWaypoints();
    private static final int MOB_HEIGHT_LIMIT = 20;
    private final List<LivingEntity> visible = new ArrayList<>();
    private List<Waypoint> waypoints = List.of();
    private boolean keyHeld;
    private String coordinates = "", clock = "", biome = "";
    private int biomeColor;

    private MinimapHud() {
        super("minimap_hud", "Minimap", 0, 0, 1);
        clearSettings();
        // The map has a masked rim of its own. No rectangular background behind the circle or the footer.
        background.setDefaultValue(false);
        background.reset();
        borderColor.setVisible(mapBorder::isValue);
        setup(mainSection, shape, mapWidth, mapHeight, zoom, rotate, fullView, mapBorder, rimWidth, borderColor,
                new SectionSetting("Compass Settings"), compass, compassShadow, compassColor,
                new SectionSetting("Info Display"), showCoordinates, fitText, showBiome, presetBiomeColor, textShadow, textColor,
                new SectionSetting("Time"), showClock, militaryTime, showAmPm,
                new SectionSetting("Map Markers"), distant, playerMarker, playerRadius, playerColor,
                new SectionSetting("Mob Markers"), entityMarker, entityRadius, entityOpacity, entityShadow);
        pair(mapWidth, mapHeight);
        pair(rotate, fullView);
        pair(rimWidth, borderColor);
        pair(compass, compassShadow);
        pair(showCoordinates, fitText);
        pair(showBiome, presetBiomeColor);
        pair(textShadow, textColor);
        pair(showClock, militaryTime);
        pair(playerRadius, playerColor);
        pair(entityRadius, entityOpacity);
    }

    public static MinimapHud getInstance() { return INSTANCE; }
    @Override public String getIcon() { return "minimap_hud.png"; }
    @Override public String getDescription() { return "Terrain, compass and saved waypoints around your position"; }

    private static boolean showMobSettings() {
        var client = MinecraftClient.getInstance();
        return client == null || client.world == null || client.isInSingleplayer();
    }

    private boolean showSymbolSettings() {
        return showMobSettings() && (entityMarker.isSelected("Triangle") || entityMarker.isSelected("Circle"));
    }

    private int widthPixels() { return MathHelper.clamp(mapWidth.getInt(), 1, 16) * 16; }
    private int heightPixels() { return MathHelper.clamp(mapHeight.getInt(), 1, 16) * 16; }

    private View view(MinecraftClient client, float delta) {
        boolean round = shape.isSelected("Circle");
        int w = widthPixels();
        int h = round ? w : heightPixels();
        double angle = rotate.isValue() ? Math.toRadians(180 - client.player.getLerpedYaw(delta)) : 0;
        int radius = MathHelper.clamp(client.options.getViewDistance().getValue() * 2, 2, 14);
        double pixels = MathHelper.clamp(zoom.getValue(), 1, 2) + (14 - radius) * (4.5 / 14);
        var pos = client.player.getLerpedPos(delta);
        return new View(w, h, pos.x, pos.z, pixels, Math.cos(angle), Math.sin(angle), round,
                mapBorder.isValue() ? rimWidth.getInt() : 0, borderColor.getColor());
    }

    @Override public void deactivate() {
        keyHeld = false;
        releaseResources(MinecraftClient.getInstance());
    }

    public void releaseResources(MinecraftClient client) {
        faces.clear();
        pins.clear();
        visible.clear();
        waypoints = List.of();
        coordinates = clock = biome = "";
        surface.reset(client);
    }

    @Override public void tickHud(MinecraftClient client) {
        if (client.world == null || client.player == null) { deactivate(); return; }
        int key = fullView.getKey();
        long handle = client.getWindow().getHandle();
        boolean held = key >= GLFW.GLFW_KEY_SPACE && key <= GLFW.GLFW_KEY_LAST
                ? GLFW.glfwGetKey(handle, key) == GLFW.GLFW_PRESS
                : key >= 2 && key <= GLFW.GLFW_MOUSE_BUTTON_LAST && GLFW.glfwGetMouseButton(handle, key) == GLFW.GLFW_PRESS;
        if (held && !keyHeld && client.isWindowFocused()) {
            if (client.currentScreen == null) openFullView(client);
            else if (client.currentScreen instanceof MapScreen screen) screen.close();
        }
        keyHeld = held;
        View view = client.currentScreen instanceof MapScreen screen ? screen.view(1) : view(client, 1);
        surface.update(client, view);
        boolean hide = StreamerMode.getInstance().isHideCoordinatesEnabled();
        coordinates = !hide && showCoordinates.isValue() ? String.format(Locale.ROOT, "%.2f, %.2f, %.2f",
                client.player.getX(), client.player.getY(), client.player.getZ()) : "";
        clock = showClock.isValue() ? formatTime(client.world.getTimeOfDay(), militaryTime.isValue(), showAmPm.isValue()) : "";
        biome = "";
        if (showBiome.isValue()) {
            var entry = client.world.getBiome(client.player.getBlockPos());
            biome = entry.getKey().map(k -> Text.translatable(k.getValue().toTranslationKey("biome")).getString()).orElse("");
            biomeColor = 0xFF000000 | entry.value().getGrassColorAt(client.player.getX(), client.player.getZ());
        }
        refreshWaypoints();
        collectMobs(client, view);
    }

    private void refreshWaypoints() {
        waypoints = Waypoints.getInstance().isEnabled()
                ? WaypointStore.get().snapshot(WaypointStore.currentWorldKey(), ChatWorld.dimension()) : List.of();
    }

    private void collectMobs(MinecraftClient client, View view) {
        visible.clear();
        if (!client.isInSingleplayer() || entityMarker.isSelected("None")
                || (!entityMarker.isSelected("Head") && entityOpacity.getValue() <= 0)) return;
        double rangeSquared = view.markerRangeSquared();
        Entity camera = client.getCameraEntity();
        double level = client.player.getY();
        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity mob) || mob instanceof PlayerEntity || mob == camera
                    || mob.age <= 2 || mob.isRemoved() || !mob.isAlive() || mob.isSpectator()) continue;
            if (Math.abs(mob.getY() - level) >= MOB_HEIGHT_LIMIT) continue;
            double dx = mob.getX() - view.x(), dz = mob.getZ() - view.z();
            if (dx * dx + dz * dz <= rangeSquared && !mob.isInvisibleTo(client.player)) visible.add(mob);
        }
    }

    static float markerOpacity(float verticalDistance) {
        return Math.max(0f, 1f - Math.abs(verticalDistance) / MOB_HEIGHT_LIMIT);
    }

    static String formatTime(long ticks, boolean military, boolean amPm) {
        int minutes = (int) (Math.floorMod(ticks, 24000L) * 60 / 1000);
        int hour = (minutes / 60 + 6) % 24;
        return String.format(Locale.ROOT, "Day %d, %02d:%02d%s", Math.floorDiv(ticks, 24000),
                military ? hour : (hour + 11) % 12 + 1, minutes % 60, military || !amPm ? "" : hour < 12 ? " AM" : " PM");
    }

    private String positionLabel() {
        return StreamerMode.getInstance().isHideCoordinatesEnabled() ? "" : coordinates;
    }

    private int panelWidth(MinecraftClient client, int width, String position) {
        if (fitText.isValue()) return width;
        var font = client.textRenderer;
        return Math.max(Math.max(width, font.getWidth(position)), Math.max(font.getWidth(clock), font.getWidth(biome)));
    }

    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (client.player == null || client.world == null || client.currentScreen instanceof MapScreen) return null;
        int width = widthPixels(), height = shape.isSelected("Circle") ? width : heightPixels();
        String position = positionLabel();
        int lines = (position.isEmpty() ? 0 : 1) + (clock.isEmpty() ? 0 : 1) + (biome.isEmpty() ? 0 : 1);
        return new Bounds(panelWidth(client, width, position), height + (lines == 0 ? 0 : 1 + lines * (client.textRenderer.fontHeight + 1)));
    }

    @Override public void paint(DrawContext context, MinecraftClient client, boolean editing) {
        if (client.player == null || client.world == null || client.currentScreen instanceof MapScreen) return;
        String position = positionLabel();
        float delta = client.getRenderTickCounter().getTickProgress(false);
        View v = view(client, delta);
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate((panelWidth(client, v.width(), position) - v.width()) / 2f, 0);
            drawMap(context, client, v, delta, 0, 0, null);
            int color = textColor.getColor();
            float y = caption(context, client, v.width(), v.height() + 3, position, color);
            y = caption(context, client, v.width(), y, clock, color);
            caption(context, client, v.width(), y, biome, presetBiomeColor.isValue() ? biomeColor : color);
        } finally { matrices.popMatrix(); }
    }

    private float caption(DrawContext context, MinecraftClient client, int width, float top, String text, int color) {
        if (text.isEmpty()) return top;
        int length = client.textRenderer.getWidth(text);
        float factor = fitText.isValue() && length > width ? width / (float) length : 1;
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate((width - length * factor) / 2, top);
            matrices.scale(factor, factor);
            context.drawText(client.textRenderer, text, 0, 0, color, textShadow.isValue());
        } finally { matrices.popMatrix(); }
        return top + (client.textRenderer.fontHeight + 1) * factor;
    }

    private void drawMap(DrawContext context, MinecraftClient client, View v, float delta,
                         double playerX, double playerZ, Waypoint dragging) {
        surface.draw(context, client, v);
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate(v.width() * .5f, v.height() * .5f);
            drawMobs(context, client, v, delta);
            pins.project(v, waypoints, Waypoints.getInstance().maxDistance.getValue(), distant.isValue());
            pins.draw(context, dragging);
            marker(context, v, playerX, playerZ, client.player.getLerpedYaw(delta),
                    playerMarker.getSelected(), playerRadius.getInt(), playerColor.getColor(), client.player);
            if (compass.isValue()) {
                double dx = v.sin(), dy = -v.cos();
                for (String name : CARDINALS) {
                    label(context, client, v, name, dx * 512, dy * 512, compassColor.getColor());
                    double oldX = dx;
                    dx = -dy;
                    dy = oldX;
                }
            }
        } finally { matrices.popMatrix(); }
    }

    private void label(DrawContext context, MinecraftClient client, View v, String text, double x, double y, int color) {
        double factor = Math.max(1, v.extent(x, y, 5));
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate((float) (x / factor - client.textRenderer.getWidth(text) * .5), (float) (y / factor - 4));
            context.drawText(client.textRenderer, text, 0, 0, color, compassShadow.isValue());
        } finally { matrices.popMatrix(); }
    }

    private void drawMobs(DrawContext context, MinecraftClient client, View v, float delta) {
        if (visible.isEmpty() || !client.isInSingleplayer() || entityMarker.isSelected("None")) return;
        boolean heads = entityMarker.isSelected("Head"), triangles = entityMarker.isSelected("Triangle");
        int opacity = (int) (255 * entityOpacity.getValue());
        if (!heads && opacity == 0) return;
        int size = Math.min(entityRadius.getInt(), Math.min(v.width(), v.height()) / 2 - 1);
        double level = MathHelper.lerp(delta, client.player.lastY, client.player.getY());
        double rotation = triangles ? Math.atan2(v.sin(), v.cos()) : 0;
        var matrices = context.getMatrices();
        for (int i = 0; i < visible.size(); i++) {
            LivingEntity mob = visible.get(i);
            if (mob.isRemoved() || mob.getEntityWorld() != client.world) continue;
            double dx = MathHelper.lerp(delta, mob.lastX, mob.getX()) - v.x();
            double dz = MathHelper.lerp(delta, mob.lastZ, mob.getZ()) - v.z();
            double x = v.projectX(dx, dz), y = v.projectY(dx, dz);
            if (v.extent(x, y, size + 1) > 1) continue;
            int alpha = opacity;
            if (heads) {
                double dy = MathHelper.lerp(delta, mob.lastY, mob.getY()) - level;
                alpha = (int) (255 * markerOpacity((float) dy));
                if (alpha == 0) continue;
            }
            matrices.pushMatrix();
            try {
                matrices.translate((float) x, (float) y);
                // Resolve a game model only for heads that actually reach this frame.
                if (heads) {
                    var face = faces.get(client, mob);
                    if (face != null) {
                        face.draw(context, size, alpha);
                        continue;
                    }
                }
                var colors = MinimapPalette.forMob(mob.getType());
                if (triangles) matrices.rotate((float) (Math.toRadians(mob.getLerpedYaw(delta) + 180) + rotation));
                if (!heads && entityShadow.isValue()) {
                    MinimapSurface.symbol(context, size + .5f, (alpha << 24) | colors.edge, triangles);
                }
                MinimapSurface.symbol(context, size, (alpha << 24) | colors.fill, triangles);
            } finally { matrices.popMatrix(); }
        }
    }

    private static void marker(DrawContext context, View v, double dx, double dz, float yaw, String type, int radius,
                               int color, AbstractClientPlayerEntity player) {
        if (type.equals("None") || (!type.equals("Head") && color >>> 24 == 0)) return;
        radius = Math.min(radius, Math.min(v.width(), v.height()) / 2 - 1);
        double x = v.projectX(dx, dz), y = v.projectY(dx, dz);
        if (v.extent(x, y, radius + 1) > 1) return;
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate((float) x, (float) y);
            switch (type) {
                case "Head" -> PlayerSkinDrawer.draw(context, player.getSkin(), -radius, -radius, radius * 2);
                case "Triangle", "Circle" -> {
                    boolean triangle = type.equals("Triangle");
                    if (triangle) matrices.rotate((float) (Math.toRadians(yaw + 180) + Math.atan2(v.sin(), v.cos())));
                    MinimapSurface.symbol(context, radius, color, triangle);
                }
                case "Cross" -> {
                    context.fill(-radius, 0, radius + 1, 1, color);
                    context.fill(0, -radius, 1, radius + 1, color);
                }
            }
        } finally { matrices.popMatrix(); }
    }

    void openFullView(MinecraftClient client) {
        refreshWaypoints();
        client.setScreen(new MapScreen());
    }

    private final class MapScreen extends Screen {
        private double offsetX, offsetZ, pixels = 1;
        private View displayed;
        private Waypoint grabbed;
        private String grabWorld;
        private double grabX, grabY, startX, startY;
        private boolean dragging, panning;

        private MapScreen() { super(Text.literal("Minimap")); }
        @Override public boolean shouldPause() { return false; }

        private View view(float delta) {
            var pos = client.player.getLerpedPos(delta);
            return new View(384, 384, pos.x + offsetX, pos.z + offsetZ,
                    pixels, 1, 0, false, 0, 0);
        }

        private int side() { return Math.max(1, Math.min(width - 12, height - 36)); }

        private double mapX(double x) { return (x - width * .5) * 384 / side(); }
        private double mapY(double y) { return (y - 6 - side() * .5) * 384 / side(); }

        private boolean canDrop(double x, double y) {
            return displayed.extent(x, y, 0) <= 1 && displayed.extent(x - grabX, y - grabY, 0) <= 1;
        }

        private boolean active(Waypoint point, String world) {
            return isEnabled() && Waypoints.getInstance().isEnabled() && world != null
                    && world.equals(WaypointStore.currentWorldKey()) && point.dimension().equals(ChatWorld.dimension())
                    && point.equals(WaypointStore.get().find(world, point.id()));
        }

        private void resetGesture() {
            grabbed = null;
            grabWorld = null;
            dragging = panning = false;
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            if (!isEnabled() || client == null || client.player == null || client.world == null) return;
            context.fill(0, 0, width, height, 0xDB0F1118);
            int size = side();
            float progress = client.getRenderTickCounter().getTickProgress(false);
            View current = displayed = view(progress);
            if (grabbed != null && !active(grabbed, grabWorld)) resetGesture();
            double mx = mapX(mouseX), my = mapY(mouseY);
            float scale = size / 384f;
            var matrices = context.getMatrices();
            matrices.pushMatrix();
            try {
                matrices.translate((width - size) / 2f, 6);
                matrices.scale(scale, scale);
                drawMap(context, client, current, progress, -offsetX, -offsetZ, dragging ? grabbed : null);
                if (dragging && canDrop(mx, my)) {
                    MinimapWaypoints.drawPin(context, mx - grabX, my - grabY, grabbed.color(), false);
                }
            } finally { matrices.popMatrix(); }
            int color = textColor.getColor();
            String center = StreamerMode.getInstance().isHideCoordinatesEnabled() ? "Map" : String.format(Locale.ROOT,
                    "X %.0f   Z %.0f", current.x(), current.z());
            context.drawCenteredTextWithShadow(textRenderer, center + "   " + pixels + "×", width / 2, size + 10, color);
            context.drawCenteredTextWithShadow(textRenderer, Lang.t("setting.description.minimap.controls"), width / 2, size + 22, color);
            if (dragging) {
                double x = current.x() + (mx - grabX) / pixels, z = current.z() + (my - grabY) / pixels;
                tooltip(context, mouseX, mouseY, grabbed, x, z, canDrop(mx, my) ? Lang.t("setting.release_to_move") : Lang.t("setting.release_to_cancel"));
            } else if (!panning) {
                var hit = pins.hit(mx, my);
                if (hit != null) {
                    String hint = hit.pinned ? Lang.t("setting.off_map") : Lang.t("setting.drag_to_move");
                    if (!StreamerMode.getInstance().isHideCoordinatesEnabled()) hint += "  ·  " + Lang.t("setting.right_click_to_edit");
                    tooltip(context, mouseX, mouseY, hit.point, hit.point.x(), hit.point.z(), hint);
                }
            }
        }

        private void tooltip(DrawContext context, int x, int y, Waypoint point, double wx, double wz, String hint) {
            String name = point.name().isBlank() ? "Waypoint" : point.name();
            String location = StreamerMode.getInstance().isHideCoordinatesEnabled() ? ""
                    : "X " + MathHelper.floor(wx) + (dragging ? "" : "   Y " + point.blockY()) + "   Z " + MathHelper.floor(wz);
            int line = textRenderer.fontHeight + 2;
            int w = Math.max(textRenderer.getWidth(name), Math.max(textRenderer.getWidth(location), textRenderer.getWidth(hint))) + 10;
            int h = (location.isEmpty() ? 2 : 3) * line + 6;
            int left = Math.max(1, x + 9 + w < width ? x + 9 : x - w - 9);
            int top = Math.max(1, y + 9 + h < height ? y + 9 : y - h - 9);
            context.fill(left, top, left + w, top + h, 0xEF10131B);
            context.fill(left, top, left + 2, top + h, point.color());
            context.drawText(textRenderer, name, left + 6, top + 4, -1, false);
            if (!location.isEmpty()) context.drawText(textRenderer, location, left + 6, top + 4 + line, 0xFFDBDFE5, false);
            context.drawText(textRenderer, hint, left + 6, top + h - line - 2, 0xFFA6B5C9, false);
        }

        @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
            if (grabbed != null) return true;
            pixels = MathHelper.clamp(pixels + Math.signum(vertical) * .5, 1, 8);
            return true;
        }

        @Override public boolean mouseClicked(Click click, boolean twice) {
            if (displayed == null || client.player == null || client.world == null) return false;
            double x = mapX(click.x()), y = mapY(click.y());
            var hit = pins.hit(x, y);
            if (click.button() == 1) {
                if (grabbed != null) { resetGesture(); return true; }
                if (hit == null || StreamerMode.getInstance().isHideCoordinatesEnabled()) offsetX = offsetZ = 0;
                else {
                    String world = WaypointStore.currentWorldKey();
                    if (active(hit.point, world)) {
                        MenuScreen.INSTANCE.openGui();
                        MenuScreen.INSTANCE.openWaypointEditor(world, hit.point, true, ChatWorld.serverLabel());
                    }
                }
                return true;
            }
            if (click.button() == 0) {
                resetGesture();
                if (hit == null) panning = displayed.extent(x, y, 0) <= 1;
                else if (!hit.pinned) {
                    grabbed = hit.point;
                    grabWorld = WaypointStore.currentWorldKey();
                    grabX = x - hit.x;
                    grabY = y - hit.y;
                    startX = click.x();
                    startY = click.y();
                }
                return true;
            }
            return super.mouseClicked(click, twice);
        }

        @Override public boolean mouseDragged(Click click, double dx, double dy) {
            if (click.button() != 0) return false;
            if (grabbed != null) {
                if (Math.hypot(click.x() - startX, click.y() - startY) >= 2) dragging = true;
                return true;
            }
            if (!panning) return false;
            double blocks = 384 / (side() * pixels);
            offsetX = MathHelper.clamp(offsetX - dx * blocks, -192, 192);
            offsetZ = MathHelper.clamp(offsetZ - dy * blocks, -192, 192);
            return true;
        }

        @Override public boolean mouseReleased(Click click) {
            if (click.button() != 0) return super.mouseReleased(click);
            try {
                if (!dragging || client.world == null || client.player == null || !active(grabbed, grabWorld)) return true;
                double mx = mapX(click.x()), my = mapY(click.y());
                if (!canDrop(mx, my)) return true;
                double x = displayed.x() + (mx - grabX) / displayed.zoom();
                double z = displayed.z() + (my - grabY) / displayed.zoom();
                double y = MinimapWaypoints.landingY(client.world, x, z, grabbed.y());
                if (WaypointStore.get().move(grabWorld, grabbed, x, y, z)) refreshWaypoints();
                return true;
            } finally { resetGesture(); }
        }
    }
}
