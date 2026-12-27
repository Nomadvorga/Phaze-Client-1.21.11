package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.TranslationStorage;
import net.minecraft.text.OrderedText;
import net.minecraft.text.StringVisitable;
import net.minecraft.util.Language;
import net.minecraft.util.math.MathHelper;

import java.util.LinkedHashMap;
import java.util.Map;

import static vorga.phazeclient.implement.hud.HudStyle.*;

public final class HudTextDraw {
    private HudTextDraw() { }
    static final int HUD_TEXT_WIDTH_CACHE_MAX = 512;
    static final int ORDERED_TEXT_CACHE_MAX = 256;
    static final int MAX_CACHED_LENGTH = 128;
    static final Map<String, Float> HUD_TEXT_WIDTH_CACHE = cache(HUD_TEXT_WIDTH_CACHE_MAX);
    private static final Map<String, OrderedText> ORDERED_TEXT = cache(ORDERED_TEXT_CACHE_MAX);
    private static Language cachedLanguage;
    private static TextRenderer cachedRenderer;
    private static boolean cachedUnicode, cachedJapanese;
    private static long widthRevision;

    private static <T> Map<String, T> cache(int limit) {
        return new LinkedHashMap<>(limit, 0.75F, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, T> entry) { return size() > limit; }
        };
    }

    static long widthRevision() { return widthRevision; }

    public static void invalidateWidths() {
        HUD_TEXT_WIDTH_CACHE.clear();
        ORDERED_TEXT.clear();
        cachedLanguage = null;
        cachedRenderer = null;
        widthRevision++;
    }

    private static Language syncResources(TextRenderer renderer) {
        Language language = Language.getInstance();
        MinecraftClient client = MinecraftClient.getInstance();
        var options = client == null ? null : client.options;
        boolean unicode = options != null && options.getForceUnicodeFont().getValue();
        boolean japanese = options != null && options.getJapaneseGlyphVariants().getValue();
        if (language != cachedLanguage || renderer != cachedRenderer
                || unicode != cachedUnicode || japanese != cachedJapanese) {
            if (cachedLanguage != null) invalidateWidths();
            cachedLanguage = language;
            cachedRenderer = renderer;
            cachedUnicode = unicode;
            cachedJapanese = japanese;
        }
        return language;
    }

    private static boolean plainLabel(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00A7') return false;
            switch (Character.getType(c)) {
                case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                     Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> { return false; }
            }
        }
        return true;
    }

    static float getHudTextWidth(MinecraftClient client, String text, float textSize) {
        syncResources(client.textRenderer);
        if (text == null || text.isEmpty() || text.length() > MAX_CACHED_LENGTH)
            return client.textRenderer.getWidth(text) * (textSize / HUD_TEXT_SIZE);
        Float cached = HUD_TEXT_WIDTH_CACHE.get(text);
        if (cached != null) return cached * (textSize / HUD_TEXT_SIZE);
        float width = client.textRenderer.getWidth(text);
        if (plainLabel(text)) HUD_TEXT_WIDTH_CACHE.put(text, width);
        return width * (textSize / HUD_TEXT_SIZE);
    }

    // Preserve vanilla ordering. Only plain labels are eligible for layout reuse in DrawContextBatchMixin.
    static OrderedText orderedText(TextRenderer renderer, String text) {
        Language language = syncResources(renderer);
        if (language.getClass() != TranslationStorage.class || renderer.getClass() != TextRenderer.class
                || text == null || text.isEmpty() || text.length() > MAX_CACHED_LENGTH) return null;
        OrderedText cached = ORDERED_TEXT.get(text);
        if (cached != null) return cached;
        if (!plainLabel(text)) return null;
        OrderedText ordered = new HudLabel(language.reorder(StringVisitable.plain(text)));
        ORDERED_TEXT.put(text, ordered);
        return ordered;
    }

    private static void draw(DrawContext context, TextRenderer renderer, String text, int x, int y, int color, boolean shadow) {
        OrderedText ordered = context.getClass() == DrawContext.class ? orderedText(renderer, text) : null;
        if (ordered != null) context.drawText(renderer, ordered, x, y, color, shadow);
        else context.drawText(renderer, text, x, y, color, shadow);
    }

    static void renderHudTextWithAlpha(DrawContext context, MinecraftClient client, String text, float x, float y,
                                      float size, boolean shadow, int alpha) {
        renderHudTextColoredWithAlpha(context, client, text, x, y, size, shadow, HUD_TEXT_COLOR, alpha);
    }
    static void renderHudTextColoredWithAlpha(DrawContext context, MinecraftClient client, String text, float x, float y,
                                             float size, boolean shadow, int rgb, int alpha) {
        if (alpha <= 0) return;
        int color = MathHelper.clamp(alpha, 0, 255) << 24 | rgb & 0xFFFFFF;
        if (size == HUD_TEXT_SIZE) {
            draw(context, client.textRenderer, text, Math.round(x), Math.round(y), color, shadow);
            return;
        }
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(size / HUD_TEXT_SIZE, size / HUD_TEXT_SIZE);
            draw(context, client.textRenderer, text, 0, 0, color, shadow);
        } finally { context.getMatrices().popMatrix(); }
    }
    static void renderHudText(DrawContext context, MinecraftClient client, String text, float x, float y, float size, boolean shadow) {
        renderHudTextWithAlpha(context, client, text, x, y, size, shadow, 255);
    }
    static void renderHudTextColored(DrawContext context, MinecraftClient client, String text, float x, float y,
                                    float size, boolean shadow, int rgb) {
        renderHudTextColoredWithAlpha(context, client, text, x, y, size, shadow, rgb, 255);
    }
    static void renderScaledHudText(DrawContext context, MinecraftClient client, String text, float x, float y,
                                    float textX, float textY, float size, float scale, boolean shadow) {
        renderScaledHudTextWithAlpha(context, client, text, x, y, textX, textY, size, scale, shadow, 255);
    }
    static void renderScaledHudTextWithAlpha(DrawContext context, MinecraftClient client, String text, float x, float y,
                                             float textX, float textY, float size, float scale, boolean shadow, int alpha) {
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            renderHudTextWithAlpha(context, client, text, textX, textY, size, shadow, alpha);
        } finally { context.getMatrices().popMatrix(); }
    }
    static void renderScaledHudTextColored(DrawContext context, MinecraftClient client, String text, float x, float y,
                                           float textX, float textY, float size, float scale, boolean shadow, int rgb) {
        renderScaledHudTextColoredWithAlpha(context, client, text, x, y, textX, textY, size, scale, shadow, rgb, 255);
    }
    static void renderScaledHudTextColoredWithAlpha(DrawContext context, MinecraftClient client, String text, float x, float y,
                                                    float textX, float textY, float size, float scale, boolean shadow, int rgb, int alpha) {
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            renderHudTextColoredWithAlpha(context, client, text, textX, textY, size, shadow, rgb, alpha);
        } finally { context.getMatrices().popMatrix(); }
    }
}
