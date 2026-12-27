package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.entity.effect.StatusEffectCategory;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import vorga.phazeclient.implement.features.modules.hud.PotionHud;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static vorga.phazeclient.implement.hud.HudInfoText.formatEffectDuration;
import static vorga.phazeclient.implement.hud.HudInfoText.getEffectName;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderHudTextColored;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderHudTextColoredWithAlpha;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;

final class PotionRenderer {
    private PotionRenderer() {}

    private static long potionSampleCycle = Long.MIN_VALUE;
    private static int potionSampleIndex;
    private static final Random POTION_PREVIEW_RANDOM = new Random();
    private static final class PotionPreview {
        static final StatusEffectInstance[] SAMPLES = {
                new StatusEffectInstance(StatusEffects.SPEED, 108 * 20, 1),
                new StatusEffectInstance(StatusEffects.STRENGTH, 151 * 20),
                new StatusEffectInstance(StatusEffects.REGENERATION, 45 * 20, 1),
                new StatusEffectInstance(StatusEffects.INVISIBILITY, 134 * 20),
                new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 252 * 20),
                new StatusEffectInstance(StatusEffects.NIGHT_VISION, 186 * 20)
        };
    }

    static void draw(
            DrawContext context,
            MinecraftClient client,
            PotionHud module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        List<StatusEffectInstance> effects = new ArrayList<>(client.player.getStatusEffects());
        effects.removeIf(module::excluded);
        boolean sample = frame.chatEditing() && effects.isEmpty();
        if (sample) {
            long cycle = System.currentTimeMillis() / 3_000L;
            if (cycle != potionSampleCycle) {
                potionSampleCycle = cycle;
                potionSampleIndex = POTION_PREVIEW_RANDOM.nextInt(PotionPreview.SAMPLES.length);
            }
            effects.add(PotionPreview.SAMPLES[potionSampleIndex]);
        } else if (effects.isEmpty()) return;
        else effects.sort(Comparator.comparing(effect -> effect.getEffectType().value().getName().getString()));

        boolean minimal = module.minimal.isValue();
        boolean names = !minimal && module.showNames.isValue();
        boolean reverse = module.reversed.isValue();
        int count = effects.size();
        String[] labels = new String[count], times = new String[count];
        float maxWidth = 0;
        for (int i = 0; i < count; i++) {
            StatusEffectInstance effect = effects.get(i);
            if (names) {
                String label = getEffectName(effect);
                labels[i] = module.uppercase.isValue() ? label.toUpperCase(java.util.Locale.ROOT) : label;
                maxWidth = Math.max(maxWidth, getHudTextWidth(client, labels[i], HUD_TEXT_SIZE));
            }
            times[i] = module.formatted.isValue() ? module.formattedTime(effect) : formatEffectDuration(effect);
            maxWidth = Math.max(maxWidth, getHudTextWidth(client, times[i], HUD_TEXT_SIZE));
        }

        boolean horizontal = module.horizontal.isValue();
        int columns = horizontal ? Math.min(4, count) : (count + 3) / 4;
        int rows = horizontal ? (count + 3) / 4 : Math.min(4, count);
        float cellWidth = Math.max(41, maxWidth + 6);
        float baseWidth = minimal ? (cellWidth + 3) * columns - 3 : maxWidth + 27;
        float baseHeight = minimal ? 44 * rows - 3 : 2 + count * 22;
        HudState origin = CustomHudRenderer.renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(origin.x, origin.y);
            context.getMatrices().scale(module.getRenderHudScale(), module.getRenderHudScale());
            for (int i = 0; i < count; i++) {
                StatusEffectInstance effect = effects.get(i);
                float centerX = (horizontal ? i % 4 : i / 4) * (cellWidth + 3) + cellWidth / 2;
                float rowY = minimal ? (horizontal ? i / 4 : i % 4) * 44 : 3 + 22 * i;
                float iconX = minimal ? centerX - 9 : reverse ? baseWidth - 21 : 3;
                context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, InGameHud.getEffectTexture(effect.getEffectType()),
                        Math.round(iconX), Math.round(rowY + (minimal ? 7 : 0)), 18, 18);
                if (names) {
                    int color = module.textColor.getColor();
                    if (module.effectColors.isValue()) color = effect.getEffectType().value().getColor();
                    else if (module.colorByType.isValue()) {
                        StatusEffectCategory category = effect.getEffectType().value().getCategory();
                        if (category == StatusEffectCategory.BENEFICIAL) color = 0xFF55FF55;
                        else if (category == StatusEffectCategory.HARMFUL) color = 0xFFFF5555;
                    }
                    float left = reverse ? baseWidth - 23 - getHudTextWidth(client, labels[i], HUD_TEXT_SIZE) : 23;
                    renderHudTextColored(context, client, labels[i], left, rowY, HUD_TEXT_SIZE, module.textShadow.isValue(), color);
                }
                int alpha = 255;
                if (!sample && module.flashOnExpiry.isValue() && !effect.isInfinite()
                        && effect.getDuration() <= 20 * module.blinkDuration.getInt()) {
                    origin.animating = true;
                    alpha = (int) (162 + 93 * Math.sin(frame.nowNs() / 160_000_000.0));
                }
                float timeWidth = getHudTextWidth(client, times[i], HUD_TEXT_SIZE);
                float left = minimal ? centerX - timeWidth / 2 : reverse ? baseWidth - 23 - timeWidth : 23;
                renderHudTextColoredWithAlpha(context, client, times[i], left, rowY + (minimal ? 28 : names ? 10 : 5),
                        HUD_TEXT_SIZE, module.textShadow.isValue(), module.durationColor.getColor(), alpha);
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }
}
