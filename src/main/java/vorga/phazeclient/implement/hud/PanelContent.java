package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.implement.features.modules.hud.CpsHud;
import vorga.phazeclient.implement.features.modules.hud.PingHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.SprintHud;

import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudTextDraw.*;

/** Content in panel coordinates, shared by live rendering and editor captures. */
final class PanelContent {
    private PanelContent() { }

    static int iconSpace(RectHudModule hud) {
        return hud instanceof SprintHud sprint && sprint.iconMode.isValue() ? 10 : 0;
    }

    static void draw(DrawContext context, MinecraftClient client, RectHudModule module, String text,
                     float x, float y, float scale, float tx, float ty, int color) {
        boolean shadow = module.textShadow.isValue();
        boolean brackets = !module.background.isValue() && module.showBrackets.isValue()
                && text.startsWith("[") && text.endsWith("]");
        boolean icon = iconSpace(module) != 0;
        if (!brackets && !icon && !(module instanceof CpsHud)) {
            renderScaledHudTextColored(context, client, text, x, y, tx, ty, HUD_TEXT_SIZE, scale, shadow, color);
            return;
        }
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            if (brackets) {
                tx = part(context, client, "[", tx, ty, shadow, module.bracketColor.getColor());
                text = text.substring(1, text.length() - 1);
            }
            if (icon) {
                movementIcon(context, text, Math.round(tx), Math.round(ty), color, shadow);
                tx += iconSpace(module);
            }
            int divider = text.indexOf("  ");
            if (module instanceof CpsHud cps && divider >= 0) {
                float center = tx + getHudTextWidth(client, text.substring(0, divider + 1), HUD_TEXT_SIZE);
                var matrices = context.getMatrices();
                matrices.pushMatrix();
                try {
                    matrices.translate(center - 0.5f, ty - 0.5f);
                    if (shadow) {
                        matrices.translate(0.75f, 0.5f);
                        context.fill(0, 0, 1, 9, 0x6F000000);
                        matrices.translate(-0.75f, -0.5f);
                    }
                    context.fill(0, 0, 1, 9, cps.lineColor.getColor());
                } finally {
                    matrices.popMatrix();
                }
            }
            tx = part(context, client, text, tx, ty, shadow, color);
            if (brackets) part(context, client, "]", tx, ty, shadow, module.bracketColor.getColor());
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    private static float part(DrawContext context, MinecraftClient client, String text, float x, float y,
                              boolean shadow, int color) {
        if (text.isEmpty()) return x;
        renderHudTextColored(context, client, text, x, y, HUD_TEXT_SIZE, shadow, color);
        return x + getHudTextWidth(client, text, HUD_TEXT_SIZE);
    }

    // Hand-drawn 8 by 8 silhouettes, one byte per row.
    private static void movementIcon(DrawContext context, String label, int x, int y, int color, boolean shadow) {
        long pixels = switch (label) {
            case "Idle" -> 0x0000007E7E000000L;
            case "Sneak" -> 0x0030307C463C2466L;
            case "Riding", "Dismount" -> 0x000303427E7E2424L;
            case "Flying" -> 0x183C7EDB18181800L;
            case "Down" -> 0x00181818DB7E3C18L;
            default -> 0x0048241212244800L;
        };
        for (int offset = shadow ? 1 : 0; offset >= 0; offset--) {
            for (int row = 0; row < 8; row++) {
                int bits = (int) (pixels >>> (56 - 8 * row)) & 255;
                int top = y + row + offset;
                while (bits != 0) {
                    int right = 8 - Integer.numberOfTrailingZeros(bits);
                    int count = Integer.numberOfTrailingZeros(~(bits >>> (8 - right)));
                    context.fill(x + offset + right - count, top, x + offset + right, top + 1, offset == 0 ? color : 0x99000000);
                    bits &= 255 << (8 - right + count);
                }
            }
        }
    }

    record PingLine(String prefix, String value, String change, String suffix, boolean brackets, int ping) {
        static PingLine read(PingHud module, MinecraftClient client) {
            long now = System.nanoTime();
            if (client.isIntegratedServerRunning() || client.getCurrentServerEntry() == null) {
                module.resetPingCache();
            } else {
                module.updatePing(HudInfoText.getServerPing(client), System.identityHashCode(client.getNetworkHandler()), now);
            }
            int ping = module.getCachedPing();
            boolean reverse = module.reverseOrder.isValue();
            return new PingLine(reverse ? "" : module.label(), module.numberText(ping), module.spikeText(now),
                    reverse ? module.label() : "", !module.background.isValue() && module.showBrackets.isValue(), ping);
        }

        float width(MinecraftClient client) {
            return getHudTextWidth(client, prefix + value + change + suffix, HUD_TEXT_SIZE)
                    + (brackets ? getHudTextWidth(client, "[]", HUD_TEXT_SIZE) : 0);
        }

        void draw(DrawContext context, MinecraftClient client, PingHud module, float x, float y, float panelWidth) {
            if (module.signalBars.isValue()) drawBars(context, module, panelWidth);
            boolean shadow = module.textShadow.isValue();
            if (brackets) x = part(context, client, "[", x, y, shadow, module.bracketColor.getColor());
            x = part(context, client, prefix, x, y, shadow, module.prefixColor());
            x = part(context, client, value, x, y, shadow, module.numberColor(ping));
            x = part(context, client, change, x, y, shadow, module.spikeColor());
            x = part(context, client, suffix, x, y, shadow, module.prefixColor());
            if (brackets) part(context, client, "]", x, y, shadow, module.bracketColor.getColor());
        }

        private void drawBars(DrawContext context, PingHud module, float width) {
            int strength = ping < 0 ? 0 : ping < 60 ? 5 : ping < 150 ? 4 : ping < 300 ? 3 : ping < 600 ? 2 : 1;
            int start = Math.round((width - 19) * 0.5f);
            int active = module.barColor(ping), inactive = module.pingIconBackgroundColor.getColor();
            for (int bar = 0; bar < 5; bar++) {
                int left = start + bar * 4, top = 10 - bar * 2;
                int color = bar < strength ? active : inactive;
                if (module.iconShadow.isValue()) context.fill(left + 1, top + 1, left + 4, 15, (color >>> 25) << 24);
                context.fill(left, top, left + 3, 14, color);
            }
        }
    }
}
