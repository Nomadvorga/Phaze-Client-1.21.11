package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

import java.util.HashMap;
import java.util.Map;

import static vorga.phazeclient.base.QuickImports.rectangle;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.INSET;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.UNIT;

/** Drawing primitives shared by the locker panels. Hover keys are independent of menu position. */
final class CosmeticPainter {
    float alpha = 1.0F;
    float left;
    private final Map<String, Animation> controlHoverAnimations = new HashMap<>();
    private static final Identifier ICON_EYE = Identifier.of("phaze", "textures/cosmetics/eye.png");
    private static final Identifier ICON_EYE_SLASH = Identifier.of("phaze", "textures/cosmetics/eye_slash.png");

    int applyGlobalAlpha(int color) {
        return MenuStyle.withAlpha(color, alpha);
    }

    static String fitText(MsdfFont font, String text, float size, float maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0.0F) return "";
        if (font.getWidth(text, size) <= maxWidth) return text;
        String ellipsis = "…";
        if (font.getWidth(ellipsis, size) > maxWidth) return "";
        int end = text.length();
        while (end > 0) {
            end = text.offsetByCodePoints(end, -1);
            String clipped = text.substring(0, end).stripTrailing() + ellipsis;
            if (font.getWidth(clipped, size) <= maxWidth) return clipped;
        }
        return ellipsis;
    }

    void text(DrawContext context, String value, float size, float x, float y, int color) {
        MsdfRenderer.renderText(MsdfFonts.medium(), value, size, applyGlobalAlpha(color),
                GuiMatrix.mat4(context.getMatrices()), x, y, 0);
    }

    void centeredText(DrawContext context, String value, float size, Rect bounds, int color) {
        text(context, value, size,
                MenuStyle.centerMsdfTextX(MsdfFonts.medium(), value, size, bounds.x(), bounds.width()),
                MenuStyle.centerMsdfTextY(size, bounds.y(), bounds.height()), color);
    }

    void fill(DrawContext context, Rect bounds, int color, float radius) {
        rectangle.render(ShapeProperties.create(context.getMatrices(), bounds.x(), bounds.y(), bounds.width(), bounds.height())
                .round(radius).color(applyGlobalAlpha(color)).build());
    }

    float hoverProgress(String key, boolean hovered) {
        Animation animation = controlHoverAnimations.computeIfAbsent(key, ignored ->
                new DecelerateAnimation().setMs(170).setValue(1).setDirectionAndFinish(Direction.BACKWARDS));
        animation.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
        return animation.getOutputFloat();
    }

    void stroke(DrawContext context, float x1, float y1, float x2, float y2, int color) {
        BatchedRectangle.flushIfBatching();
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate(x1, y1);
            matrices.rotate((float) Math.atan2(y2 - y1, x2 - x1));
            matrices.translate(0, -0.4F);
            matrices.scale((float) Math.hypot(x2 - x1, y2 - y1), 0.8F);
            context.fill(0, 0, 1, 1, applyGlobalAlpha(color));
        } finally {
            matrices.popMatrix();
        }
    }

    int buttonSurface(boolean active, float hover) {
        return MenuStyle.mix(MenuStyle.PANEL_CHIP | 0xFF000000,
                MenuStyle.TEXT_PRIMARY, (active ? 0.035F : 0) + hover * 0.07F);
    }

    void iconButton(DrawContext context, Rect bounds, String key, String icon, boolean active, int mouseX, int mouseY) {
        int color = active ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED;
        float hover = hoverProgress(key, bounds.contains(mouseX, mouseY));
        fill(context, bounds, buttonSurface(active, hover), 3);
        float cx = bounds.centerX(), cy = bounds.centerY();
        switch (icon) {
            case "cross" -> {
                stroke(context, cx - 2, cy - 2, cx + 2, cy + 2, color);
                stroke(context, cx - 2, cy + 2, cx + 2, cy - 2, color);
            }
            case "eye", "eye_slash" -> UiMsdfIconAtlas.renderIconInkFitted(context,
                    "eye".equals(icon) ? ICON_EYE : ICON_EYE_SLASH, cx, cy, 8, 8, applyGlobalAlpha(color));
        }
    }

    void tooltip(DrawContext context, Rect bounds, String label, int mouseX, int mouseY) {
        if (!bounds.contains(mouseX, mouseY)) return;
        float w = MsdfFonts.medium().getWidth(label, 5.6F) + INSET;
        Rect tip = new Rect(Math.max(left + UNIT, bounds.x() - w - UNIT), bounds.centerY() - 9, w, 18);
        BatchedRectangle.flushIfBatching();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(0, 0);
            fill(context, tip, MenuStyle.mix(MenuStyle.PANEL_BG | 0xFF000000, 0xFF000000, 0.16F), 3);
            centeredText(context, label, 5.6F, tip, MenuStyle.TEXT_PRIMARY);
            BatchedRectangle.flushIfBatching();
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    void drawWrappedText(DrawContext context, String text, MsdfFont font, float size,
                                 float x, float y, float maxWidth, int color) {
        if (font.getWidth(text, size) <= maxWidth) {
            MsdfRenderer.renderText(font, text, size, applyGlobalAlpha(color),
                    GuiMatrix.mat4(context.getMatrices()), x, y, 0.0F);
            return;
        }
        int split = text.lastIndexOf(' ');
        while (split > 0 && font.getWidth(text.substring(0, split), size) > maxWidth) {
            split = text.lastIndexOf(' ', split - 1);
        }
        String first = split > 0 ? text.substring(0, split) : fitText(font, text, size, maxWidth);
        MsdfRenderer.renderText(font, first, size, applyGlobalAlpha(color),
                GuiMatrix.mat4(context.getMatrices()), x, y, 0.0F);
        if (split > 0) {
            MsdfRenderer.renderText(font, fitText(font, text.substring(split + 1), size, maxWidth), size,
                    applyGlobalAlpha(color), GuiMatrix.mat4(context.getMatrices()),
                    x, y + size + 2.0F, 0.0F);
        }
    }

    void drawCenteredWrappedText(DrawContext context, String value, float size,
                                         float x, float y, float maxWidth, int color) {
        MsdfFont font = MsdfFonts.medium();
        int split = value.lastIndexOf(' ');
        while (split > 0 && font.getWidth(value.substring(0, split), size) > maxWidth) {
            split = value.lastIndexOf(' ', split - 1);
        }
        if (font.getWidth(value, size) <= maxWidth || split <= 0) {
            String line = fitText(font, value, size, maxWidth);
            text(context, line, size, MenuStyle.centerMsdfTextX(font, line, size, x, maxWidth), y, color);
            return;
        }
        String first = value.substring(0, split);
        String second = fitText(font, value.substring(split + 1), size, maxWidth);
        text(context, first, size, MenuStyle.centerMsdfTextX(font, first, size, x, maxWidth), y, color);
        text(context, second, size, MenuStyle.centerMsdfTextX(font, second, size, x, maxWidth), y + size + 2, color);
    }
}
