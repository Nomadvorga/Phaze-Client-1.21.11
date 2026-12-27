package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import net.minecraft.text.CharacterVisitor;
import net.minecraft.text.OrderedText;

import java.util.Objects;

/** Bounded by the plain text LRU. Keep two appearances for labels shared by different widgets. */
public final class HudLabel implements OrderedText {
    private final OrderedText characters;
    private TextGuiElementRenderState last, alternate;

    HudLabel(OrderedText characters) { this.characters = characters; }

    @Override public boolean accept(CharacterVisitor visitor) { return characters.accept(visitor); }

    public TextGuiElementRenderState layout(TextGuiElementRenderState next) {
        if (next.orderedText != this) return next;
        if (!sameGlyphs(last, next)) {
            var previous = alternate;
            alternate = last;
            if (!sameGlyphs(previous, next)) return last = next;
            last = previous;
        }
        if (last.matrix.equals(next.matrix) && Objects.equals(last.clipBounds, next.clipBounds)) return last;

        // 1.21.11 TextGuiElementRenderState.prepare() builds glyphs in local coordinates.
        // The prior state may still be in another layer. Only write to the as-yet unqueued state.
        var glyphs = last.preparation;
        if (glyphs != null && next.preparation == null) {
            var rect = glyphs.getScreenRect();
            if (rect != null) {
                rect = rect.transformEachVertex(next.matrix);
                if (next.clipBounds != null) rect = next.clipBounds.intersection(rect);
            }
            next.bounds = rect;
            next.preparation = glyphs;
        }
        last = next;
        return next;
    }

    private static boolean sameGlyphs(TextGuiElementRenderState cached, TextGuiElementRenderState next) {
        return cached != null && cached.textRenderer == next.textRenderer && cached.x == next.x && cached.y == next.y
                && cached.color == next.color && cached.backgroundColor == next.backgroundColor
                && cached.shadow == next.shadow && cached.trackEmpty == next.trackEmpty;
    }
}
