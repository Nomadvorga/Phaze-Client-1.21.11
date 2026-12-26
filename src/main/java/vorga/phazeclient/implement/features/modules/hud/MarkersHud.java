package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.implement.features.modules.other.StreamerMode;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;

/** Temporary local points. No waypoint storage or chat transport is involved. */
public final class MarkersHud extends RectHudModule implements HudContent {
    private static final MarkersHud INSTANCE = new MarkersHud();
    public static MarkersHud getInstance() { return INSTANCE; }
    private static final int HOLD_MS = 200;
    private enum Kind { NORMAL, DANGER, INFO, INTEREST }
    private record Target(Vec3d point, BlockPos block, String label, ItemStack icon) {}
    private record Pin(Target target, Kind kind, long created) {}
    private final ArrayDeque<Pin> pins = new ArrayDeque<>();
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private WeakReference<ClientWorld> world = new WeakReference<>(null);
    private long pressedAt = -1;
    private String status;
    private Kind statusKind;

    public final BindSetting markerKey = new BindSetting("Place Marker", "Tap to mark. Hold for a choice of four markers").setKey(GLFW.GLFW_KEY_UNKNOWN);
    public final BindSetting clearKey = new BindSetting("Clear Markers", "Remove all temporary markers").setKey(GLFW.GLFW_KEY_UNKNOWN);
    public final BooleanSetting middleRemove = new BooleanSetting("Middle Click Remove", "Aim at a pin and click the mouse wheel to remove it").setValue(true);
    public final BooleanSetting notifyChat = new BooleanSetting("Chat Notify", "Show a private chat line when you mark a point").setValue(false);
    public final BooleanSetting animated = new BooleanSetting("Animate Marker", "Let new pins drop into place").setValue(true);
    public final BooleanSetting compact = new BooleanSetting("Compact Mode", "Draw only the colored symbols in the world").setValue(false);
    public final BooleanSetting timer = new BooleanSetting("Show Timer", "Show the latest point and its remaining seconds").setValue(true);
    public final ValueSetting lifetime = new ValueSetting("Visible Duration", "Seconds before a marker disappears").range(5,120).step(1).setValue(20);
    public final ValueSetting volume = new ValueSetting("Ding Volume", "Volume when creating a local marker").range(0,1).step(.05f).setValue(.5f);
    public final SelectSetting owner = visibility("Show Owner", "Always");
    public final SelectSetting description = visibility("Show Description", "Hover");
    public final SelectSetting coords = visibility("Show Coordinates", "Never");
    public final SelectSetting distance = visibility("Show Distance", "Hover");
    public final SelectSetting ownerMode = new SelectSetting("Owner Display", "Your avatar or a local label")
            .value("Head", "Name").selected("Head").visible(() -> !compact.isValue() && !owner.isSelected("Never"));
    public final TextSetting suffix = new TextSetting("Owner Suffix", "Text after the owner label").setText(" • Pin").setMax(28)
            .visible(() -> ownerMode.isVisible() && ownerMode.isSelected("Name"));
    public final SelectSetting descriptionMode = new SelectSetting("Description Display", "Use the block icon when available or a short name")
            .value("Icon", "Text").selected("Icon").visible(() -> !compact.isValue() && !description.isSelected("Never"));
    public final ColorSetting normal = color("Marker Color", 0xFF68E499);
    public final ColorSetting danger = color("Danger Color", 0xFFFF5157);
    public final ColorSetting info = color("Info Color", 0xFF5FC7FF);
    public final ColorSetting interest = color("Interest Color", 0xFFFFC14A);
    private ColorSetting color(String name, int argb) { return new ColorSetting(name, "Color of the symbol and its timer").value(argb); }
    private SelectSetting visibility(String name, String initial) {
        return new SelectSetting(name, "Hover shows details while the crosshair is near the pin")
                .value("Never", "Hover", "Always").selected(initial).visible(() -> !compact.isValue());
    }
    private MarkersHud() {
        super("markers_hud", "Markers", 0, 0, 1);
        settings().clear();
        background.setDefaultValue(false);
        background.reset();
        setup(mainSection, middleRemove, notifyChat, lifetime, volume,
                new SectionSetting("Hotkeys"), markerKey, clearKey,
                new SectionSetting("Marker Display"), animated, compact, timer, textShadow, textColor,
                new SectionSetting("Marker Details"), owner, ownerMode, suffix, description, descriptionMode, coords, distance,
                new SectionSetting("Marker Colors"), normal, danger, info, interest,
                new SectionSetting("Background Settings"), background, backgroundPreset,
                customBackgroundColor, colorBrightness, backgroundOpacity);
        pair(lifetime, volume);
        pair(markerKey, clearKey);
        pair(animated, compact);
        pair(textShadow, textColor);
        pair(normal, danger);
        pair(info, interest);
        pair(colorBrightness, backgroundOpacity);
    }
    @Override public String getIcon() { return "markers_hud.png"; }
    @Override public String getDescription() { return "Place short-lived markers only you can see. Set a key, then tap or hold it to mark a point"; }
    @Override public void deactivate() {
        pins.clear();
        recent.clear();
        world.clear();
        pressedAt = -1;
    }
    private boolean inWorld(MinecraftClient client) {
        if (!world.refersTo(client.world)) {
            deactivate();
            world = new WeakReference<>(client.world);
        }
        return client.player != null && client.world != null;
    }
    @Override public void tickHud(MinecraftClient client) {
        if (!inWorld(client)) return;
        long now = Util.getMeasuringTimeMs();
        while (!pins.isEmpty() && remaining(pins.peek(), now) <= 0) pins.removeFirst();
        if (client.currentScreen != null || !client.isWindowFocused()) pressedAt = -1;
        if (pressedAt >= 0 && now - pressedAt >= HOLD_MS) {
            pressedAt = -1;
            Target target = aim(client);
            if (target != null) client.setScreen(new Wheel(target));
        }
    }
    private long remaining(Pin pin, long now) { return pin.created + lifetime.getInt() * 1000L - now; }
    public void onInput(int key, int action) {
        if (key < 0 || action == GLFW.GLFW_REPEAT || !isEnabled()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (!inWorld(client)) return;
        if (client.currentScreen instanceof Wheel wheel && key == markerKey.getKey() && action == GLFW.GLFW_RELEASE) {
            wheel.released = true;
            return;
        }
        if (client.currentScreen != null || !client.isWindowFocused()) { pressedAt = -1; return; }
        if (action == GLFW.GLFW_PRESS) {
            if (key == clearKey.getKey()) {
                pins.clear();
                pressedAt = -1;
                return;
            }
            if (key == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && middleRemove.isValue()) {
                var iterator = pins.descendingIterator();
                while (iterator.hasNext()) {
                    Vec3d pos = client.gameRenderer.project(iterator.next().target.point);
                    if (onScreen(pos) && hover(pos, client.getWindow().getWidth(), client.getWindow().getHeight())) {
                        iterator.remove();
                        return;
                    }
                }
            }
            if (key == markerKey.getKey()) pressedAt = Util.getMeasuringTimeMs();
        } else if (key == markerKey.getKey() && pressedAt >= 0) {
            pressedAt = -1;
            Target target = aim(client);
            if (target != null) place(client, target, Kind.NORMAL);
        }
    }
    private static Target aim(MinecraftClient client) {
        if (client.crosshairTarget instanceof EntityHitResult hit && !hit.getEntity().isInvisibleTo(client.player)) {
            var entity = hit.getEntity();
            String label = entity instanceof PlayerEntity ? "Player" : entity.getType().getName().getString();
            return new Target(hit.getPos(), entity.getBlockPos(), label, ItemStack.EMPTY);
        }
        HitResult result = client.player.raycast(client.gameRenderer.getViewDistanceBlocks(), 1, false);
        if (!(result instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;
        var block = client.world.getBlockState(hit.getBlockPos()).getBlock();
        return new Target(hit.getPos(), hit.getBlockPos(), block.getName().getString(), block.asItem().getDefaultStack());
    }
    private void place(MinecraftClient client, Target target, Kind kind) {
        long now = Util.getMeasuringTimeMs();
        while (!recent.isEmpty() && now - recent.peek() >= 5000) recent.removeFirst();
        if (recent.size() >= 4) {
            client.player.sendMessage(Text.literal("Give your markers a moment to settle"), true);
            return;
        }
        recent.addLast(now);
        pins.removeIf(pin -> pin.target.point.squaredDistanceTo(target.point) < 1.35 * 1.35);
        if (pins.size() >= 12) pins.removeFirst();
        pins.addLast(new Pin(target, kind, now));
        if (notifyChat.isValue()) client.inGameHud.getChatHud().addMessage(Text.literal("Marked " + target.label).withColor(tint(kind) & 0xFFFFFF));
        if (volume.getValue() > 0) client.getSoundManager().play(PositionedSoundInstance.ui(
                SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, kind == Kind.DANGER ? .75f : 1.3f, volume.getValue()));
    }
    private int tint(Kind kind) {
        return (switch (kind) { case NORMAL -> normal; case DANGER -> danger; case INFO -> info; case INTEREST -> interest; }).getColor();
    }
    private static boolean onScreen(Vec3d p) {
        return p.z >= -1 && p.z < 1 && Math.abs(p.x) <= 1 && Math.abs(p.y) <= 1;
    }
    private boolean hover(Vec3d p, int width, int height) {
        return Math.hypot(p.x * width, p.y * height) < 28 * getRenderHudScale();
    }
    private static boolean show(SelectSetting option, boolean hovered) {
        return option.isSelected("Always") || hovered && option.isSelected("Hover");
    }
    void visitPins(ClientWorld current, vorga.phazeclient.implement.waypoints.WaypointRenderer.BearingVisitor visitor) {
        if (!isEnabled() || !world.refersTo(current)) return;
        long now = Util.getMeasuringTimeMs();
        for (Pin pin : pins) {
            Vec3d point = pin.target.point;
            if (remaining(pin, now) > 0) visitor.accept(point.x, point.z, tint(pin.kind));
        }
    }

    public void renderPins(DrawContext ctx, MinecraftClient client) {
        if (!isEnabled() || pins.isEmpty() || client.options.hudHidden || client.player == null || !world.refersTo(client.world)) return;
        float scale = getRenderHudScale() / client.getWindow().getScaleFactor();
        long now = Util.getMeasuringTimeMs();
        var matrices = ctx.getMatrices();
        for (Pin pin : pins) {
            Vec3d screen = client.gameRenderer.project(pin.target.point);
            if (!onScreen(screen) || remaining(pin, now) <= 0) continue;
            float x = (float)((1 + screen.x) * ctx.getScaledWindowWidth() * .5);
            float y = (float)((1 - screen.y) * ctx.getScaledWindowHeight() * .5);
            boolean hovered = hover(screen, client.getWindow().getWidth(), client.getWindow().getHeight());
            float lift = animated.isValue() ? (float)(8 * Math.pow(Math.max(0, 1 - (now - pin.created) / 200d), 2)) : 0;
            matrices.pushMatrix();
            try {
                matrices.translate(x, y);
                matrices.scale(scale, scale);
                matrices.translate(0, -10 - lift);
                drawPin(ctx, client, pin, hovered);
            } finally { matrices.popMatrix(); }
        }
    }
    private void drawPin(DrawContext ctx, MinecraftClient client, Pin pin, boolean hovered) {
        var font = client.textRenderer;
        int color = tint(pin.kind);
        symbol(ctx, pin.kind, 0, -4, color);
        if (compact.isValue()) return;
        boolean withOwner = show(owner, hovered), withDesc = show(description, hovered);
        boolean head = withOwner && ownerMode.isSelected("Head");
        boolean item = withDesc && descriptionMode.isSelected("Icon") && !pin.target.icon.isEmpty();
        StringBuilder line = new StringBuilder();
        if (withOwner && !head) line.append("You").append(suffix.getText());
        if (withDesc && !item) line.append(' ').append(pin.target.label);
        if (show(distance, hovered)) line.append(' ').append(Math.round(Math.sqrt(client.player.squaredDistanceTo(pin.target.point)))).append("m");
        if (show(coords, hovered) && !StreamerMode.getInstance().isHideCoordinatesEnabled()) line.append("  ").append(pin.target.block.toShortString());
        String label = line.toString().strip();
        int width = font.getWidth(label) + (head ? 11 : 0) + (item ? 18 : 0);
        if (width == 0) return;
        int x = -width / 2;
        if (background.isValue()) ctx.fill(x - 3, item ? -31 : -28, x + width + 3, item ? -11 : -14, getResolvedBackgroundColor(client));
        if (head) { PlayerSkinDrawer.draw(ctx, client.player.getSkin(), x, -25, 9); x += 11; }
        if (item) { ctx.drawItem(pin.target.icon, x, -29); x += 18; }
        if (!label.isEmpty()) ctx.drawText(font, label, x, -25, textColor.getColor(), textShadow.isValue());
    }
    private static void symbol(DrawContext ctx, Kind kind, int x, int y, int tint) {
        for (int i = -5; i <= 5; i++) {
            int r = 5 - Math.abs(i);
            ctx.fill(x - r, y + i, x + r + 1, y + i + 1, tint);
        }
        int ink = 0xFF18212A;
        switch (kind) {
            case DANGER -> { ctx.fill(x, y - 3, x + 1, y + 1, ink); ctx.fill(x, y + 2, x + 1, y + 3, ink); }
            case INFO -> { ctx.fill(x, y - 2, x + 1, y - 1, ink); ctx.fill(x, y, x + 1, y + 3, ink); }
            case INTEREST -> { ctx.fill(x - 2, y, x + 3, y + 1, ink); ctx.fill(x, y - 2, x + 1, y + 3, ink); }
            case NORMAL -> ctx.fill(x - 1, y - 1, x + 2, y + 2, ink);
        }
    }
    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (!editing && (!timer.isValue() || pins.isEmpty())) return null;
        Pin latest = pins.peekLast();
        statusKind = latest == null ? Kind.INTEREST : latest.kind;
        status = latest == null ? "Trailhead  12s" : latest.target.label + "  " + Math.max(0, (remaining(latest, Util.getMeasuringTimeMs()) + 999) / 1000) + "s";
        return new Bounds(client.textRenderer.getWidth(status) + 23, 18);
    }
    @Override public void paint(DrawContext ctx, MinecraftClient client, boolean editing) {
        symbol(ctx, statusKind, 9, 9, tint(statusKind));
        ctx.drawText(client.textRenderer, status, 19, 5, textColor.getColor(), textShadow.isValue());
    }
    private final class Wheel extends Screen {
        private final Target target;
        private boolean released;
        private Kind selected = Kind.NORMAL;
        Wheel(Target target) { super(Text.literal("Mark this point")); this.target = target; }
        @Override public boolean shouldPause() { return false; }
        @Override public void tick() {
            if (!isEnabled() || !world.refersTo(client.world) || client.player == null || !client.isWindowFocused()) { close(); return; }
            if (released) {
                place(client, target, selected);
                close();
            }
        }
        @Override public void render(DrawContext ctx, int mx, int my, float delta) {
            int x = width / 2, y = height / 2, dx = mx - x, dy = my - y;
            selected = Math.max(Math.abs(dx), Math.abs(dy)) < 9 ? Kind.NORMAL
                    : Math.abs(dx) > Math.abs(dy) ? dx > 0 ? Kind.INFO : Kind.INTEREST : dy > 0 ? Kind.NORMAL : Kind.DANGER;
            option(ctx, x, y - 42, Kind.DANGER, "Danger");
            option(ctx, x, y + 42, Kind.NORMAL, "Pin");
            option(ctx, x - 64, y, Kind.INTEREST, "Explore");
            option(ctx, x + 64, y, Kind.INFO, "Info");
        }
        private void option(DrawContext ctx, int x, int y, Kind kind, String name) {
            ctx.fill(x - 31, y - 13, x + 31, y + 13, selected == kind ? 0xED334054 : 0xC020252C);
            if (selected == kind) ctx.fill(x - 31, y + 11, x + 31, y + 13, tint(kind));
            symbol(ctx, kind, x - 22, y, tint(kind));
            ctx.drawText(textRenderer, name, x - 12, y - 4, textColor.getColor(), textShadow.isValue());
        }
    }
}
