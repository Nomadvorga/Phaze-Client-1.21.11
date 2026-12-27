package vorga.phazeclient.api.system.font.msdf;

import vorga.phazeclient.api.system.logging.FailureNotice;

import com.google.gson.annotations.SerializedName;
import com.google.gson.Gson;
import vorga.phazeclient.api.system.cache.ClientAssetCache;
import vorga.phazeclient.api.system.cache.StartupCache;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class FontData {
    public static FontData loadCached(String name, byte[] json) {
        var cache = ClientAssetCache.get();
        String key = StartupCache.hash(json);
        byte[] cached = cache.read("font/" + name, key);
        if (cached != null) {
            try { return decode(cached); }
            catch (IOException | RuntimeException failure) { FailureNotice.FONT_DECODE.warnOnce(failure); }
        }
        FontData data = new Gson().fromJson(new String(json, StandardCharsets.UTF_8), FontData.class);
        try { cache.write("font/" + name, key, data.encode()); }
        catch (IOException failure) { FailureNotice.FONT_ENCODE.warnOnce(failure); }
        return data;
    }

    public byte[] encode() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(1);
            out.writeFloat(atlas.range); out.writeFloat(atlas.size);
            out.writeFloat(atlas.width); out.writeFloat(atlas.height);
            out.writeFloat(metrics.lineHeight); out.writeFloat(metrics.ascender); out.writeFloat(metrics.descender);
            out.writeInt(glyphs.size());
            for (GlyphData glyph : glyphs) {
                out.writeInt(glyph.unicode); out.writeFloat(glyph.advance);
                bounds(out, glyph.planeBounds); bounds(out, glyph.atlasBounds);
            }
            out.writeInt(kernings == null ? 0 : kernings.size());
            if (kernings != null) for (KerningData pair : kernings) {
                out.writeInt(pair.leftChar); out.writeInt(pair.rightChar); out.writeFloat(pair.advance);
            }
        }
        return bytes.toByteArray();
    }

    public static FontData decode(byte[] bytes) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != 1) throw new IOException("Font cache format");
            FontData data = new FontData();
            data.atlas = new AtlasData();
            data.atlas.range = number(in); data.atlas.size = number(in);
            data.atlas.width = number(in); data.atlas.height = number(in);
            if (data.atlas.range <= 0 || data.atlas.size <= 0 || data.atlas.width <= 0 || data.atlas.height <= 0) {
                throw new IOException("Font atlas dimensions");
            }
            data.metrics = new MetricsData();
            data.metrics.lineHeight = number(in); data.metrics.ascender = number(in); data.metrics.descender = number(in);
            int count = count(in, 65536);
            data.glyphs = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                GlyphData glyph = new GlyphData();
                glyph.unicode = in.readInt(); glyph.advance = number(in);
                if (!Character.isValidCodePoint(glyph.unicode)) throw new IOException("Font codepoint");
                glyph.planeBounds = bounds(in); glyph.atlasBounds = bounds(in);
                data.glyphs.add(glyph);
            }
            count = count(in, 1000000);
            data.kernings = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                KerningData pair = new KerningData();
                pair.leftChar = in.readInt(); pair.rightChar = in.readInt(); pair.advance = number(in);
                data.kernings.add(pair);
            }
            if (in.read() != -1) throw new IOException("Trailing font data");
            return data;
        }
    }

    private static int count(DataInputStream in, int maximum) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > maximum) throw new IOException("Font cache count");
        return count;
    }

    private static float number(DataInputStream in) throws IOException {
        float value = in.readFloat();
        if (!Float.isFinite(value)) throw new IOException("Font cache number");
        return value;
    }

    private static void bounds(DataOutputStream out, BoundsData bounds) throws IOException {
        out.writeBoolean(bounds != null);
        if (bounds != null) {
            out.writeFloat(bounds.left); out.writeFloat(bounds.top); out.writeFloat(bounds.right); out.writeFloat(bounds.bottom);
        }
    }

    private static BoundsData bounds(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return null;
        BoundsData bounds = new BoundsData();
        bounds.left = number(in); bounds.top = number(in); bounds.right = number(in); bounds.bottom = number(in);
        return bounds;
    }

    private AtlasData atlas;
    private MetricsData metrics;
    private List<GlyphData> glyphs;
    @SerializedName("kerning")
    private List<KerningData> kernings;

    public AtlasData atlas() {
        return atlas;
    }

    public MetricsData metrics() {
        return metrics;
    }

    public List<GlyphData> glyphs() {
        return glyphs;
    }

    public List<KerningData> kernings() {
        return kernings;
    }

    public static final class AtlasData {
        @SerializedName("distanceRange")
        private float range;
        private float size;
        private float width;
        private float height;

        public float range() {
            return range;
        }

        public float size() { return size; }

        public float width() {
            return width;
        }

        public float height() {
            return height;
        }
    }

    public static final class MetricsData {
        private float lineHeight;
        private float ascender;
        private float descender;

        public float lineHeight() {
            return lineHeight;
        }

        public float ascender() {
            return ascender;
        }

        public float descender() {
            return descender;
        }
    }

    public static final class GlyphData {
        private int unicode;
        private float advance;
        private BoundsData planeBounds;
        private BoundsData atlasBounds;

        public int unicode() {
            return unicode;
        }

        public float advance() {
            return advance;
        }

        public BoundsData planeBounds() {
            return planeBounds;
        }

        public BoundsData atlasBounds() {
            return atlasBounds;
        }
    }

    public static final class BoundsData {
        private float left;
        private float top;
        private float right;
        private float bottom;

        public float left() {
            return left;
        }

        public float top() {
            return top;
        }

        public float right() {
            return right;
        }

        public float bottom() {
            return bottom;
        }
    }

    public static final class KerningData {
        @SerializedName("unicode1")
        private int leftChar;
        @SerializedName("unicode2")
        private int rightChar;
        private float advance;

        public int leftChar() {
            return leftChar;
        }

        public int rightChar() {
            return rightChar;
        }

        public float advance() {
            return advance;
        }
    }
}
