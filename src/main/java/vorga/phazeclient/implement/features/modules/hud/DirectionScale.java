package vorga.phazeclient.implement.features.modules.hud;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.text.OrderedText;
import net.minecraft.text.StringVisitable;
import net.minecraft.util.Identifier;
import net.minecraft.util.Language;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix3x2f;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;

/** Compass geometry in unscaled HUD coordinates. Positive Minecraft yaw turns south toward west. */
final class DirectionScale {
    private static final Identifier RING = Identifier.of("phaze", "textures/gui/direction_ring.png");
    private static final Identifier NEEDLE = Identifier.of("phaze", "textures/gui/direction_needle.png");
    private static final String[] POINTS = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
    private static final int INTERVALS = 24;
    private static final Label[] DEGREES = new Label[360], NORMAL = new Label[8], BOLD = new Label[8];
    private static final float[] DIAL_X = new float[8], DIAL_Y = new float[8];
    private static Language language;
    private static TextRenderer renderer;
    private static boolean unicode, japanese;
    private static int revision;
    static {
        for (int i = 0; i < DEGREES.length; i++) DEGREES[i] = new Label(Integer.toString(i));
        for (int i = 0; i < POINTS.length; i++) {
            NORMAL[i] = new Label(POINTS[i]);
            BOLD[i] = new Label("§l" + POINTS[i]);
            double angle = i * Math.PI / 4;
            int radius = i % 2 == 0 ? 44 : 43;
            DIAL_X[i] = 64 - (float) Math.sin(angle) * radius;
            DIAL_Y[i] = 64 + (float) Math.cos(angle) * radius;
        }
    }
    private DirectionScale() {}

    // Only the glyph order and width are stable. Position, tint and shadow stay live.
    private static final class Label {
        final String value;
        OrderedText ordered;
        int width, measuredAt = -1;
        Label(String value) { this.value = value; }
        int width(TextRenderer font) {
            if (measuredAt != revision) {
                ordered = language.reorder(StringVisitable.plain(value));
                width = font.getWidth(value);
                measuredAt = revision;
            }
            return width;
        }
    }

    static float normalize(float yaw) {
        float angle = yaw % 360;
        if (angle < 0) angle += 360;
        return angle >= 360 ? 0 : angle;
    }
    static String nearest(float yaw, boolean diagonals) {
        return POINTS[nearestIndex(yaw, diagonals)];
    }
    private static int nearestIndex(float yaw, boolean diagonals) {
        int step = diagonals ? 1 : 2;
        return (Math.round(normalize(yaw) / (45 * step)) * step) & 7;
    }
    static float bearing(double dx, double dz) {
        return normalize((float) Math.toDegrees(Math.atan2(-dx, dz)));
    }

    static void draw(DrawContext ctx, MinecraftClient client, DirectionHud hud, float yaw, int width) {
        TextRenderer font = client.textRenderer;
        boolean forceUnicode = client.options.getForceUnicodeFont().getValue();
        boolean useJapanese = client.options.getJapaneseGlyphVariants().getValue();
        if (language != Language.getInstance() || renderer != font || unicode != forceUnicode || japanese != useJapanese) {
            language = Language.getInstance();
            renderer = font;
            unicode = forceUnicode;
            japanese = useJapanese;
            revision++;
        }
        int color = hud.textColor.getColor();
        boolean shadow = hud.textShadow.isValue(), diagonal = hud.showIntermediate.isValue();
        switch (hud.style.getSelected()) {
            case "Simple" -> center(ctx, font, NORMAL[nearestIndex(yaw, diagonal)], 12, 9, 1, color, shadow);
            case "Compass" -> dial(ctx, font, yaw, diagonal, color, shadow);
            case "Legacy" -> legacy(ctx, font, hud, yaw, diagonal, color, shadow);
            default -> strip(ctx, font, hud, yaw, width, diagonal, color, shadow);
        }
    }

