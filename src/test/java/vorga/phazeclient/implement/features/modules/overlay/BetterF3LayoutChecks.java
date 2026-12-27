package vorga.phazeclient.implement.features.modules.overlay;

public final class BetterF3LayoutChecks {
    public static void main(String[] args) {
        BetterF3Layout.Slide slide = new BetterF3Layout.Slide();
        near(0, slide.update(true, 0, .25f, .05f));
        near(.25f, slide.update(true, 125_000_000L, .25f, .05f));
        near(1, slide.update(true, 250_000_000L, .25f, .05f));
        near(1, slide.update(false, 250_000_000L, .25f, .05f));
        near(.25f, slide.update(false, 275_000_000L, .25f, .05f));
        near(0, slide.update(false, 300_000_000L, .25f, .05f));
        if (slide.active()) throw new AssertionError("Closed section still active");
        near(1, slide.update(true, 301_000_000L, 0, 0));
        near(0, slide.update(false, 302_000_000L, 0, 0));
        slide.reset();
        near(0, slide.update(true, 0, .25f, .05f));
        near(.25f, slide.update(false, 125_000_000L, .25f, .05f));
        near(.0625f, slide.update(true, 150_000_000L, .25f, .05f));

        box("Top Left", 2, 37, 1);
        box("Top Right", 248, 37, 1);
        box("Bottom Right", 248, 176, 1);
        box("Top Left", -70, 37, 0);
        box("Top Right", 320, 37, 0);
        box("Top Center", 127, -27, 0);
        box("Bottom Center", 127, 240, 0);
        box("Bottom Left", -34, 176, .5f);
        var clamped = BetterF3Layout.place("Top Right", 120, 90, 50, 27, 999, 999, 1);
        if (!clamped.contains(0, 63) || clamped.contains(50, 63) || clamped.contains(0, 90)) {
            throw new AssertionError("Unexpected editor bounds " + clamped);
        }
    }

    private static void near(float expected, float value) {
        if (Math.abs(expected - value) > .00001F) throw new AssertionError(expected + " vs " + value);
    }

    private static void box(String edge, int x, int y, float progress) {
        var box = BetterF3Layout.place(edge, 320, 240, 70, 27, 2, 37, progress);
        if (x != box.x() || y != box.y()) throw new AssertionError(edge + " " + box);
    }
}
