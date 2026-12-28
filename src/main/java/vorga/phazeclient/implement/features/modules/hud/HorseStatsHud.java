package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.passive.AbstractHorseEntity;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.base.util.Lang;

import java.util.Locale;

/** Anchored to the horse inventory, so the panel follows the screen's GUI scale. */
public final class HorseStatsHud extends Module {
    private static final HorseStatsHud INSTANCE = new HorseStatsHud();
    private static final int RIGHT = 168;
    private static final int BAR_WIDTH = 84;
    private static final int[] SPEED_ICON = {0x11, 0x22, 0x44, 0x22, 0x11};
    private static final int[] JUMP_ICON = {0x08, 0x1c, 0x3e, 0x6b, 0x08, 0x08, 0x08};
    private static final int[] HEART_ICON = {0x36, 0x7f, 0x7f, 0x3e, 0x1c, 0x08};

    public final ColorSetting textColor = new ColorSetting("Text Color", "Labels, numbers and score").value(0xFF404040).noAlpha();
    public final ColorSetting speedColor = new ColorSetting("Speed Color", "Movement speed").value(0xFF2D68CF).noAlpha();
    public final ColorSetting jumpColor = new ColorSetting("Jump Color", "Jump height").value(0xFF12AF0D).noAlpha();
    public final ColorSetting healthColor = new ColorSetting("Health Color", "Maximum health").value(0xFFCF2D2D).noAlpha();

    private HorseStatsHud() {
        super("horse_stats_hud", "Horse Stats", ModuleCategory.HUD);
        setup(new SectionSetting("General"), textColor,
                new SectionSetting("Bar Colors"), speedColor, jumpColor, healthColor);
        pair(speedColor, jumpColor);
    }

    public static HorseStatsHud getInstance() { return INSTANCE; }
    @Override public String getIcon() { return "horse_stats_hud.png"; }
    @Override public String getDescription() { return "Shows speed, jump height and maximum health in the horse inventory"; }

    record Stats(double speed, double jump, double health, boolean russian) {
        private static double ratio(double value, double low, double high) {
            return Math.clamp((value - low) / (high - low), 0.0, 1.0);
        }
        double speedRatio() { return ratio(speed, .1125, .3375); }
        double jumpRatio() { return ratio(jump, .4, 1.0); }
        double healthRatio() { return ratio(health, 15, 30); }
        double rating() { return (speedRatio() + jumpRatio() + healthRatio()) * 100 / 3; }

        // Estimate steady forward speed on ordinary ground and a full jump with vanilla gravity.
        double blocksPerSecond() { return speed * 20 * .98 / (1 - .6 * .91); }
        double jumpHeight() {
            double height = 0;
            for (double vy = Math.clamp(jump, 0.0, 32.0); vy > 0; vy = (vy - .08) * .98) height += vy;
            return height;
        }
        String format(double value) {
            String number = String.format(Locale.ROOT, "%.1f", value);
            return russian ? number.replace('.', ',') : number;
        }
    }

    private Stats last;
    private String score, rating, speedText, jumpText, healthText;

    public void draw(DrawContext ctx, TextRenderer font, AbstractHorseEntity horse,
                     boolean compact, int x, int y, int titleEnd) {
        double speed = horse.getAttributeValue(EntityAttributes.MOVEMENT_SPEED);
        double jump = horse.getAttributeValue(EntityAttributes.JUMP_STRENGTH);
        double health = horse.getMaxHealth();
        boolean ru = Lang.RU.equals(Lang.getActive());
        if (last == null || last.speed != speed || last.jump != jump || last.health != health || last.russian != ru) {
            last = new Stats(speed, jump, health, ru);
            score = last.format(last.rating()) + "%";
            rating = Lang.t("horse.score").replace("%s", score);
            speedText = last.format(last.blocksPerSecond());
            jumpText = last.format(last.jumpHeight());
            healthText = last.format(health * .5);
        }
        int ink = textColor.getColor();
        int blue = speedColor.getColor(), green = jumpColor.getColor(), red = healthColor.getColor();
        if (compact) {
            int width = font.getWidth(score) + font.getWidth(speedText) + font.getWidth(jumpText)
                    + font.getWidth(healthText) + 3 * (12 + 3);
            int top = headerY(ctx, x, y, titleEnd, RIGHT - width);
            int right = chip(ctx, font, x + RIGHT, top, healthText, red, ink, last.healthRatio(), HEART_ICON);
            right = chip(ctx, font, right, top, jumpText, green, ink, last.jumpRatio(), JUMP_ICON);
            right = chip(ctx, font, right, top, speedText, blue, ink, last.speedRatio(), SPEED_ICON);
            ctx.drawText(font, score, right - font.getWidth(score), top, ink, false);
            return;
        }
        int left = 124 - font.getWidth(rating) / 2;
        ctx.drawText(font, rating, x + left, headerY(ctx, x, y, titleEnd, left), ink, false);
        row(ctx, font, x + 82, y + 20, Lang.t("horse.speed"), speedText, blue, ink, last.speedRatio());
        row(ctx, font, x + 82, y + 37, Lang.t("horse.jump"), jumpText, green, ink, last.jumpRatio());
        row(ctx, font, x + 82, y + 54, Lang.t("horse.health"), healthText, red, ink, last.healthRatio());
    }

    // Keep long custom names and chest slots clear by moving the header above the panel.
    private static int headerY(DrawContext ctx, int x, int y, int titleEnd, int left) {
        if (titleEnd + 3 <= left) return y + 5;
        ctx.fill(x + left - 3, y - 15, x + RIGHT + 3, y - 1, 0xFFC6C6C6);
        return y - 13;
    }

    private static void row(DrawContext ctx, TextRenderer font, int x, int y, String label,
                            String value, int color, int ink, double fraction) {
        int right = x + BAR_WIDTH;
        int valueX = right - font.getWidth(value);
        ctx.drawText(font, font.trimToWidth(label, Math.max(0, valueX - x - 3)), x, y, ink, false);
        ctx.drawText(font, value, valueX, y, ink, false);
        ctx.fill(x, y + 10, right, y + 12, 0xB0202020);
        ctx.fill(x, y + 10, x + (int) (BAR_WIDTH * fraction), y + 12, color);
    }

    private static int chip(DrawContext ctx, TextRenderer font, int right, int y, String value,
                            int color, int ink, double fraction, int[] glyph) {
        int width = font.getWidth(value) + 12;
        int x = right - width;
        int top = y + (8 - glyph.length) / 2;
        for (int row = 0; row < glyph.length; row++) {
            int bits = glyph[row];
            while (bits != 0) {
                int pixel = Integer.numberOfTrailingZeros(bits);
                int run = Integer.numberOfTrailingZeros(~(bits >>> pixel));
                ctx.fill(x + 1 + pixel, top + row, x + 1 + pixel + run, top + row + 1, color);
                bits &= -1 << (pixel + run);
            }
        }
        ctx.drawText(font, value, x + 12, y, ink, false);
        ctx.fill(x, y + 10, right, y + 11, 0xFF404040);
        ctx.fill(x, y + 10, x + (int) (fraction * width), y + 11, color);
        return x - 3;
    }
}
