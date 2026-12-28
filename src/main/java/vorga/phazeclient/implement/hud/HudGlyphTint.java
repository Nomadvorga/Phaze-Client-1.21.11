package vorga.phazeclient.implement.hud;

import net.minecraft.client.font.BakedGlyphImpl.BakedGlyphRect;
import net.minecraft.client.font.EmptyGlyphRect;
import net.minecraft.client.font.TextDrawable;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import net.minecraft.text.Style;
import net.minecraft.util.math.ColorHelper;

import java.util.ArrayList;

/** Reuse vanilla's positions and font atlas references for plain labels with animated ARGB. */
final class HudGlyphTint implements TextRenderer.GlyphDrawable {
    private final ScreenRect bounds;
    private final TextDrawable.DrawnGlyphRect[] glyphs;

    private HudGlyphTint(ScreenRect bounds, TextDrawable.DrawnGlyphRect[] glyphs) {
        this.bounds = bounds;
        this.glyphs = glyphs;
    }

    static HudGlyphTint recolor(TextGuiElementRenderState source, int color) {
        int oldShadow = source.shadow ? ColorHelper.scaleRgb(source.color, 0.25F) : 0;
        int newShadow = source.shadow ? ColorHelper.scaleRgb(color, 0.25F) : 0;
        if ((oldShadow == 0) != (newShadow == 0)) return null;
        var original = source.preparation;
        TextDrawable.DrawnGlyphRect[] positions;
        if (original instanceof HudGlyphTint tinted) positions = tinted.glyphs;
        else {
            var collector = new PlainGlyphs(source.color, oldShadow);
            original.draw(collector);
            if (!collector.plain || collector.glyphs.isEmpty()) return null;
            positions = collector.glyphs.toArray(TextDrawable.DrawnGlyphRect[]::new);
        }
        // No mutation of previously submitted glyphs, even when two colors share a GUI layer.
        var result = new TextDrawable.DrawnGlyphRect[positions.length];
        for (int i = 0; i < result.length; i++) {
            BakedGlyphRect g = (BakedGlyphRect) positions[i];
            result[i] = g.glyph().create(g.x(), g.y(), color, newShadow, g.style(), g.boldOffset(), g.shadowOffset());
            if (!(result[i] instanceof BakedGlyphRect)) return null;
        }
        return new HudGlyphTint(original.getScreenRect(), result);
    }

    @Override public ScreenRect getScreenRect() { return bounds; }
    @Override public void draw(TextRenderer.GlyphDrawer drawer) {
        for (var glyph : glyphs) drawer.drawGlyph(glyph);
    }

    private static final class PlainGlyphs implements TextRenderer.GlyphDrawer {
        private final int color, shadow;
        private final ArrayList<BakedGlyphRect> glyphs = new ArrayList<>();
        private boolean plain = true;

        PlainGlyphs(int color, int shadow) { this.color = color; this.shadow = shadow; }

        @Override public void drawGlyph(TextDrawable.DrawnGlyphRect glyph) {
            if (plain && glyph instanceof BakedGlyphRect g && g.style().equals(Style.EMPTY)
                    && g.color() == color && g.shadowColor() == shadow && glyphs.size() < HudTextDraw.MAX_CACHED_LENGTH)
                glyphs.add(g);
            else plain = false;
        }
        @Override public void drawRectangle(TextDrawable rectangle) { plain = false; }
        @Override public void drawEmptyGlyphRect(EmptyGlyphRect empty) { plain = false; }
    }
}
