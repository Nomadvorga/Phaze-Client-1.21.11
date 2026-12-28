package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.hud.BossBarHudAccess;
import vorga.phazeclient.implement.features.modules.hud.*;

import static vorga.phazeclient.implement.hud.CustomHudRenderer.layout;
import static vorga.phazeclient.implement.hud.HudPaint.renderSolidHudBackground;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_COLOR;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudStyle.textPanelY;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;

/** Panel geometry and painting shared by direct and captured draws. */
final class HudPanelPainter {
    private HudPanelPainter() {}

    static void renderRectHud(
            DrawContext context,
            MinecraftClient client,
            RectHudModule module,
            String text,
            HudFrame frame
    ) {
        float height = module.textPanelHeight(client.textRenderer.fontHeight);
        float width = module.textPanelWidth(getHudTextWidth(client, text, HUD_TEXT_SIZE) + PanelContent.iconSpace(module));
        if (hasServerIcon(module)) width += height;
        HudState state = renderRectHud(context, client, module, text, frame, width, height);
        if (module instanceof ServerAddressHud address && address.displayServerIcon.isValue()) {
            address.renderServerIcon(context, state.x, state.y, height * module.getRenderHudScale(), frame.inverseGuiScale());
        }
    }

    private static boolean hasServerIcon(RectHudModule module) {
        return module instanceof ServerAddressHud address && address.displayServerIcon.isValue() && address.getServerInfo() != null;
    }

    static HudState renderRectHud(
            DrawContext context,
            MinecraftClient client,
            RectHudModule module,
            String text,
            HudFrame frame,
            float baseWidth,
            float baseHeight
    ) {
        HudState state = layout(module, frame, baseWidth, baseHeight);
        float x = state.x, y = state.y, scale = module.getRenderHudScale();
        if (module instanceof BossBarHud boss && frame.chatEditing() && !boss.hasLiveBars()) {
            ((BossBarHudAccess) client.inGameHud.getBossBarHud()).phaze$renderPreview(context);
        }

        float textY = textPanelY(baseHeight);

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());

            context.getMatrices().pushMatrix();
            try {
                context.getMatrices().translate(x, y);
                context.getMatrices().scale(scale, scale);

                HudBackground.draw(context, client, state, frame);
                if (module instanceof HudContent content) content.paint(context, client, frame.chatEditing());
            } finally {
                context.getMatrices().popMatrix();
            }

            int textColor = module.textColor.getColor();
            if (module instanceof MemoryHud memoryHud) {
                textColor = memoryHud.getMemoryColor();
            } else if (module instanceof HealthIndicator) {
                int healthColor = ((HealthIndicator) module).getCurrentHpColor();
                if (healthColor != HUD_TEXT_COLOR) {
                    textColor = healthColor;
                }
            } else if (module instanceof TpsHud) {
                int tpsColor = ((TpsHud) module).getColor();
                if (tpsColor != HUD_TEXT_COLOR) {
                    textColor = tpsColor;
                }
            }