    private static void strip(DrawContext ctx, TextRenderer font, DirectionHud hud, float yaw,
                              int width, boolean diagonal, int color, boolean shadow) {
        float middle = width * .5f;
        int marker = hud.markerColor.getColor();
        boolean degrees = hud.showDegreeNumber.isValue();
        if (degrees) center(ctx, font, DEGREES[(int) yaw], middle, -16, 1, marker, shadow);
        if (hud.showMarker.isValue()) {
            int x = Math.round(middle);
            for (int i = 0; i < 3; i++) ctx.fill(x - 3 + i, -6 + i * 2, x + 3 - i, -4 + i * 2, marker);
        } else if (!degrees) {
            // Without the marker, the first tick bypasses the DrawContext batch hook.
            BatchedRectangle.flushIfBatching();
            GuiBatch.queued(ctx);
        }
        // Work in continuous 15-degree intervals so there is no seam at 0 degrees.
        float pitch = 748f / INTERVALS;
        float origin = middle - yaw / 15 * pitch;
        int first = (int) Math.ceil(-origin / pitch);
        Label[] points = hud.bold.isValue() ? BOLD : NORMAL;
        var clip = ctx.scissorStack.peekLast();
        for (int i = first; ; i++) {
            float x = origin + i * pitch;
            if (x >= width) break;
            int index = Math.floorMod(i, INTERVALS);
            int alpha = Math.round(255 * Math.min(1, Math.min(x, width - x) * 4 / width));
            if (alpha < 5) continue;
            boolean cardinal = index % 3 == 0 && (diagonal || index % 6 == 0);
            Label label = cardinal ? points[index / 3] : DEGREES[index * 15];
            int ink = alpha << 24 | color & 0xFFFFFF;
            var pose = new Matrix3x2f(ctx.getMatrices()).translate(x - .5f, 0);
            var box = (shadow ? Tick.SHADOWED : Tick.PLAIN).transformEachVertex(pose);
            if (clip != null) box = clip.intersection(box);
            if (box != null) {
                int shade = shadow ? alpha << 24 | (color & 0xFCFCFC) >> 2 : 0;
                ctx.state.addSimpleElement(new Tick(pose, clip, box, ink, shade));
            }
            center(ctx, font, label, x, 13, 1, ink, shadow);
        }
    }

    // Keep each tick directly before its label, submitting both bars and their shadows together.
    private record Tick(Matrix3x2f pose, ScreenRect scissorArea, ScreenRect bounds, int ink, int shade)
            implements SimpleGuiElementRenderState {
        static final ScreenRect PLAIN = new ScreenRect(0, 3, 1, 23);
        static final ScreenRect SHADOWED = new ScreenRect(0, 3, 2, 24);

        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.empty(); }

        @Override public void setupVertices(VertexConsumer vertices) {
            if (shade != 0) {
                bar(vertices, 1, 4, 13, shade);
                bar(vertices, 1, 22, 27, shade);
            }
            bar(vertices, 0, 3, 12, ink);
            bar(vertices, 0, 21, 26, ink);
        }

