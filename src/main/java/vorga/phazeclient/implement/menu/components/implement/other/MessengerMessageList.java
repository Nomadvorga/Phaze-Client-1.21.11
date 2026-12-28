package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.messenger.model.Attachment;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.Message;

import java.util.List;

import static vorga.phazeclient.implement.menu.components.implement.other.MessageTimeline.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerAttachments.AttachAction;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerAttachments.attachmentButton;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerAttachments.attachmentDetail;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.ADMIN_NAME_COLOR;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.CONFIG_ICON;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.DEATH_ICON;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.POINT_ICON;

/** Draws cached message rows and rejects clicks when the underlying timeline has changed. */
final class MessengerMessageList {
    private final MessengerNavigation nav;
    private final MessengerPainter paint;
    private final MessengerService service;
    private final MessengerAttachments attachments;

    MessengerMessageList(MessengerNavigation nav, MessengerPainter paint, MessengerAttachments attachments) {
        this.nav = nav;
        this.paint = paint;
        this.service = nav.service;
        this.attachments = attachments;
    }

    void renderGlobalMessages(DrawContext context, float contentX, float listTop,
                                      float contentW, float listBottom, int mouseX, int mouseY) {
        List<Message> list = service.getGlobalMessages();
        if (list.isEmpty()) {
            nav.timeline.reset();
            paint.drawEmptyState(context, Lang.t("messenger.empty_global"), contentX, listTop, contentW, listBottom);
            return;
        }
        renderMessageList(context, list, contentX, listTop, contentW, listBottom, mouseX, mouseY);
    }

    void renderConversationMessages(DrawContext context, String conversationId, boolean group,
                                            float contentX, float listTop, float contentW, float listBottom,
                                            int mouseX, int mouseY) {
        List<Message> list = service.getMessages(conversationId);
        if (list.isEmpty()) {
            nav.timeline.reset();
            paint.drawEmptyState(context, Lang.t(group ? "messenger.group_no_messages" : "messenger.empty_direct"),
                    contentX, listTop, contentW, listBottom);
            return;
        }
        renderMessageList(context, list, contentX, listTop, contentW, listBottom, mouseX, mouseY);
    }

    private void renderMessageList(DrawContext context, List<Message> list,
                                   float contentX, float listTop, float contentW, float listBottom,
                                   int mouseX, int mouseY) {
        float rowW = contentW - 6.0F;
        String key = nav.section() == Section.GLOBAL ? MessengerService.GLOBAL_CONVERSATION_ID : nav.openConversationId();
        nav.timeline.layout(key, list, mutedUsers(), rowW, hiddenMessageText(), listTop, listBottom);
        float rowY = nav.timeline.top();
        for (int i = 0; i < nav.timeline.size() && rowY <= listBottom; i++) {
            MessageTimeline.Row row = nav.timeline.row(i);
            if (rowY + row.height >= listTop) {
                renderMessage(context, row, contentX + 3.0F, rowY, rowW, mouseX, mouseY);
            }
            rowY += row.height;
        }
    }

    private List<Friend> mutedUsers() {
        return nav.section() == Section.GROUPS ? service.getBlocked() : List.of();
    }

    private String hiddenMessageText() {
        return nav.section() == Section.GROUPS ? Lang.t("messenger.hidden_message") : "";
    }

    private boolean isHiddenMessage(Message message) {
        return nav.section() == Section.GROUPS && service.isBlocked(message.senderId());
    }

