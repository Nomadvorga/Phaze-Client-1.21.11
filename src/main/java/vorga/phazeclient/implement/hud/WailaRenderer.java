package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import vorga.phazeclient.implement.features.modules.hud.WailaHud;

import static vorga.phazeclient.implement.hud.CustomHudRenderer.draw;
import static vorga.phazeclient.implement.hud.CustomHudRenderer.renderRectHud;
import static vorga.phazeclient.implement.hud.HudInfoText.wrapTextWithBrackets;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderScaledHudTextColored;

final class WailaRenderer {
    private final WailaTargetCache targets = new WailaTargetCache();

    void drawPanel(DrawContext context, MinecraftClient client, WailaHud module, HudFrame frame) {
        WailaTargetCache.Snapshot target = targets.read(client, module);
        renderWailaHud(context, client, module, wrapTextWithBrackets(target.text(), module), target.icon(), frame);
    }

    private static void renderWailaHud(
            DrawContext context,
            MinecraftClient client,
            WailaHud module,
            String text,
            ItemStack icon,
            HudFrame frame
    ) {
        float lineHeight = client.textRenderer.fontHeight + 1;
        float scale = module.getRenderHudScale();
        if (text.isBlank()) {
            if (!frame.chatEditing()) return;
            text = "Waila";
        }
        float padX = module.horizontalPadding.getInt();
        float padY = module.verticalPadding.getInt();
        String[] lines = text.split("\n");
        float maxTextWidth = 0.0f;
        for (String line : lines) {
            if (!line.isEmpty()) {
                maxTextWidth = Math.max(maxTextWidth, getHudTextWidth(client, line, HUD_TEXT_SIZE));
            }
        }

        float totalTextHeight = lines.length * lineHeight - 1;
        boolean showIcon = icon != null && !icon.isEmpty();
        float iconOffset = showIcon ? 19 : 0;
        float baseWidth = padX * 2 + iconOffset + maxTextWidth;
        float baseHeight = padY * 2 + Math.max(totalTextHeight, showIcon ? 16 : 0);

        HudState origin = renderRectHud(context, client, module, "", frame,
                baseWidth, baseHeight);

        float x = origin.x;
        float y = origin.y;

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());

            if (showIcon) {
                context.getMatrices().pushMatrix();
                try {
                    context.getMatrices().translate(x, y);
                    context.getMatrices().scale(scale, scale);
                    context.getMatrices().translate(padX, (baseHeight - 16) * 0.5f);
                    context.drawItem(icon, 0, 0);
                    draw(context);
                } finally {
                    context.getMatrices().popMatrix();
                }
            }

            float verticalOffset = (baseHeight - totalTextHeight) * 0.5f;
            float textXOffset = padX + iconOffset;
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                renderScaledHudTextColored(context, client, line, x, y, textXOffset, verticalOffset + (i * lineHeight),
                        HUD_TEXT_SIZE, scale, module.textShadow.isValue(), i == 0 ? module.textColor.getColor() : module.lineColor(line));
            }

        } finally {
            context.getMatrices().popMatrix();
        }
    }
}
