package vorga.phazeclient.implement.features.modules.hud;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import org.joml.Matrix3x2f;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class Cooldowns extends RectHudModule implements HudContent {
    private static final Cooldowns INSTANCE = new Cooldowns();
    private static final int DIAMETER = 42, GAP = 4;
    private static final float[][] PHASE = new float[DIAMETER][DIAMETER];

    // Store clockwise angle fractions for ring pixels. Negative codes distinguish edges and empty space.
    static {
        for (int y = 0; y < DIAMETER; y++) {
            for (int x = 0; x < DIAMETER; x++) {
                double dx = x + .5 - DIAMETER / 2., dy = y + .5 - DIAMETER / 2.;
                double radius = Math.hypot(dx, dy);
                // Four arcs with narrow diagonal breaks and a short index at each quarter.
                double gap = Math.abs(Math.abs(dx) - Math.abs(dy));
                boolean index = Math.min(Math.abs(dx), Math.abs(dy)) < 1;
                double inner = index ? 15 : 16.5;
                if (radius < inner || radius > 21 || gap < 2) PHASE[y][x] = -2;
                else if (radius < inner + 1 || radius > 20 || gap == 2) PHASE[y][x] = -1;
                else PHASE[y][x] = (float) ((1 + Math.atan2(dx, -dy) / (Math.PI * 2)) % 1);
            }
        }
    }

    public final BooleanSetting hotbar = new BooleanSetting("Hotbar Numbers", "Draw a timer above each cooling item").setValue(true);
    public final BooleanSetting list = new BooleanSetting("Cooldown List", "Show items with a circular countdown").setValue(true);
    public final BooleanSetting showDecimals = new BooleanSetting("Show Decimals", "Show tenths of a second").setValue(true);
    public final BooleanSetting colorByCooldown = new BooleanSetting("Color By Cooldown", "Use red, yellow and green as the time runs out").setValue(false);
    public final SelectSetting mode = new SelectSetting("Mode", "Arrange active timers in a row or a column")
            .value("Vertical", "Horizontal").selected("Vertical").visible(list::isValue);
    public final SelectSetting textPosition = new SelectSetting("Text Position", "Place the timer relative to its icon")
            .value("Left", "Right", "Above", "Below").selected("Right").visible(list::isValue);
    public final ColorSetting startColor = new ColorSetting("Circle Start Color", "Remaining portion of the ring").value(0xB535506B).visible(list::isValue);
    public final ColorSetting endColor = new ColorSetting("Circle End Color", "Elapsed portion of the ring").value(0xFF75EAFF).visible(list::isValue);
    public final ColorSetting edgeColor = new ColorSetting("Edge Color", "Outline of the ring").value(0xDA0C1B30).visible(list::isValue);

    private record Entry(ItemStack icon, float ticks, float progress) {}
    private record Preview(ItemStack icon, int seconds) {
        static final Preview PEARL = new Preview(Items.ENDER_PEARL.getDefaultStack(), 12);
        static final Preview SWORD = new Preview(Items.GOLDEN_SWORD.getDefaultStack(), 30);

        Entry sample(long elapsedMs) {
            float remaining = previewProgress(elapsedMs, seconds);
            return new Entry(icon, remaining * seconds * 20, remaining);
        }
    }
    private long previewStart = -1;

    static float previewProgress(long elapsedMs, int seconds) {
        int period = seconds * 1000;
        return 1f - Math.floorMod(elapsedMs, period) / (float) period;
    }
    private final List<Entry> entries = new ArrayList<>();
    private int cellWidth, cellHeight;
    private Bounds bounds;

    private Cooldowns() {
        super("cooldowns", "Cooldowns", 0, 0, 1);
        background.setValue(false);
        textColor.visible(() -> !colorByCooldown.isValue());
        settings().clear();
        setup(mainSection, hotbar, list,
                new SectionSetting("Timer"), showDecimals, textShadow, colorByCooldown, textColor,
                new SectionSetting("Layout"), mode, textPosition,
                new SectionSetting("Ring Colors"), startColor, endColor, edgeColor);
        pair(colorByCooldown, textColor);
        pair(mode, textPosition);
        pair(startColor, endColor);
    }

    public static Cooldowns getInstance() { return INSTANCE; }
    @Override public String getDescription() { return "Shows active item cooldowns on the HUD and hotbar"; }
    @Override public String getIcon() { return "cooldowns.png"; }
    @Override public float getIconSize() { return 21.0F; }

    public int colorForProgress(float progress) {
        if (!colorByCooldown.isValue()) return textColor.getColor();
        return progress > .75f ? 0xFFFF5555 : progress > .25f ? 0xFFFFAA00 : 0xFF55FF55;
    }

    public String formatSeconds(float seconds) {
        return showDecimals.isValue() ? Float.toString(Math.round(seconds * 10f) / 10f)
                : Integer.toString(Math.max(1, Math.round(seconds)));
    }

    private String duration(float ticks) {
        int seconds = (int) (ticks / 20);
        if (seconds < 60) return formatSeconds(ticks / 20) + "s";
        if (seconds < 3600) return seconds / 60 + "m" + seconds % 60 + "s";
        if (seconds < 86400) return seconds / 3600 + "h" + (seconds / 60) % 60 + "m";
        return seconds / 86400 + "d" + (seconds / 3600) % 24 + "h";
    }

    private static ItemStack findIcon(MinecraftClient client, Identifier group) {
        var inventory = client.player.getInventory();
        var manager = client.player.getItemCooldownManager();
        for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack stack = inventory.getStack(slot);
            if (!stack.isEmpty() && group.equals(manager.getGroup(stack))) return stack;
        }
        // A consumed last item may already be absent from the inventory.
        return Registries.ITEM.getOptionalValue(group).orElse(Items.AIR).getDefaultStack();
    }

    @Override
    public Bounds measure(MinecraftClient client, boolean editing) {
        entries.clear();
        if (!editing || !list.isValue() || client.player == null) previewStart = -1;
        if (!list.isValue() || client.player == null) return null;
        var manager = client.player.getItemCooldownManager();
        if (!editing && manager.entries.isEmpty()) return null;
        float partial = client.getRenderTickCounter().getTickProgress(false);
        for (var timer : manager.entries.entrySet()) {
            float ticks = timer.getValue().endTick - manager.tick - partial;
            if (ticks <= 0) continue;
            ItemStack icon = findIcon(client, timer.getKey());
            if (icon.isEmpty()) continue;
            entries.add(new Entry(icon, ticks, manager.getCooldownProgress(icon, partial)));
        }
        if (entries.isEmpty() && editing) {
            long now = Util.getMeasuringTimeMs();
            if (previewStart == -1) previewStart = now;
            long elapsed = now - previewStart;
            entries.add(Preview.PEARL.sample(elapsed));
            entries.add(Preview.SWORD.sample(elapsed));
        } else previewStart = -1;
        if (entries.isEmpty()) return null;
        boolean beside = textPosition.isSelected("Left") || textPosition.isSelected("Right");
        int label = client.textRenderer.getWidth("23h59m");
        cellWidth = beside ? DIAMETER + GAP + label : Math.max(DIAMETER, label);
        cellHeight = DIAMETER + (beside ? 0 : GAP + client.textRenderer.fontHeight);
        int n = entries.size();
        boolean vertical = mode.isSelected("Vertical");
        int w = vertical ? cellWidth : n * (cellWidth + GAP) - GAP;
        int h = vertical ? n * (cellHeight + GAP) - GAP : cellHeight;
        if (bounds == null || bounds.width() != w || bounds.height() != h) bounds = new Bounds(w, h);
        return bounds;
    }

    @Override
    public void paint(DrawContext context, MinecraftClient client, boolean editing) {
        int x = 0, y = 0;
        String position = textPosition.getSelected();
        boolean vertical = mode.isSelected("Vertical");
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            String timer = duration(entry.ticks());
            int width = position.equals("Right") ? 0 : client.textRenderer.getWidth(timer);
            int height = client.textRenderer.fontHeight;
            int iconX = x, iconY = y;
            int textX = x + (cellWidth - width) / 2, textY = y + (DIAMETER - height) / 2;
            switch (position) {
                case "Right" -> textX = x + DIAMETER + GAP;
                case "Left" -> { iconX += cellWidth - DIAMETER; textX = iconX - GAP - width; }
                case "Above" -> { iconY += height + GAP; textY = y; iconX += (cellWidth - DIAMETER) / 2; }
                case "Below" -> { textY = y + DIAMETER + GAP; iconX += (cellWidth - DIAMETER) / 2; }
            }
            var matrices = context.getMatrices();
            matrices.pushMatrix();
            try {
                matrices.translate(iconX + 9.8f, iconY + 9.8f);
                matrices.scale(1.4f, 1.4f);
                context.drawItem(entry.icon(), 0, 0);
            } finally {
                matrices.popMatrix();
            }
            drawRing(context, iconX, iconY, entry.progress());
            context.drawText(client.textRenderer, timer, textX, textY, colorForProgress(entry.progress()), textShadow.isValue());
            if (vertical) y += cellHeight + GAP;
            else x += cellWidth + GAP;
        }
    }

    private void drawRing(DrawContext context, int x, int y, float progress) {
        var pose = new Matrix3x2f(context.getMatrices());
        var clip = context.scissorStack.peekLast();
        var box = new ScreenRect(x, y, DIAMETER, DIAMETER).transformEachVertex(pose);
        if (clip != null && (box = clip.intersection(box)) == null) return;
        context.state.addSimpleElement(new Ring(pose, clip, box, x, y, startColor.getColor(), endColor.getColor(),
                edgeColor.getColor(), RingGeometry.forProgress(progress)));
    }

    // The 42x42 mask changes only as the hand crosses a pixel center. Cache the exact
    // shapes in local coordinates, independent of HUD scale, screen position and colors.
    private static final class RingGeometry {
        private static final float[] angles;
        private static final byte[][] shapes;
        static {
            float[] sorted = new float[DIAMETER * DIAMETER];
            int n = 0;
            for (float[] row : PHASE) for (float angle : row) if (angle >= 0) sorted[n++] = angle;
            Arrays.sort(sorted, 0, n);
            int distinct = 0;
            for (int i = 0; i < n; i++) {
                if (i == 0 || sorted[i] != sorted[distinct - 1]) sorted[distinct++] = sorted[i];
            }
            angles = Arrays.copyOf(sorted, distinct);
            shapes = new byte[distinct + 1][];
        }

        static byte[] forProgress(float progress) {
            int index = Arrays.binarySearch(angles, progress);
            if (index < 0) index = ~index;
            if (shapes[index] == null) shapes[index] = bake(progress);
            return shapes[index];
        }

        private static byte[] bake(float progress) {
            // Five bytes per rectangle: left, top, right, bottom, color slot.
            byte[] quads = new byte[DIAMETER * DIAMETER * 5];
            int[] last = new int[DIAMETER];
            Arrays.fill(last, -1);
            int size = 0;
            for (int y = 0; y < DIAMETER; y++) {
                int left = 0, slot = 0;
                for (int x = 0; x <= DIAMETER; x++) {
                    float phase = x == DIAMETER ? -2 : PHASE[y][x];
                    int next = phase == -2 ? 0 : phase == -1 ? 1 : phase < progress ? 2 : 3;
                    if (slot == next) continue;
                    if (slot != 0) {
                        int prev = last[left];
                        if (prev >= 0 && quads[prev + 2] == x && quads[prev + 3] == y && quads[prev + 4] == slot) {
                            quads[prev + 3]++;
                        } else {
                            last[left] = size;
                            quads[size++] = (byte) left;
                            quads[size++] = (byte) y;
                            quads[size++] = (byte) x;
                            quads[size++] = (byte) (y + 1);
                            quads[size++] = (byte) slot;
                        }
                    }
                    left = x;
                    slot = next;
                }
            }
            return Arrays.copyOf(quads, size);
        }
    }

    private record Ring(Matrix3x2f pose, ScreenRect scissorArea, ScreenRect bounds, int x, int y,
                        int start, int end, int edge, byte[] quads) implements SimpleGuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.empty(); }

        @Override public void setupVertices(VertexConsumer vertices) {
            for (int i = 0; i < quads.length; i += 5) {
                int color = quads[i + 4] == 1 ? edge : quads[i + 4] == 2 ? start : end;
                if (color == 0) continue;
                int left = x + quads[i], top = y + quads[i + 1];
                int right = x + quads[i + 2], bottom = y + quads[i + 3];
                vertices.vertex(pose, right, bottom).color(color);
                vertices.vertex(pose, right, top).color(color);
                vertices.vertex(pose, left, top).color(color);
                vertices.vertex(pose, left, bottom).color(color);
            }
        }
    }
}
