package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.messenger.model.Conversation;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.menu.components.implement.other.MessengerAttachments.ATTACH_MENU_ROW;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerAttachments.attachLabels;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerAttachments.attachMenuRect;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.ActionMessage;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.ERROR_COLOR;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.NOTICE_COLOR;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.inputErrorFor;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.isModerationStatus;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.CONFIG_ICON;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.DEATH_ICON;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.MENTION_COLOR;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.POINT_ICON;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.mentionAdvance;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.renderedTextWidth;

/** Message editing, selection, sending, attachments and mention suggestions. */
final class MessengerComposerPanel {
    private final MessengerNavigation nav;
    private final MessengerPainter paint;
    private final MessengerService service;
    private final MessengerAttachments attachments;
    private final MessengerMentions mentions;
    private final MessengerFields fields;
    private final MessengerInput input;
    private final Runnable clickSound;
    private final BooleanSupplier shiftDown;
    private static final float MENTION_ROW = 14.0F;
    private static final float MENTION_MENU_WIDTH = 120.0F;

    MessengerComposerPanel(MessengerNavigation nav, MessengerPainter paint, MessengerAttachments attachments,
                           Runnable clickSound, BooleanSupplier shiftDown, Supplier<String> paste, Consumer<String> copy) {
        this.nav = nav;
        this.paint = paint;
        this.service = nav.service;
        this.attachments = attachments;
        this.fields = nav.fields;
        this.clickSound = clickSound;
        this.shiftDown = shiftDown;
        mentions = new MessengerMentions(nav.selection::collectMentions, service::isSelf);
        input = new MessengerInput(nav.fields.composer, mentions, this::submit, paste, copy);
    }

    void close() {
        mentions.reset();
        nav.fields.attachOpen = false;
        nav.fields.draggingSelection = false;
    }

    void renderOverlay(DrawContext context, float contentX, float inputY, int mouseX, int mouseY) {
        if (fields.attachOpen && nav.conversationOpen()) {
            renderAttachMenu(context, contentX, inputY, mouseX, mouseY);
        } else if (updateMentions()) {
            renderMentionMenu(context, contentX, inputY, mouseX, mouseY);
        }
    }

    boolean clickOverlay(double mouseX, double mouseY, float contentX, float inputY) {
        if (!fields.attachOpen && clickMentionMenu(mouseX, mouseY, contentX, inputY)) return true;
        if (fields.attachOpen) {
            if (nav.conversationOpen() && clickAttachMenu(mouseX, mouseY, contentX, inputY)) return true;
            fields.attachOpen = false;
            if (inside(mouseX, mouseY, contentX, inputY, INPUT_HEIGHT, INPUT_HEIGHT)) return true;
        }
        return false;
    }

    boolean click(double mouseX, double mouseY, float contentX, float inputY, float contentW,
                  boolean conversationOpen, boolean hasInput) {
        float inputX = inputBoxX(contentX);
        float inputW = inputBoxWidth(contentX, contentW);
        if (hasInput && inside(mouseX, mouseY, contentX + contentW - SEND_WIDTH, inputY, SEND_WIDTH, INPUT_HEIGHT)) {
            submit();
            return true;
        }
        if (conversationOpen && inside(mouseX, mouseY, contentX, inputY, INPUT_HEIGHT, INPUT_HEIGHT)) {
            fields.attachOpen = !fields.attachOpen;
            return true;
        }
        if (hasInput && inside(mouseX, mouseY, inputX, inputY, inputW, INPUT_HEIGHT)) {
            fields.inputFocused = true;
            int clicked = cursorFromMouse(mouseX, inputX, inputW);
            fields.composer.moveTo(clicked, shiftDown.getAsBoolean());
            fields.draggingSelection = true;
            return true;
        }
        fields.inputFocused = false;
        return false;
    }

    boolean drag(double mouseX, float contentX, float contentW) {
        if (!fields.draggingSelection) return false;
        fields.composer.moveTo(cursorFromMouse(mouseX, inputBoxX(contentX), inputBoxWidth(contentX, contentW)), true);
        return true;
    }

