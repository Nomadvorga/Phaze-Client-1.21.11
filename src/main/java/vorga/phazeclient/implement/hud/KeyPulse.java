package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.entity.player.PlayerModelPart;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud.AnimationOptions;

import java.awt.Color;
import java.util.ArrayList;

/** Sample input on each game frame, even when the HUD is being reused. */
final class KeyPulse {
    private static final long FADE_NS = 75_000_000L;
    private final ArrayList<Wave> waves = new ArrayList<>();
    private boolean down, synced, animated;
    private long changedAt, lastFrame;
    private boolean transitioning;
    private float fill;

    static final class Wave {
        private final long duration;
        private final boolean ease;
        private final boolean complete;
        private long elapsed;
        private KeySand sand;

        Wave(AnimationOptions options, boolean synced, long now) {
            complete = synced || options.timer.isSelected("Complete");
            // Duration covers the whole path. A return trip has two equal legs.
            long cycle = Math.round(options.duration.getValue() * 1000) * 1_000_000L;
            duration = complete ? cycle / 2 : cycle;
            ease = options.timing.isSelected("Ease");
            if (options.shape.isSelected("Sand")) sand = new KeySand(now);
        }

        float phase() { return (float) elapsed / duration; }
        float progress(boolean synced) {
            float p = 1 - Math.abs(1 - phase());
            if (synced) return p;
            // Stacked samples the vertical cubic ordinate directly. Only Ease
            // raises the first ordinate, the other presets share smoothstep.
            float smooth = p * p * (3 - 2 * p);
            return ease ? smooth + .3f * p * (1 - p) * (1 - p) : smooth;
        }
    }

    void reset() {
        waves.clear();
        down = synced = animated = transitioning = false;
        changedAt = lastFrame = 0;
        fill = 0;
    }

    boolean isDown() { return down; }
    boolean isAnimating() { return transitioning || !waves.isEmpty(); }
    int count() { return waves.size(); }
    Wave wave(int i) { return waves.get(i); }

    void advance(boolean pressed, AnimationOptions options, long now) {
        boolean active = options.animate.isValue();
        boolean follow = active && options.type.isSelected("Synced");
        boolean reset = active != animated || follow != synced;
        boolean edge = pressed != down;
        long dt = Math.max(0, now - lastFrame);
        lastFrame = now;
        if (reset) {
            waves.clear();
            transitioning = false;
            synced = follow;
            animated = active;
        }
        if (!active) {
            if (edge) changedAt = now;
            transitioning = !reset && (edge || transitioning) && now - changedAt < FADE_NS;
            float t = transitioning ? (now - changedAt) / (float) FADE_NS : 1;
            fill = pressed ? t : 1 - t;
        } else {
            // Settle the preceding interval before applying the new input edge.
            for (int i = waves.size() - 1; i >= 0; i--) {
                Wave wave = waves.get(i);
                wave.elapsed += dt;
                if (synced && down) wave.elapsed = Math.min(wave.elapsed, wave.duration);
                else if (wave.elapsed >= wave.duration * (wave.complete ? 2 : 1)) waves.remove(i);
            }
            if (synced && edge && !waves.isEmpty()) {
                Wave wave = waves.getFirst();
                wave.elapsed = 2 * wave.duration - wave.elapsed;
            } else if (pressed && (edge || reset)) {
                waves.add(new Wave(options, synced, now));
            }
        }
        down = pressed;
    }

    int background(AnimationOptions options, int normal, int pressed) {
        if (options.animate.isValue() || fill <= 0) return normal;
        if (fill >= 1) return pressed;
        int result = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int a = normal >>> shift & 255, b = pressed >>> shift & 255;
            result |= Math.round(a + fill * (b - a)) << shift;
        }
        return result;
    }

    static int effectColor(AnimationOptions options, int pressed, float phase) {
        if (!options.animateColor.isValue()) return pressed;
        return phase <= 1 ? blend(options.start, options.middle, phase) : blend(options.middle, options.end, phase - 1);
    }

    private static int blend(ColorSetting a, ColorSetting b, float t) {
        if (t <= 0) return a.getColor();
        if (t >= 1) return b.getColor();
        float hue = b.getHue() - a.getHue();
        hue -= Math.round(hue);
        int rgb = Color.HSBtoRGB(a.getHue() + t * hue,
                a.getSaturation() + t * (b.getSaturation() - a.getSaturation()),
                a.getBrightness() + t * (b.getBrightness() - a.getBrightness()));
        int alpha = Math.round(255 * (a.getAlpha() + t * (b.getAlpha() - a.getAlpha())));
        return alpha << 24 | rgb & 0xFFFFFF;
    }

    void draw(DrawContext ctx, MinecraftClient client, KeyLayout.Box box, AnimationOptions options, int pressed) {
        if (waves.isEmpty()) return;
        String effect = options.shape.getSelected();
        int shape = options.shape.getList().indexOf(effect);
        float width = box.width(), height = box.height();
        var matrix = ctx.getMatrices();
        matrix.pushMatrix();
        try {
            matrix.translate(box.x(), box.y());
            for (int i = 0; i < waves.size(); i++) {
                Wave wave = waves.get(i);
                float progress = wave.progress(synced);
                if (progress <= 0) continue;
                if (effect.equals("Head Fill")) {
                    if (client.player == null) continue;
                    matrix.pushMatrix();
                    try {
                        float inset = .5f * (1 - progress);
                        matrix.translate(width * inset, height * inset);
                        matrix.scale(width * progress / 8f, height * progress / 8f);
                        PlayerSkinDrawer.draw(ctx, client.player.getSkin().body().texturePath(), 0, 0, 8,
                                client.player.isModelPartVisible(PlayerModelPart.HAT), false, 0xFFFFFFFF);
                    } finally { matrix.popMatrix(); }
                    continue;
                }
                int color = effectColor(options, pressed, wave.phase());
                if (effect.equals("Sand")) {
                    if (wave.sand == null) wave.sand = new KeySand(lastFrame);
                    wave.sand.update(lastFrame);
                    wave.sand.draw(ctx, width, height, color);
                } else {
                    KeyMask.draw(ctx, width, height, shape, progress, color);
                }
            }
        } finally { matrix.popMatrix(); }
    }
}
