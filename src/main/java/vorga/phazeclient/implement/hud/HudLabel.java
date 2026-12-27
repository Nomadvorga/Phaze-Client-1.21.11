package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import net.minecraft.text.CharacterVisitor;
import net.minecraft.text.OrderedText;

import java.util.Objects;

/** A plain HUD label owns at most one vanilla layout, evicted with its ordered characters. */
public final class HudLabel implements OrderedText {
    private final OrderedText characters;
    private TextGuiElementRenderState last;

    HudLabel(OrderedText characters) { this.characters = characters; }

    @Override public boolean accept(CharacterVisitor visitor) { return characters.accept(visitor); }

    // In 1.21.11 DrawContext.drawText always sets trackEmpty=false and snapshots its matrix.
    // Vanilla adds the state to the current layer on every draw. Only prepare() reuses work.
    public TextGuiElementRenderState layout(TextGuiElementRenderState next) {
        if (last != null && last.textRenderer == next.textRenderer && last.x == next.x && last.y == next.y
                && last.color == next.color && last.backgroundColor == next.backgroundColor && last.shadow == next.shadow
                && last.matrix.equals(next.matrix) && Objects.equals(last.clipBounds, next.clipBounds)) return last;
        last = next;
        return next;
    }
}