    private void renderMessage(DrawContext context, MessageTimeline.Row view, float rowX,
                               float rowY, float rowW, int mouseX, int mouseY) {
        boolean hidden = view.hidden;
        Message message = view.message;
        float avatarHover = paint.animatedHover(view.avatarKey,
                inside(mouseX, mouseY, rowX, rowY + 1.0F, MESSAGE_AVATAR_SIZE, MESSAGE_AVATAR_SIZE));
        if (hidden) {
            paint.drawHead(context, paint.anonymousHead(), rowX, rowY + 1.0F, MESSAGE_AVATAR_SIZE);
        } else {
            paint.renderAvatar(context, rowX, rowY + 1.0F, MESSAGE_AVATAR_SIZE, message.senderId(), message.senderUsername());
        }
        if (avatarHover > 0.0F) {
            QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), rowX, rowY + 1.0F,
                            MESSAGE_AVATAR_SIZE, MESSAGE_AVATAR_SIZE)
                    .round(paint.avatarRadius(MESSAGE_AVATAR_SIZE))
                    .color(paint.applyGlobalAlpha(MenuStyle.withAlpha(0xFFFFFFFF, avatarHover * 0.08F))).build());
        }
        int senderColor = MessengerService.isAdmin(message.senderId()) ? ADMIN_NAME_COLOR
                : service.isSelf(message.senderId()) ? MenuStyle.CHIP_ACTIVE : MenuStyle.TEXT_PRIMARY;
        paint.drawMarqueeLabel(context, view.senderKey, message.senderUsername(), 6.2F,
                rowX + MESSAGE_TEXT_X, rowY + 1.0F, rowX + rowW - 30.0F,
                rowY, 10.0F, senderColor, true,
                inside(mouseX, mouseY, rowX + MESSAGE_TEXT_X, rowY, Math.max(1.0F, rowW - 52.0F), 10.0F));
        paint.drawText(context, view.time, rowX + rowW - 23.0F, rowY + 2.0F,
                5.0F, MenuStyle.TEXT_MUTED, false);
        if (view.card()) {
            renderAttachment(context, view, rowX + MESSAGE_TEXT_X, rowY + MESSAGE_TEXT_TOP,
                    rowW - MESSAGE_TEXT_X - MESSAGE_TEXT_RIGHT_INSET, mouseX, mouseY);
            return;
        }
        float lineY = rowY + MESSAGE_TEXT_TOP;
        int textColor = hidden ? MenuStyle.TEXT_MUTED : MenuStyle.TEXT_PRIMARY;
        for (String line : view.lines) {
            if (hidden) paint.drawText(context, line, rowX + MESSAGE_TEXT_X, lineY, MESSAGE_TEXT_SIZE, textColor, false);
            else paint.drawMentionText(context, line, rowX + MESSAGE_TEXT_X, lineY, MESSAGE_TEXT_SIZE, textColor);
            lineY += MESSAGE_LINE_STEP;
        }
    }

    void renderAttachment(DrawContext context, MessageTimeline.Row view, float cardX, float cardY,
                                  float cardW, int mouseX, int mouseY) {
        Message message = view.message;
        Attachment attachment = message.attachment();
        paint.drawChatCard(context, cardX, cardY, cardW, ATTACH_HEIGHT, 0.0F);
        Identifier icon = "config".equals(attachment.type()) ? CONFIG_ICON
                : "death".equals(attachment.type()) ? DEATH_ICON : POINT_ICON;
        float iconCenterX = cardX + 6.0F + ATTACH_ICON_SIZE / 2.0F + 1.0F;
        UiMsdfIconAtlas.renderIconInkFitted(context, icon, iconCenterX, cardY + ATTACH_HEIGHT / 2.0F,
                ATTACH_ICON_SIZE, ATTACH_ICON_SIZE, paint.applyGlobalAlpha(MenuStyle.TEXT_PRIMARY));
        AttachAction action = attachments.attachmentAction(message);
        float[] button = attachmentButton(view, action.label(), cardX, cardY, cardW);
        float textX = cardX + 6.0F + ATTACH_ICON_SIZE + 7.0F;
        float textW = Math.max(20.0F, button[0] - 6.0F - textX);
        String language = Lang.getActive();
        if (view.cardTextWidth != textW || !java.util.Objects.equals(view.cardLanguage, language)) {
            view.cardTitle = paint.textLayout.fitSingleLine(message.text(), textW, 5.6F, "...");
            view.cardDetail = paint.textLayout.fitSingleLine(attachmentDetail(attachment), textW, 4.8F, "...");
            view.cardTextWidth = textW;
            view.cardLanguage = language;
        }
        paint.drawText(context, view.cardTitle, textX, cardY + 5.0F, 5.6F, MenuStyle.TEXT_PRIMARY, true);
        paint.drawText(context, view.cardDetail, textX, cardY + 15.0F, 4.8F, MenuStyle.TEXT_MUTED, false);
        boolean hovered = action.enabled() && inside(mouseX, mouseY, button[0], button[1], button[2], button[3]);
        float hover = paint.animatedHover(view.attachmentKey, hovered);
        int fill = action.enabled() ? MenuStyle.mix(MenuStyle.CARD_INNER, MenuStyle.CHIP_ACTIVE, 0.35F)
                : MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER, 0.12F);
        paint.drawButtonSurface(context, button[0], button[1], button[2], button[3], fill, MenuStyle.BORDER, hover);
        paint.drawCentered(context, action.label(), button[0], button[1], button[2], button[3], 4.8F,
                action.enabled() ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED, true);
    }

    private Message messageAt(double mouseX, double mouseY, float contentX, float listTop,
                                               float contentW, float listBottom, boolean attachmentButton) {
        if (mouseY < listTop || mouseY > listBottom) return null;
        String key = nav.section() == Section.GLOBAL ? MessengerService.GLOBAL_CONVERSATION_ID : nav.openConversationId();
        float rowW = contentW - 6.0F;
        if (key == null || !nav.timeline.matches(key, service.getMessages(key), mutedUsers(), rowW, hiddenMessageText())) {
            // A stream event changed the list after drawing. Never apply a click to a different message.
            return null;
        }
        float rowY = nav.timeline.top();
        float rowX = contentX + 3.0F;
        for (int i = 0; i < nav.timeline.size() && rowY <= mouseY; i++) {
            MessageTimeline.Row row = nav.timeline.row(i);
            if (mouseY <= rowY + row.height) {
                if (attachmentButton && row.card()) {
                    AttachAction action = attachments.attachmentAction(row.message);
                    if (!action.enabled()) return null;
                    float[] button = attachmentButton(row, action.label(), rowX + MESSAGE_TEXT_X, rowY + MESSAGE_TEXT_TOP,
                            rowW - MESSAGE_TEXT_X - MESSAGE_TEXT_RIGHT_INSET);
                    if (inside(mouseX, mouseY, button[0], button[1], button[2], button[3])) return row.message;
                } else if (!attachmentButton && inside(mouseX, mouseY, rowX, rowY + 1.0F, MESSAGE_AVATAR_SIZE, MESSAGE_AVATAR_SIZE)) {
                    return row.message;
                }
                return null;
            }
            rowY += row.height;
        }
        return null;
    }

    boolean click(double mouseX, double mouseY, float contentX, float listTop, float contentW, float listBottom) {
        Message card = messageAt(mouseX, mouseY, contentX, listTop, contentW, listBottom, true);
        if (card != null) {
            attachments.runAttachment(card);
            return true;
        }
        Message message = messageAt(mouseX, mouseY, contentX, listTop, contentW, listBottom, false);
        if (message != null) {
            if (!isHiddenMessage(message)) nav.selection.selectProfile(message.senderId(), message.senderUsername());
            return true;
        }
        return false;
    }
}
