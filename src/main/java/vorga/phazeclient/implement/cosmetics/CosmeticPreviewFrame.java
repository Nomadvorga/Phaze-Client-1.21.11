package vorga.phazeclient.implement.cosmetics;

import java.util.Objects;

/** One page session. Content changes are immediate; only changing animation phases are rate limited. */
public final class CosmeticPreviewFrame implements AutoCloseable {
    private static final long ANIMATION_INTERVAL = 1_000_000_000L / 60L;
    private Object content;
    private Object animation;
    private long lastCapture;
    private long revision;
    private long rasters;
    private long composites;
    private boolean open = true;

    public boolean needsCapture(Object nextContent, Object nextAnimation, long now) {
        return open && (revision == 0 || !Objects.equals(content, nextContent)
                || !Objects.equals(animation, nextAnimation) && now - lastCapture >= ANIMATION_INTERVAL);
    }

    public void captured(Object nextContent, Object nextAnimation, long now) {
        if (!open) throw new IllegalStateException("Closed cosmetic preview session");
        content = nextContent;
        animation = nextAnimation;
        lastCapture = now;
        revision++;
    }

    public long revision() { return revision; }
    public boolean isOpen() { return open; }
    public long rasters() { return rasters; }
    public long composites() { return composites; }
    void rasterised() { rasters++; }
    void composited() { composites++; }

    /** Subpixel motion bins avoid recapturing identical poses just because the clock advanced. */
    public static Motion motion(float age, double seconds, float pixelsPerUnit,
                                float wingMotion, boolean wing, boolean pet, long activeFrame, Object capeFrame) {
        float pixels = Math.max(1, pixelsPerUnit);
        return new Motion(
                bin(Math.sin(age * 0.067F) * 0.05 * 0.75 * pixels),
                bin((Math.cos(age * 0.09F) * 0.05 + 0.05) * 0.75 * pixels),
                wing ? bin(Math.sin(seconds * 1.7) * wingMotion * 0.38 * Math.PI / 180 * 2 * pixels) : 0,
                pet ? bin(Math.sin(seconds * 2.1) * 0.025 * pixels) : 0,
                activeFrame, capeFrame);
    }

    private static int bin(double pixels) { return (int) Math.round(pixels * 8); }

    public record Motion(int armPitch, int armRoll, int wingFlex, int petBob,
                         long activeFrame, Object capeFrame) { }

    @Override public void close() {
        open = false;
        content = animation = null;
    }
}