            if (module instanceof PackDisplayHud packDisplay) {
                renderPackDisplayText(context, client, packDisplay, x, y, baseHeight, scale, textColor);
            } else if (!text.isEmpty() && !(module instanceof BossBarHud)) {
                float textX = RectHudModule.textPanelX(baseWidth + (hasServerIcon(module) ? baseHeight : 0),
                        getHudTextWidth(client, text, HUD_TEXT_SIZE) + PanelContent.iconSpace(module));
                PanelContent.draw(context, client, module, text, x, y, scale, textX, textY, textColor);
            }

        } finally {
            context.getMatrices().popMatrix();
        }
        return state;
    }

    private static void renderPackDisplayText(
            DrawContext context,
            MinecraftClient client,
            PackDisplayHud module,
            float x,
            float y,
            float baseHeight,
            float scale,
            int textColor
    ) {
        net.minecraft.text.Text title = module.getNameText(client);
        float panelWidth = module.getPanelBaseWidth(client);
        int textX = module.getLineX(panelWidth, -1);
        boolean hasDescription = module.hasDescription(client);
        float titleY = (baseHeight - module.getContentTextHeight()) * 0.5f;

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            context.drawText(client.textRenderer, title, textX, Math.round(titleY), textColor, module.textShadow.isValue());

            if (hasDescription) {
                float lineY = titleY + 11;
                int index = 0;
                for (Text line : module.getDescriptionLines(client)) {
                    textX = module.getLineX(panelWidth, index++);
                    context.drawText(client.textRenderer, line, textX, Math.round(lineY), textColor, module.textShadow.isValue());
                    lineY += 11;
                }
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    static void renderConsumableHud(
            DrawContext context,
            MinecraftClient client,
            Consumable module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        Consumable.Layout layout = module.computeLayout(frame.chatEditing());
        if (layout.entries().isEmpty()) {
            return;
        }

        float baseWidth = layout.baseWidth();
        float baseHeight = layout.baseHeight();

        HudState state = layout(module, frame, baseWidth, baseHeight);
        float x = state.x, y = state.y, scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);

            HudBackground.draw(context, client, state, frame);

            for (Consumable.IconEntry entry : layout.entries()) {
                if ((entry.fill() >>> 24) != 0) {
                    renderSolidHudBackground(context, entry.x(), entry.y(), entry.width(), entry.height(),
                            entry.fill(), module.cornerRounding.getValue());
                }
                if (entry.thickness() > 0.0F) {
                    HudPaint.drawBorder(context, entry.x(), entry.y(), entry.width(), entry.height(),
                            entry.edge(), entry.thickness(), module.cornerRounding.getValue());
                }
                module.drawEntry(context, client, entry);
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    static void renderPingHud(
            DrawContext context,
            MinecraftClient client,
            PingHud module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        PanelContent.PingLine line = PanelContent.PingLine.read(module, client);
        boolean bars = module.signalBars.isValue();
        float textWidth = line.width(client);
        float baseWidth = bars ? Math.max(28, textWidth + 8) : module.textPanelWidth(textWidth);
        float height = module.textPanelHeight(client.textRenderer.fontHeight);
        float baseHeight = bars ? Math.max(28, height + 10) : height;
        HudState origin = renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);

        float scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(origin.x, origin.y);
            context.getMatrices().scale(scale, scale);
            line.draw(context, client, module, RectHudModule.textPanelX(baseWidth, textWidth),
                    bars ? 15 + textPanelY(baseHeight - 15) : textPanelY(baseHeight), baseWidth);
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    static void renderTrapTimerHud(
            DrawContext context,
            MinecraftClient client,
            TrapTimer module,
            Text text,
            HudFrame frame
    ) {
        float baseWidth = module.textPanelWidth(client.textRenderer.getWidth(text));
        float baseHeight = module.textPanelHeight(client.textRenderer.fontHeight);
        module.ensureDefaultHudPosition(frame.screenWidth(), frame.screenHeight(), baseWidth, baseHeight);

        HudState origin = renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);
        float x = origin.x;
        float y = origin.y;
        float scale = module.getRenderHudScale();

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            float textX = RectHudModule.textPanelX(baseWidth, client.textRenderer.getWidth(text));
            float textY = textPanelY(baseHeight);
            context.drawText(client.textRenderer, text, Math.round(textX), Math.round(textY), module.textColor.getColor(), module.textShadow.isValue());
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    static void renderPaperDollHud(DrawContext context, MinecraftClient mc, PaperDoll module, HudFrame frame) {
        if (module == null || !module.isEnabled()) return;
        if (mc == null || mc.player == null || mc.world == null || mc.options == null) return;
        if (mc.options.hudHidden) return;

        boolean chatEditing = mc.currentScreen instanceof ChatScreen;
        Entity subject = PaperDollRenderer.subject(mc);
        if (subject == null || !chatEditing && PaperDollRenderer.isHidden(mc, module, subject)) return;

        HudState state = layout(module, frame, PaperDoll.BASE_WIDTH, PaperDoll.BASE_HEIGHT);
        float scale = module.getRenderHudScale();
        float panelX = state.x / frame.guiScale(), panelY = state.y / frame.guiScale();
        float panelW = state.width / frame.guiScale();
        PaperDollRenderer.draw(context, module, subject,
                panelX + panelW * 0.5F, panelY + PaperDoll.FEET_Y * scale,
                PaperDoll.BASE_DOLL_SIZE * scale, mc.getRenderTickCounter().getTickProgress(true));
    }

    private static final int PHAZE_INV_SLOT = 18;
    private static final int PHAZE_INV_ICON = 16;
    private static final int PHAZE_INV_BORDER = 7;
    private static final Identifier PHAZE_INV_PANEL_SPRITE = Identifier.of("phaze", "shulker_box_tooltip");

    static void renderInventoryHud(
            DrawContext context,
            MinecraftClient client,
            InventoryHud module,
            HudFrame frame
    ) {
        if (module == null || !module.isEnabled() || client == null || client.player == null || client.options == null) {
            return;
        }
        if (client.options.hudHidden) {
            return;
        }

        if (!module.visible(client, frame.chatEditing())) return;
        int border = module.compact.isValue() ? 0 : PHAZE_INV_BORDER;
        float baseWidth = border * 2.0F + PHAZE_INV_SLOT * 9.0F;
        float baseHeight = border * 2.0F + PHAZE_INV_SLOT * 3.0F;
        HudState state = layout(module, frame, baseWidth, baseHeight);
        float panelX = state.x, panelY = state.y, scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(panelX, panelY);
            context.getMatrices().scale(scale, scale);

            if (module.background.isValue() && module.compact.isValue()) {
                context.fill(0, 0, (int) baseWidth, (int) baseHeight, module.getResolvedBackgroundColor(client));
                if (module.showGrid.isValue()) {
                    for (int row = 0; row < 3; row++) {
                        for (int col = 0; col < 9; col++) {
                            int left = col * PHAZE_INV_SLOT + 1, top = row * PHAZE_INV_SLOT + 1;
                            context.fill(left, top, left + PHAZE_INV_ICON, top + PHAZE_INV_ICON, module.gridColor.getColor());
                        }
                    }
                }
            } else if (module.background.isValue()) {
                context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, PHAZE_INV_PANEL_SPRITE, 0, 0,
                        (int) baseWidth, (int) baseHeight, module.tintPanel.isValue() ? module.getResolvedBackgroundColor(client) : 0xFFFFFFFF);
            }
            HudPaint.drawBorder(context, module, 0, 0, baseWidth, baseHeight);
            module.renderItems(context, client, border + 1, PHAZE_INV_SLOT, module.drawCounts.isValue());
        } finally {
            context.getMatrices().popMatrix();
        }
    }
}