        private void bar(VertexConsumer vertices, int x, int top, int bottom, int color) {
            vertices.vertex(pose, x + 1, bottom).color(color);
            vertices.vertex(pose, x + 1, top).color(color);
            vertices.vertex(pose, x, top).color(color);
            vertices.vertex(pose, x, bottom).color(color);
        }
    }

    private static void legacy(DrawContext ctx, TextRenderer font, DirectionHud hud, float yaw,
                               boolean diagonal, int color, boolean shadow) {
        ctx.fill(0, 1, 65, 11, 0xAD0C1B30);
        ctx.fill(1, 0, 64, 1, 0xAD0C1B30);
        ctx.fill(1, 11, 64, 12, 0xBD152941);
        int offset = Math.round(yaw * 256 / 360);
        int spacing = diagonal ? 32 : 64;
        int tick = 0xB0000000 | color & 0xFFFFFF;
        for (int x = (-offset & 7); x < 65; x += 8) {
            int pos = (x - 32 + offset) & 255;
            if (pos % spacing == 0) {
                Label label = NORMAL[pos / 32];
                float center = legacyCenter(x, label.width(font) * .4f, shadow);
                int alpha = Math.min(255, 128 + Math.min(x, 64 - x) * 24);
                int tint = alpha << 24 | (pos == 128 && color == 0xFFFFFFFF ? 0x75EAFF : color & 0xFFFFFF);
                center(ctx, font, label, center, 3, .8f, tint, shadow);
            } else if (x > 0 && x < 64) {
                // An edge label is inset into the strip and may cover its nearest tick.
                int delta = (pos + spacing / 2) % spacing - spacing / 2;
                int labelX = x - delta;
                if (labelX >= 0 && labelX < 65) {
                    float half = NORMAL[((pos - delta) & 255) / 32].width(font) * .4f;
                    float distance = x + .5f - legacyCenter(labelX, half, shadow);
                    if (Math.abs(distance) < half + 1 + (shadow && distance > 0 ? .8f : 0)) continue;
                }
                ctx.fill(x, pos % 16 == 0 ? 6 : 8, x + 1, 10, tick);
            }
        }
        if (hud.showMarker.isValue()) {
            int ink = hud.markerColor.getColor();
            ctx.fill(30, 0, 35, 1, ink);
            ctx.fill(31, 1, 34, 2, ink);
            ctx.fill(30, 11, 35, 12, ink);
        }
    }

    private static float legacyCenter(int x, float half, boolean shadow) {
        return MathHelper.clamp(x + .5f, 1 + half, 64 - half - (shadow ? .8f : 0));
    }

    private static void dial(DrawContext ctx, TextRenderer font, float yaw, boolean diagonal, int color, boolean shadow) {
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, RING, 0, 0, 0, 0, 128, 128, 128, 128);
        for (int i = 0; i < 8; i += diagonal ? 1 : 2) {
            boolean major = i % 2 == 0;
            int tint = color;
            if (color == 0xFFFFFFFF) {
                tint = i == 4 ? 0xFF75EAFF : major ? 0xFFF4FAFF : 0xFFBCD4E8;
            }
            float scale = major ? 1.25f : .9f;
            center(ctx, font, major ? BOLD[i] : NORMAL[i], DIAL_X[i], DIAL_Y[i] - 3.5f * scale, scale, tint, shadow);
        }
        var matrix = ctx.getMatrices();
        matrix.pushMatrix();
        matrix.translate(64, 64);
        matrix.rotate((float) Math.toRadians(yaw));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, NEEDLE, -10, -34, 0, 0, 20, 68, 20, 68);
        matrix.popMatrix();
    }

    static void pin(DrawContext ctx, double dx, double dz, float yaw, int width, boolean dial,
                    boolean above, int color, boolean external, AbstractClientPlayerEntity ally) {
        double distanceSquared = dx * dx + dz * dz;
        if (distanceSquared < 1e-6) return;
        int x, y;
        int ink = 0xFF000000 | color;
        if (dial) {
            double distance = Math.sqrt(distanceSquared);
            x = 64 + (int) Math.round(61 * dx / distance);
            y = 64 + (int) Math.round(61 * dz / distance);
        } else {
            float fraction = MathHelper.wrapDegrees(bearing(dx, dz) - yaw) / 360;
            x = Math.round(width * .5f + fraction * (width - 8));
            y = above ? -4 : 33;
            if (ally != null) {
                y = above ? -6 : 33;
                ctx.fill(x, 4, x + 1, 26, ink);
            }
        }
        if (ally != null) {
            ctx.fill(x - 4, y - 4, x + 4, y + 4, ink);
            PlayerSkinDrawer.draw(ctx, ally.getSkin(), x - 3, y - 3, 6);
        } else if (external) {
            for (int i = -2; i <= 2; i++) {
                int radius = 2 - Math.abs(i);
                ctx.fill(x - radius, y + i, x + radius + 1, y + i + 1, ink);
            }
        } else {
            ctx.fill(x - 2, y - 3, x + 2, y + 3, ink);
            ctx.fill(x - 3, y - 2, x + 3, y + 2, ink);
        }
    }

    private static void center(DrawContext ctx, TextRenderer font, Label text, float x, float y,
                               float scale, int color, boolean shadow) {
        var matrix = ctx.getMatrices();
        matrix.pushMatrix();
        matrix.translate(x - text.width(font) * scale * .5f, y);
        if (scale != 1) matrix.scale(scale, scale);
        ctx.drawText(font, text.ordered, 0, 0, color, shadow);
        matrix.popMatrix();
    }
}
