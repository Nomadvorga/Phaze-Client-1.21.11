package vorga.phazeclient.implement.menu.loading;

import com.mojang.blaze3d.opengl.GlStateManager;
import net.minecraft.client.texture.NativeImage;
import org.lwjgl.system.MemoryUtil;
import vorga.phazeclient.api.system.cache.ClientAssetCache;
import vorga.phazeclient.api.system.font.msdf.FontData;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL32C.*;

/** Reusable text layouts, backed by independently owned, persistently cached atlas pixels. */
final class LoadingFont {
    record Glyph(float x, float y, float width, float height, float u, float v, float uw, float vh) { }
    record Layout(Glyph[] glyphs, float left, float top, float width, float height) { }

    final Glyph[] glyphs;
    final float left;
    final float top;
    final float width;
    final float height;
    final float range;
    final int atlasWidth;
    final int atlasHeight;
    private int texture;

    private final Map<Integer, FontData.GlyphData> byCodepoint = new HashMap<>();
    private final Map<Long, Float> kerning = new HashMap<>();
    private final Map<String, Layout> layouts = new HashMap<>();

    private LoadingFont(FontData data, String word) {
        atlasWidth = (int) data.atlas().width();
        atlasHeight = (int) data.atlas().height();
        range = data.atlas().range();
        if (atlasWidth <= 0 || atlasHeight <= 0 || !Float.isFinite(range) || range <= 0) {
            throw new IllegalArgumentException("Invalid loading atlas");
        }
        for (var glyph : data.glyphs()) byCodepoint.put(glyph.unicode(), glyph);
        if (data.kernings() != null) for (var pair : data.kernings()) {
            kerning.put(pairKey(pair.leftChar(), pair.rightChar()), pair.advance());
        }
        Layout layout = layout(word);
        glyphs = layout.glyphs(); left = layout.left(); top = layout.top();
        width = layout.width(); height = layout.height();
    }

    Layout layout(String word) {
        return layouts.computeIfAbsent(word, this::createLayout);
    }

    private Layout createLayout(String word) {
        var glyphs = new ArrayList<Glyph>();
        float pen = 0, minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < word.length(); i++) {
            int codepoint = word.charAt(i);
            var glyph = byCodepoint.get(codepoint);
            if (glyph == null) throw new IllegalArgumentException("Missing glyph '" + word.charAt(i) + "'");
            if (i > 0) pen += kerning.getOrDefault(pairKey(word.charAt(i - 1), codepoint), 0.0F);
            var plane = glyph.planeBounds();
            var uv = glyph.atlasBounds();
            if (plane == null || uv == null) { pen += glyph.advance(); continue; }
            float x = pen + plane.left();
            float y = -plane.top();
            float w = plane.right() - plane.left();
            float h = plane.top() - plane.bottom();
            // NativeImage rows are top-down; JSON atlas coordinates are bottom-up.
            glyphs.add(new Glyph(x, y, w, h, uv.left() / atlasWidth,
                    1.0F - uv.top() / atlasHeight,
                    (uv.right() - uv.left()) / atlasWidth,
                    (uv.top() - uv.bottom()) / atlasHeight));
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x + w);
            maxY = Math.max(maxY, y + h);
            pen += glyph.advance();
        }
        if (glyphs.isEmpty()) return new Layout(new Glyph[0], 0, 0, 0, 0);
        return new Layout(glyphs.toArray(Glyph[]::new), minX, minY, maxX - minX, maxY - minY);
    }

    static LoadingFont load(String name, String word) throws IOException {
        String base = "/assets/minecraft/msdf/" + name;
        LoadingFont font;
        try (InputStream stream = BootstrapLoadingRenderer.resource(base + ".json")) {
            font = new LoadingFont(FontData.loadCached("bootstrap/" + name, stream.readAllBytes()), word);
        } catch (RuntimeException | IOException exception) {
            throw new IOException("Cannot read bootstrap MSDF metadata " + base + ".json", exception);
        }
        try {
            int length = Math.multiplyExact(Math.multiplyExact(font.atlasWidth, font.atlasHeight), 4);
            byte[] rgba = ClientAssetCache.get().read("loading-atlas/" + name, "rgba-v1");
            if (rgba == null || rgba.length != length) {
                rgba = new byte[length];
                try (InputStream stream = BootstrapLoadingRenderer.resource(base + ".png");
                     NativeImage image = NativeImage.read(NativeImage.Format.RGBA, stream)) {
                    if (image.getWidth() != font.atlasWidth || image.getHeight() != font.atlasHeight) {
                        throw new IOException("Atlas dimensions disagree with JSON: " + base);
                    }
                    int offset = 0;
                    for (int y = 0; y < font.atlasHeight; y++) for (int x = 0; x < font.atlasWidth; x++) {
                        int argb = image.getColorArgb(x, y);
                        rgba[offset++] = (byte) (argb >>> 16); rgba[offset++] = (byte) (argb >>> 8);
                        rgba[offset++] = (byte) argb; rgba[offset++] = (byte) (argb >>> 24);
                    }
                }
                ClientAssetCache.get().write("loading-atlas/" + name, "rgba-v1", rgba);
            }
            ByteBuffer pixels = MemoryUtil.memAlloc(length);
            try {
                // Do not use NativeImage.upload(): it changes Minecraft's cached GL state.
                pixels.put(rgba);
                pixels.flip();
                // TextureUtil's GL lifecycle methods were removed in 1.21.11.
                // GlStateManager tracks the allocation and invalidates cached bindings on deletion.
                font.texture = GlStateManager._genTexture();
                if (font.texture == 0) throw new IOException("Cannot allocate bootstrap atlas " + base);
                GlStateManager._activeTexture(LoadingGlState.ATLAS_TEXTURE_UNIT);
                GlStateManager._bindTexture(font.texture);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
                glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
                glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
                glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
                // Linear RGBA8: sRGB decoding would corrupt the distance field.
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, font.atlasWidth, font.atlasHeight,
                        0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
                if (glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH) != font.atlasWidth) {
                    throw new IOException("OpenGL did not allocate bootstrap atlas " + base);
                }
            } finally {
                MemoryUtil.memFree(pixels);
            }
            return font;
        } catch (RuntimeException | IOException | Error exception) {
            font.close();
            throw new IOException("Cannot upload bootstrap MSDF atlas " + base + ".png", exception);
        }
    }

    int texture() {
        return texture;
    }

    void close() {
        if (texture != 0) GlStateManager._deleteTexture(texture);
        texture = 0;
    }

    private static long pairKey(int first, int second) {
        return ((long) first << 32) | (second & 0xFFFFFFFFL);
    }
}
