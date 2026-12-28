package vorga.phazeclient.implement.menu;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/** Assertions for the fixed Bench0 camera only. Runs after the sampler, never on the render thread. */
final class LabelImageAssertions {
    private LabelImageAssertions() {}

    static void verify(Path report, String id) {
        var transparent = read(report, id, "transparent");
        verifyFilter(transparent, read(report, id, "plain"), read(report, id, "proof"));
        checkBadge(report, id, "badge");
        checkBadge(report, id, "code");
    }

    private static Rectangle verifyFilter(BufferedImage clear, BufferedImage plain, BufferedImage blur) {
        Rectangle plate = bounds(clear, plain);
        Rectangle filtered = bounds(clear, blur);
        if (!plate.equals(filtered)) throw new AssertionError("Label bounds changed: " + plate + " vs " + filtered);
        int changed = 0;
        for (int y = plate.y; y < plate.y + plate.height; y++) {
            for (int x = plate.x; x < plate.x + plate.width; x++) {
                int before = plain.getRGB(x, y), after = blur.getRGB(x, y);
                if (Math.abs((before & 255) - (after & 255)) > 5) changed++;
            }
        }
        // This camera puts a bright helmet through the plate. A plain fallback must not pass.
        if (changed < plate.width) throw new AssertionError("No visible blur on helmet: " + changed);
        System.out.println("Verified label backdrop " + plate + ", changed pixels " + changed);
        return plate;
    }

    private static void checkBadge(Path report, String id, String kind) {
        var clear = read(report, id, kind);
        var plain = read(report, id, kind + "-plain");
        var blur = read(report, id, kind + "-blur");
        var plate = verifyFilter(clear, plain, blur);
        boolean code = kind.equals("code");
        var accessory = code ? null : read(report, id, "accessory");
        var wall = code ? null : read(report, id, "wall");
        int pixels = 0, occluded = 0;
        for (int y = plate.y; y < plate.y + plate.height; y++) {
            for (int x = plate.x; x < plate.x + plate.width; x++) {
                int rgb = clear.getRGB(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (x < plate.x + plate.height && (code ? r > Math.max(g, b) + 15 : g > r + 15 && g > b + 8)) {
                    pixels++;
                    if (rgb != plain.getRGB(x, y) || rgb != blur.getRGB(x, y)) {
                        throw new AssertionError("Changed badge colour: " + kind + " at " + x + "," + y);
                    }
                }
                if (code) continue;
                if (accessory.getRGB(x, y) != plain.getRGB(x, y)) throw new AssertionError("Accessory obscured label");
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

    private static Rectangle bounds(BufferedImage a, BufferedImage b) {
        int width = a.getWidth(), height = a.getHeight();
        Rectangle rect = null;
        // Exclude the player's animated arms and held items below the label.
        for (int y = height * 64 / 100; y < height * 69 / 100; y++) {
            for (int x = width * 4 / 10; x < width * 6 / 10; x++) {
                if (a.getRGB(x, y) == b.getRGB(x, y)) continue;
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
