package vorga.phazeclient.implement.menu;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/** Assertions for the fixed Bench0 camera only. Runs after the sampler, never on the render thread. */
final class LabelImageAssertions {
    private final int backdropNoise;

    private LabelImageAssertions(boolean shader) {
        // Temporal dithering on the helmet and floor can change pixels between screenshots.
        // This tolerance never applies to opaque glyphs, icons or the expected pixel rectangle.
        backdropNoise = shader ? 20 : 0;
    }

    static void verify(Path report, String id, boolean shader) {
        new LabelImageAssertions(shader).verify(report, id);
    }

    private void verify(Path report, String id) {
        var transparent = read(report, id, "transparent");
        verifyFilter(transparent, read(report, id, "plain"), read(report, id, "proof"), new Rectangle(921, 715, 76, 21));
        checkBadge(report, id, "badge");
        checkBadge(report, id, "code");
    }

    private Rectangle verifyFilter(BufferedImage clear, BufferedImage plain, BufferedImage blur, Rectangle expected) {
        Rectangle plate = bounds(clear, plain);
        Rectangle filtered = bounds(clear, blur);
        if (!plate.equals(expected) || !plate.equals(filtered)) throw new AssertionError("Label bounds changed: " + plate + " vs " + filtered);
        int changed = 0, letters = 0;
        for (int y = plate.y; y < plate.y + plate.height; y++) {
            for (int x = plate.x; x < plate.x + plate.width; x++) {
                int before = plain.getRGB(x, y), after = blur.getRGB(x, y);
                if (white(before)) {
                    if (before != after || before != clear.getRGB(x, y)) throw new AssertionError("Changed text colour at " + x + "," + y);
                    letters++;
                }
                if (backdropNoise == 0 ? Math.abs((before & 255) - (after & 255)) > 5
                        : different(before, after, backdropNoise)) changed++;
            }
        }
        // This camera puts a bright helmet through the plate. A plain fallback must not pass.
        if (letters < 300) throw new AssertionError("Missing label text: " + letters);
        if (changed < plate.width) throw new AssertionError("No visible blur on helmet: " + changed);
        System.out.println("Verified label backdrop " + plate + ", changed pixels " + changed);
        return plate;
    }

    private void checkBadge(Path report, String id, String kind) {
        var clear = read(report, id, kind);
        var plain = read(report, id, kind + "-plain");
        var blur = read(report, id, kind + "-blur");
        var plate = verifyFilter(clear, plain, blur, new Rectangle(912, 715, 94, 21));
        boolean code = kind.equals("code");
        var accessory = code ? null : read(report, id, "accessory");
        var wall = code ? null : read(report, id, "wall");
        int pixels = 0, occluded = 0;
        for (int y = plate.y; y < plate.y + plate.height; y++) {
            for (int x = plate.x; x < plate.x + plate.width; x++) {
                int rgb = clear.getRGB(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                boolean icon = x < plate.x + plate.height && (code ? r > Math.max(g, b) + 15 : g > r + 15 && g > b + 8);
                if (icon) {
                    pixels++;
                    if (rgb != plain.getRGB(x, y) || rgb != blur.getRGB(x, y)) {
                        throw new AssertionError("Changed badge colour: " + kind + " at " + x + "," + y);
                    }
                }
                if (code) continue;
                int tolerance = icon || white(rgb) ? 0 : backdropNoise;
                if (different(accessory.getRGB(x, y), plain.getRGB(x, y), tolerance)) {
                    throw new AssertionError("Accessory obscured label at " + x + "," + y);
                }
                // Vanilla lighting can tint bright white glyphs slightly (e.g. 252/255).
                if (x >= plate.x + plate.height && Math.min(r, Math.min(g, b)) >= 230) {
                    int behind = wall.getRGB(x, y) & 255;
                    if (behind < b - 15 && behind > 90) occluded++;
                }
            }
        }
        if (pixels < 8 || !code && occluded < 8) throw new AssertionError("Missing badge or world occlusion: " + kind + ", badge=" + pixels + ", glyphs=" + occluded);
        System.out.println("Verified " + pixels + " opaque " + kind + " pixels, bounds " + plate + ", occluded glyph pixels " + occluded);
    }

    private static boolean white(int rgb) {
        return (rgb >> 16 & 255) >= 230 && (rgb >> 8 & 255) >= 230 && (rgb & 255) >= 230;
    }

    private static boolean different(int a, int b, int tolerance) {
        if (tolerance == 0) return a != b;
        for (int channel = 0; channel < 24; channel += 8) {
            if (Math.abs((a >> channel & 255) - (b >> channel & 255)) > tolerance) return true;
        }
        return false;
    }

    private Rectangle bounds(BufferedImage a, BufferedImage b) {
        int width = a.getWidth(), height = a.getHeight();
        Rectangle rect = null;
        // Exclude the player's animated arms and held items below the label.
        for (int y = height * 64 / 100; y < height * 69 / 100; y++) {
            for (int x = width * 4 / 10; x < width * 6 / 10; x++) {
                if (!different(a.getRGB(x, y), b.getRGB(x, y), backdropNoise)) continue;
                if (rect == null) rect = new Rectangle(x, y, 1, 1);
                else rect.add(new Rectangle(x, y, 1, 1));
            }
        }
        if (rect == null || rect.width < rect.height * 2) throw new AssertionError("Missing plate: " + rect);
        return rect;
    }

    private static BufferedImage read(Path report, String id, String mode) {
        try { return ImageIO.read(report.resolve(id + "-" + mode + ".png").toFile()); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
}