    boolean keyPressed(int keyCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (fields.attachOpen) {
                fields.attachOpen = false;
                return true;
            }
            if (updateMentions()) {
                mentions.dismiss();
                return true;
            }
            return fields.keyPressed(keyCode, modifiers, nav.forms);
        }
        if (fields.keyPressed(keyCode, modifiers, nav.forms)) return true;
        if (!fields.inputFocused || !nav.canEditInput()) return false;
        updateMentions();
        return input.keyPressed(keyCode, modifiers);
    }

    boolean charTyped(int chr) {
        if (fields.charTyped(chr, nav.forms)) return true;
        return fields.inputFocused && nav.canEditInput() && input.charTyped(chr);
    }

    private void submit() {
        if (!nav.canEditInput() || !fields.composer.canSend(System.currentTimeMillis())) return;
        if (!canContactRecipient()) return;
        String conversationId = nav.openConversationId();
        if (nav.conversationOpen() && conversationId != null) {
            service.send(conversationId, fields.composer.text(), fields.composer.beginSend());
        } else if (nav.section() == Section.GLOBAL) {
            service.sendGlobal(fields.composer.text(), fields.composer.beginSend());
        }
    }

    private boolean canContactRecipient() {
        Conversation direct = nav.section() == Section.DIRECT ? nav.selection.direct() : null;
        if (direct != null && service.isBlockedBy(direct.participantId())) {
            service.reportBlocked(MessengerService.BLOCKED_BY_RECIPIENT);
            return false;
        }
        if (direct != null && service.isBlocked(direct.participantId())) {
            service.reportBlocked(MessengerService.RECIPIENT_BLOCKED);
            return false;
        }
        return true;
    }

    private int cursorFromMouse(double mouseX, float inputX, float inputW) {
        MessengerTextLayout.Range range = paint.textLayout.visible(fields.composer.text(), fields.composer.cursor(),
                inputW - 14.0F, INPUT_TEXT_SIZE, MsdfFonts.medium());
        return paint.textLayout.nearest(range, (float) mouseX - inputX - 7.0F, INPUT_TEXT_SIZE);
    }

    float inputErrorReserve() {
        return nav.feedback.activeInputNotice() != null || inputError() != null ? INPUT_ERROR_RESERVE : 0.0F;
    }

    private String inputError() {
        return inputErrorFor(service.getStatus(), service.getStatusChangedAt(), System.currentTimeMillis());
    }

    private float inputBoxX(float contentX) {
        return contentX + (nav.conversationOpen() ? INPUT_HEIGHT + GAP : 0.0F);
    }

    private float inputBoxWidth(float contentX, float contentW) {
        return contentX + contentW - SEND_WIDTH - GAP - inputBoxX(contentX);
    }

    void renderInput(DrawContext context, float contentX, float inputY, float contentW, int mouseX, int mouseY) {
        String input = fields.composer.text();
        int cursor = fields.composer.cursor();
        float inputX = inputBoxX(contentX);
        float boxW = inputBoxWidth(contentX, contentW);
        if (nav.conversationOpen()) {
            float hover = paint.animatedHover("input:attach", inside(mouseX, mouseY, contentX, inputY, INPUT_HEIGHT, INPUT_HEIGHT));
            int fill = fields.attachOpen ? MenuStyle.mix(MenuStyle.PANEL_ROW_ACTIVE, MenuStyle.CHIP_ACTIVE, 0.42F) : MenuStyle.CARD_INNER;
            paint.drawButtonSurface(context, contentX, inputY, INPUT_HEIGHT, INPUT_HEIGHT, fill, MenuStyle.BORDER, hover);
            float arm = 7.0F;
            float stroke = 1.2F;
            float cx = contentX + INPUT_HEIGHT / 2.0F;
            float cy = inputY + INPUT_HEIGHT / 2.0F;
            int color = paint.applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY,
                    fields.attachOpen ? 1.0F : 0.55F + hover * 0.45F));
            QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), cx - arm / 2.0F, cy - stroke / 2.0F, arm, stroke)
                    .round(stroke / 2.0F).color(color).build());
            QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), cx - stroke / 2.0F, cy - arm / 2.0F, stroke, arm)
                    .round(stroke / 2.0F).color(color).build());
        }
        paint.drawSurface(context, inputX, inputY, boxW, INPUT_HEIGHT, MenuStyle.CARD_INNER, MenuStyle.BORDER);
        String value = input.isEmpty()
                ? Lang.t(nav.conversationOpen() ? "messenger.message_placeholder" : "messenger.input")
                : input;
        float textX = inputX + 7.0F;
        float textOrigin = textX + 0.75F;
        float textY = MenuStyle.centerMsdfTextY(INPUT_TEXT_SIZE, inputY, INPUT_HEIGHT);
        float lineHeight = INPUT_TEXT_SIZE + 2.0F;
        float lineY = inputY + (INPUT_HEIGHT - lineHeight) / 2.0F;
        if (input.isEmpty() && !fields.inputFocused) {
            paint.drawText(context, value, textOrigin, textY, INPUT_TEXT_SIZE, MenuStyle.TEXT_MUTED, false);
        } else {
            float available = boxW - 14.0F;
            MessengerTextLayout.Range range = paint.textLayout.visible(input, cursor, available, INPUT_TEXT_SIZE, MsdfFonts.medium());
            int visibleStart = range.start();
            int visibleEnd = range.end();
            String visible = range.text();
            float startX = textX;
            if (fields.composer.hasSelection()) {
                int start = Math.max(visibleStart, fields.composer.selectionStart());
                int end = Math.min(visibleEnd, fields.composer.selectionEnd());
                if (start < end) {
                    float sx = startX + renderedTextWidth(input.substring(visibleStart, start), INPUT_TEXT_SIZE);
                    float sw = renderedTextWidth(input.substring(start, end), INPUT_TEXT_SIZE);
                    QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), sx, lineY, sw, lineHeight)
                            .color(paint.applyGlobalAlpha(MenuStyle.mix(MenuStyle.CHIP_ACTIVE, MenuStyle.TEXT_PRIMARY, 0.35F))).build());
                }
            }
            paint.drawMentionText(context, visible, textOrigin, textY, INPUT_TEXT_SIZE, MenuStyle.TEXT_PRIMARY);
            if (fields.inputFocused) vorga.phazeclient.api.system.animation.FrameRepaint.blink(500L);
            if (fields.inputFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) {
                int caret = Math.max(visibleStart, Math.min(cursor, visibleEnd));
                float caretX = startX + renderedTextWidth(input.substring(visibleStart, caret), INPUT_TEXT_SIZE);
                QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), caretX, lineY, 0.7F, lineHeight)
                        .color(paint.applyGlobalAlpha(MenuStyle.TEXT_PRIMARY)).build());
            }
        }
        ActionMessage notice = nav.feedback.activeInputNotice();
        String error = notice != null ? notice.text() : inputError();
        if (error != null) {
            int color = notice != null ? notice.color()
                    : isModerationStatus(service.getStatus()) ? NOTICE_COLOR : ERROR_COLOR;
            String line = paint.textLayout.fitSingleLine(error, contentW - 4.0F, 4.8F, "...");
            float lineW = MsdfFonts.medium().getWidth(line, 4.8F);
            paint.drawText(context, line, contentX + (contentW - lineW) / 2.0F, inputY - 8.0F, 4.8F, color, false);
        }
        float sendX = contentX + contentW - SEND_WIDTH;
        long now = System.currentTimeMillis();
        long remaining = fields.composer.remaining(now);
        boolean enabled = fields.composer.canSend(now);
        float hover = paint.animatedHover("input:send", enabled && inside(mouseX, mouseY, sendX, inputY, SEND_WIDTH, INPUT_HEIGHT));
        paint.drawButtonSurface(context, sendX, inputY, SEND_WIDTH, INPUT_HEIGHT,
                enabled ? MenuStyle.CHIP_ACTIVE : MenuStyle.PANEL_ROW, MenuStyle.BORDER_LIGHT, hover);
        paint.drawCentered(context, remaining > 0L ? String.format("%.1f", remaining / 1000.0D) : (fields.composer.pending() ? "..." : Lang.t("messenger.send")), sendX, inputY, SEND_WIDTH, INPUT_HEIGHT,
                5.8F, enabled ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED, true);
    }

    private boolean updateMentions() {
        String chatId = null;
        if (paint.isOpen() && fields.inputFocused && !fields.attachOpen && !nav.forms.active()) {
            chatId = nav.section() == Section.GLOBAL ? MessengerService.GLOBAL_CONVERSATION_ID : nav.openConversationId();
        }
        return mentions.update(fields.composer, chatId);
    }

    private float[] mentionMenuRect(float contentX, float inputY) {
        float h = mentions.size() * MENTION_ROW + 4.0F;
        return new float[]{inputBoxX(contentX), inputY - 4.0F - h, MENTION_MENU_WIDTH, h};
    }

    private void renderMentionMenu(DrawContext context, float contentX, float inputY, int mouseX, int mouseY) {
        float[] menu = mentionMenuRect(contentX, inputY);
        float innerAlpha = ((MenuStyle.CARD_INNER >>> 24) & 0xFF) / 255.0F;
        int solid = 0xFF000000 | (MenuStyle.mix(MenuStyle.PANEL_BG, MenuStyle.CARD_INNER, innerAlpha) & 0x00FFFFFF);
        paint.drawSurface(context, menu[0], menu[1], menu[2], menu[3], solid, MenuStyle.BORDER_LIGHT);
        for (int index = 0; index < mentions.size(); index++) {
            MessengerMentions.Candidate candidate = mentions.get(index);
            float rowX = menu[0] + 2.0F;
            float rowY = menu[1] + 2.0F + index * MENTION_ROW;
            float rowW = menu[2] - 4.0F;
            boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, MENTION_ROW);
            if (hovered) mentions.select(index);
            float selected = paint.animatedState("mention:" + index, index == mentions.index());
            paint.animatedHover("mention-hover:" + index, hovered);
            if (selected > 0.0F) paint.drawChatCard(context, rowX, rowY, rowW, MENTION_ROW, selected, selected);
            paint.renderAvatar(context, rowX + 3.0F, rowY + (MENTION_ROW - 9.0F) / 2.0F, 9.0F, candidate.id(), candidate.username());
            float textY = MenuStyle.centerMsdfTextY(5.6F, rowY, MENTION_ROW);
            paint.drawText(context, "@", rowX + 16.0F, textY, 5.6F, MENTION_COLOR, true);
            String name = paint.textLayout.fitSingleLine(candidate.username(), rowW - 26.0F, 5.6F, "...");
            paint.drawText(context, name, rowX + 16.0F + mentionAdvance("@", 5.6F, true), textY, 5.6F,
                    service.isUserOnline(candidate.id()) ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED, true);
        }
    }

    private boolean clickMentionMenu(double mouseX, double mouseY, float contentX, float inputY) {
        if (!updateMentions()) return false;
        float[] menu = mentionMenuRect(contentX, inputY);
        if (!inside(mouseX, mouseY, menu[0], menu[1], menu[2], menu[3])) return false;
        int index = (int) Math.floor((mouseY - menu[1] - 2.0F) / MENTION_ROW);
        if (index >= 0 && index < mentions.size()) {
            clickSound.run();
            mentions.apply(fields.composer, index);
        }
        return true;
    }

    private void renderAttachMenu(DrawContext context, float contentX, float inputY, int mouseX, int mouseY) {
        float[] menu = attachMenuRect(contentX, inputY);
        float innerAlpha = ((MenuStyle.CARD_INNER >>> 24) & 0xFF) / 255.0F;
        int solid = 0xFF000000 | (MenuStyle.mix(MenuStyle.PANEL_BG, MenuStyle.CARD_INNER, innerAlpha) & 0x00FFFFFF);
        paint.drawSurface(context, menu[0], menu[1], menu[2], menu[3], solid, MenuStyle.BORDER_LIGHT);
        String[] labels = attachLabels();
        boolean[] enabled = attachments.enabled();
        Identifier[] icons = {POINT_ICON, DEATH_ICON, CONFIG_ICON};
        for (int index = 0; index < 3; index++) {
            float rowY = menu[1] + 2.0F + index * ATTACH_MENU_ROW;
            float rowX = menu[0] + 2.0F;
            float rowW = menu[2] - 4.0F;
            float hover = paint.animatedHover("attach:" + index, enabled[index] && inside(mouseX, mouseY, rowX, rowY, rowW, ATTACH_MENU_ROW));
            if (hover > 0.0F) paint.drawChatCard(context, rowX, rowY, rowW, ATTACH_MENU_ROW, hover, hover);
            int color = enabled[index] ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED;
            UiMsdfIconAtlas.renderIconInkFitted(context, icons[index], rowX + 9.0F, rowY + ATTACH_MENU_ROW / 2.0F,
                    7.5F, 7.5F, paint.applyGlobalAlpha(color));
            paint.drawText(context, labels[index], rowX + 18.0F, MenuStyle.centerMsdfTextY(5.4F, rowY, ATTACH_MENU_ROW),
                    5.4F, color, false);
        }
    }

    private boolean clickAttachMenu(double mouseX, double mouseY, float contentX, float inputY) {
        int index = MessengerAttachments.itemAt(mouseX, mouseY, contentX, inputY);
        if (index == MessengerAttachments.OUTSIDE) return false;
        if (index < 0 || !attachments.enabled()[index]) return true;
        fields.attachOpen = false;
        String conversationId = nav.openConversationId();
        if (conversationId != null && canContactRecipient()) attachments.send(index, conversationId);
        return true;
    }
}
