package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.FriendRequest;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupInvite;

import java.util.List;
import java.util.Locale;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.ActionMessage;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.ERROR_COLOR;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.ACCEPT_ICON;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.DECLINE_ICON;

/** Conversation, group, request and blocked-user lists, including their tab and row actions. */
final class MessengerDirectory {
    private final MessengerNavigation nav;
    private final MessengerPainter paint;
    private final MessengerService service;
    private enum RequestTab { INCOMING, OUTGOING }
    private RequestTab requestTab = RequestTab.INCOMING;

    MessengerDirectory(MessengerNavigation nav, MessengerPainter paint) {
        this.nav = nav;
        this.paint = paint;
        this.service = nav.service;
    }

    boolean clickHeader(double mouseX, double mouseY, float contentX, float contentY, float contentW) {
        if (nav.section() == Section.GROUPS
                && inside(mouseX, mouseY, plusX(contentX, contentW), contentY, HEADER_CONTROL_HEIGHT, HEADER_CONTROL_HEIGHT)) {
            nav.openForm(Form.CREATE_GROUP);
            return true;
        }
        if (nav.section() == Section.REQUESTS) {
            float[][] tabs = requestTabRects(contentX, contentY, contentW);
            for (int index = 0; index < 2; index++) {
                if (inside(mouseX, mouseY, tabs[index][0], tabs[index][1], tabs[index][2], tabs[index][3])) {
                    requestTab = RequestTab.values()[index];
                    nav.list.offset = 0.0D;
                    return true;
                }
            }
        }
        return false;
    }

    boolean clickRows(double mouseX, double mouseY, float contentX, float listTop, float contentW, float listBottom) {
        return switch (nav.section()) {
            case GROUPS -> clickGroup(mouseX, mouseY, contentX, listTop, contentW, listBottom);
            case DIRECT -> clickDirect(mouseX, mouseY, contentX, listTop, contentW, listBottom);
            case REQUESTS -> clickRequest(mouseX, mouseY, contentX, listTop, contentW, listBottom);
            case BLOCKED -> clickBlocked(mouseX, mouseY, contentX, listTop, contentW, listBottom);
            case GLOBAL -> false;
        };
    }

    private boolean clickGroup(double mouseX, double mouseY, float contentX, float listTop,
                                 float contentW, float listBottom) {
        List<GroupInvite> invites = service.getGroupInvites();
        List<Group> groups = service.getGroups();
        int index = nav.list.index(mouseX, mouseY, contentX, listTop, contentW,
                DIRECT_CARD_HEIGHT, DIRECT_ROW_STEP, listBottom, invites.size() + groups.size());
        if (index >= 0) {
            float rowY = listTop - (float) nav.list.offset + index * DIRECT_ROW_STEP;
            if (index < invites.size()) {
                GroupInvite invite = invites.get(index);
                float buttonY = rowY + CARD_AVATAR_INSET;
                if (inside(mouseX, mouseY, requestAcceptX(contentX, contentW), buttonY, REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)) {
                    service.acceptGroupInvite(invite.id(), nav.actions.navigation.begin(nav::enterGroup));
                } else if (inside(mouseX, mouseY, requestDeclineX(contentX, contentW), buttonY, REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)) {
                    service.declineGroupInvite(invite.id(), null);
                } else {
                    nav.selection.selectProfile(invite.inviterId(), invite.inviterUsername());
                }
            } else {
                nav.openGroup(groups.get(index - invites.size()).id());
            }
            return true;
        }
        return false;
    }

    private boolean clickDirect(double mouseX, double mouseY, float contentX, float listTop,
                                 float contentW, float listBottom) {
        List<Conversation> currentConversations = service.getConversations();
        int index = nav.list.index(mouseX, mouseY, contentX, listTop, contentW,
                DIRECT_CARD_HEIGHT, DIRECT_ROW_STEP, listBottom, currentConversations.size());
        if (index >= 0) {
            Conversation conversation = currentConversations.get(index);
            nav.selectDirect(conversation);
            return true;
        }
        return false;
    }

    private boolean clickRequest(double mouseX, double mouseY, float contentX, float listTop,
                                 float contentW, float listBottom) {
        float fieldW = contentW - ADD_BUTTON_WIDTH - GAP;
        if (inside(mouseX, mouseY, contentX + fieldW + GAP, listTop, ADD_BUTTON_WIDTH, MessengerTextField.HEIGHT)) {
            nav.fields.addFriendByNick();
            return true;
        }
        float rowsTop = listTop + ADD_ROW_RESERVE;
        List<FriendRequest> rows = requestTab == RequestTab.INCOMING
                ? service.getRequests() : service.getOutgoingRequests();
        int index = nav.list.index(mouseX, mouseY, contentX, rowsTop, contentW,
                REQUEST_CARD_HEIGHT, REQUEST_ROW_STEP, listBottom, rows.size());
        if (index >= 0) {
            float buttonY = rowsTop - (float) nav.list.offset + index * REQUEST_ROW_STEP + CARD_AVATAR_INSET;
            FriendRequest request = rows.get(index);
            if (requestTab == RequestTab.INCOMING) {
                if (inside(mouseX, mouseY, requestAcceptX(contentX, contentW), buttonY,
                        REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)) {
                    service.acceptFriendRequest(request.id());
                } else if (inside(mouseX, mouseY, requestDeclineX(contentX, contentW), buttonY,
                        REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)) {
                    service.declineFriendRequest(request.id(), nav.actions.feedback.begin(nav.feedback::showActionResult));
                } else {
                    nav.selection.selectProfile(request.requesterId(), request.requesterUsername());
                }
            } else if (inside(mouseX, mouseY, requestDeclineX(contentX, contentW), buttonY,
                    REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)) {
                service.cancelFriendRequest(request.id(), nav.actions.feedback.begin(nav.feedback::showActionResult));
            } else {
                nav.selection.selectProfile(request.targetId(), request.targetUsername());
            }
            return true;
        }
        return false;
    }

    private boolean clickBlocked(double mouseX, double mouseY, float contentX, float listTop,
                                 float contentW, float listBottom) {
        List<Friend> currentBlocked = service.getBlocked();
        int index = nav.list.index(mouseX, mouseY, contentX, listTop, contentW,
                BLOCKED_ROW_HEIGHT, BLOCKED_ROW_STEP, listBottom, currentBlocked.size());
        if (index >= 0) {
            Friend blocked = currentBlocked.get(index);
            float unblockW = unblockWidth(Lang.t("messenger.unblock"));
            if (inside(mouseX, mouseY, unblockX(contentX, contentW, unblockW),
                    unblockY(listTop - (float) nav.list.offset + index * BLOCKED_ROW_STEP), unblockW, UNBLOCK_HEIGHT)) {
                service.unblockUser(blocked.id(), nav.actions.feedback.begin(nav.feedback::showActionResult));
            } else {
                nav.selection.selectProfile(blocked.id(), blocked.username());
            }
            return true;
        }
        return false;
    }

    void renderControls(DrawContext context, float contentX, float contentY, float contentW, int mouseX, int mouseY) {
        if (nav.section() == Section.GROUPS) {
            renderPlusButton(context, "groups:create", plusX(contentX, contentW), contentY, mouseX, mouseY);
        } else if (nav.section() == Section.REQUESTS) {
            renderRequestTabs(context, contentX, contentY, contentW, mouseX, mouseY);
        }
    }

    private static float plusX(float contentX, float contentW) {
        return contentX + contentW - HEADER_CONTROL_HEIGHT - HEADER_TEXT_INSET;
    }

    private void renderPlusButton(DrawContext context, String key, float buttonX, float buttonY, int mouseX, int mouseY) {
        float size = HEADER_CONTROL_HEIGHT;
        float hover = paint.animatedHover(key, inside(mouseX, mouseY, buttonX, buttonY, size, size));
        paint.drawButtonSurface(context, buttonX, buttonY, size, size,
                MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER, 0.12F), MenuStyle.BORDER, hover);
        int color = paint.applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, 0.55F + hover * 0.45F));
        UiMsdfIconAtlas.renderPlus(context, buttonX + size / 2, buttonY + size / 2, 7.0F, color);
    }

    private float[][] requestTabRects(float contentX, float contentY, float contentW) {
        String[] labels = requestTabLabels();
        float[][] rects = new float[2][];
        float right = contentX + contentW - HEADER_TEXT_INSET;
        for (int index = 1; index >= 0; index--) {
            float w = MsdfFonts.bold().getWidth(labels[index], 5.0F) + 14.0F;
            rects[index] = new float[]{right - w, contentY, w, HEADER_CONTROL_HEIGHT};
            right -= w + 4.0F;
        }
        return rects;
    }

    private String[] requestTabLabels() {
        int incoming = service.getRequests().size();
        int outgoing = service.getOutgoingRequests().size();
        return new String[]{
                Lang.t("messenger.incoming") + (incoming > 0 ? " " + incoming : ""),
                Lang.t("messenger.outgoing") + (outgoing > 0 ? " " + outgoing : "")
        };
    }

    private void renderRequestTabs(DrawContext context, float contentX, float contentY, float contentW,
                                   int mouseX, int mouseY) {
        float[][] rects = requestTabRects(contentX, contentY, contentW);
        String[] labels = requestTabLabels();
        for (int index = 0; index < 2; index++) {
            float[] r = rects[index];
            boolean active = requestTab.ordinal() == index;
            float hover = paint.animatedHover("requests:tab:" + index, inside(mouseX, mouseY, r[0], r[1], r[2], r[3]));
            int fill = active ? MenuStyle.mix(MenuStyle.PANEL_ROW_ACTIVE, MenuStyle.CHIP_ACTIVE, 0.42F)
                    : MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER, 0.12F);
            int border = active ? MenuStyle.mix(MenuStyle.BORDER_LIGHT, MenuStyle.CHIP_ACTIVE, 0.55F) : MenuStyle.BORDER;
            paint.drawButtonSurface(context, r[0], r[1], r[2], r[3], fill, border, hover);
            paint.drawCentered(context, labels[index], r[0], r[1], r[2], r[3], 5.0F,
                    active ? MenuStyle.TEXT_PRIMARY : MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, hover * 0.45F),
                    true);
        }
    }

    void renderSectionRows(DrawContext context, float contentX, float listTop, float contentW,
                                   float listBottom, int mouseX, int mouseY) {
        float viewport = listBottom - listTop;
        if (nav.section() == Section.GROUPS) {
            List<GroupInvite> invites = service.getGroupInvites();
            List<Group> groups = service.getGroups();
            int count = invites.size() + groups.size();
            float offset = nav.list.clamp(count, DIRECT_ROW_STEP, DIRECT_CARD_HEIGHT, viewport);
            for (int index = 0; index < count; index++) {
                float rowY = listTop - offset + index * DIRECT_ROW_STEP;
                if (rowY + DIRECT_CARD_HEIGHT < listTop || rowY > listBottom) continue;
                if (index < invites.size()) {
                    renderGroupInviteCard(context, invites.get(index), contentX, rowY, contentW, mouseX, mouseY);
                } else {
                    renderGroupCard(context, groups.get(index - invites.size()), contentX, rowY, contentW, mouseX, mouseY);
                }
            }
            if (count == 0) {
                paint.drawEmptyState(context, Lang.t("messenger.no_groups"), contentX, listTop, contentW, listBottom);
            }
        } else if (nav.section() == Section.DIRECT) {
            List<Conversation> conversations = service.getConversations();
            float offset = nav.list.clamp(conversations.size(), DIRECT_ROW_STEP, DIRECT_CARD_HEIGHT, viewport);
            for (int index = 0; index < conversations.size(); index++) {
                float rowY = listTop - offset + index * DIRECT_ROW_STEP;
                if (rowY + DIRECT_CARD_HEIGHT < listTop || rowY > listBottom) continue;
                renderConversationCard(context, conversations.get(index), contentX, rowY, contentW, mouseX, mouseY);
            }
            if (conversations.isEmpty()) {
                paint.drawEmptyState(context, Lang.t("messenger.no_conversations"), contentX, listTop, contentW, listBottom);
            }
        } else if (nav.section() == Section.REQUESTS) {
            renderAddFriendRow(context, contentX, listTop, contentW, mouseX, mouseY);
            float rowsTop = listTop + ADD_ROW_RESERVE;
            if (mouseY < rowsTop) mouseX = mouseY = INACTIVE_MOUSE;
            ScissorManager scissor = paint.pushViewportClip(context, contentX, rowsTop, contentW, listBottom);
            try {
                List<FriendRequest> rows = requestTab == RequestTab.INCOMING
                        ? service.getRequests() : service.getOutgoingRequests();
                float offset = nav.list.clamp(rows.size(), REQUEST_ROW_STEP, REQUEST_CARD_HEIGHT, listBottom - rowsTop);
                for (int index = 0; index < rows.size(); index++) {
                    float rowY = rowsTop - offset + index * REQUEST_ROW_STEP;
                    if (rowY + REQUEST_CARD_HEIGHT < rowsTop || rowY > listBottom) continue;
                    if (requestTab == RequestTab.INCOMING) {
                        renderFriendRequestCard(context, rows.get(index), contentX, rowY, contentW, mouseX, mouseY);
                    } else {
                        renderOutgoingRequestCard(context, rows.get(index), contentX, rowY, contentW, mouseX, mouseY);
                    }
                }
                if (rows.isEmpty()) {
                    paint.drawEmptyState(context, Lang.t(requestTab == RequestTab.INCOMING
                            ? "messenger.no_requests" : "messenger.no_outgoing"), contentX, rowsTop, contentW, listBottom);
                }
            } finally {
                paint.popViewportClip(scissor);
            }
        } else {
            List<Friend> blocked = service.getBlocked();
            float offset = nav.list.clamp(blocked.size(), BLOCKED_ROW_STEP, BLOCKED_ROW_HEIGHT, viewport);
            for (int index = 0; index < blocked.size(); index++) {
                float rowY = listTop - offset + index * BLOCKED_ROW_STEP;
                if (rowY + BLOCKED_ROW_HEIGHT < listTop || rowY > listBottom) continue;
                Friend user = blocked.get(index);
                renderSelectableUser(context, user.id(), user.username(), contentX, rowY, contentW, mouseX, mouseY);
            }
            if (blocked.isEmpty()) {
                paint.drawEmptyState(context, Lang.t("messenger.no_blocked"), contentX, listTop, contentW, listBottom);
            }
        }
    }

    private void renderAddFriendRow(DrawContext context, float contentX, float rowY, float contentW,
                                    int mouseX, int mouseY) {
        float fieldW = contentW - ADD_BUTTON_WIDTH - GAP;
        nav.fields.nickField.render(context.getMatrices(), contentX, rowY, fieldW, Lang.t("messenger.nick_placeholder"),
                paint.alpha());
        paint.renderPrimaryButton(context, "requests:add", Lang.t("messenger.add"), contentX + fieldW + GAP, rowY,
                ADD_BUTTON_WIDTH, MessengerTextField.HEIGHT, !nav.fields.nickField.value().isBlank() && !nav.actions.nick.pending(), mouseX, mouseY);
        ActionMessage message = nav.feedback.activeAction();
        if (message != null) {
            paint.drawText(context, paint.textLayout.fitSingleLine(message.text(), contentW - 4.0F, 4.8F, "..."), contentX + 2.0F,
                    rowY + MessengerTextField.HEIGHT + 3.0F, 4.8F, message.color(), false);
        }
    }

    private void renderConversationCard(DrawContext context, Conversation conversation,
                                        float rowX, float rowY, float rowW, int mouseX, int mouseY) {
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, DIRECT_CARD_HEIGHT);
        float hover = paint.animatedHover("conversation-card:" + conversation.id(), hovered);
        paint.drawChatCard(context, rowX, rowY, rowW, DIRECT_CARD_HEIGHT, hover);
        paint.renderAvatar(context, rowX + CARD_AVATAR_INSET, rowY + CARD_AVATAR_INSET, CARD_AVATAR_SIZE,
                conversation.participantId(), conversation.username());
        float textX = rowX + CARD_TEXT_INSET;
        float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
        float badgeW = renderUnread(context, conversation.unreadCount(), rowX + rowW - CARD_AVATAR_INSET - 2.0F,
                rowY + DIRECT_CARD_HEIGHT / 2.0F);
        float right = rowX + rowW - 7.0F - badgeW;
        paint.drawMarqueeLabel(context, "conversation-card:" + conversation.id(), conversation.username(), 6.0F,
                textX, nameY, right - 5.0F,
                rowY, DIRECT_CARD_HEIGHT, MenuStyle.TEXT_PRIMARY, true, hovered);
        String preview = conversation.lastText() == null || conversation.lastText().isBlank()
                ? Lang.t("messenger.message_placeholder") : conversation.lastText();
        paint.drawText(context, paint.textLayout.fitSingleLine(preview, Math.max(24.0F, right - textX), 5.2F, "..."),
                textX, nameY + CARD_TEXT_LINE_STEP, 5.2F, MenuStyle.TEXT_MUTED, false);
    }

    private void renderGroupCard(DrawContext context, Group group,
                                 float rowX, float rowY, float rowW, int mouseX, int mouseY) {
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, DIRECT_CARD_HEIGHT);
        float hover = paint.animatedHover("group-card:" + group.id(), hovered);
        paint.drawChatCard(context, rowX, rowY, rowW, DIRECT_CARD_HEIGHT, hover);
        paint.renderAvatarGrid(context, group.members(), rowX + CARD_AVATAR_INSET, rowY + CARD_AVATAR_INSET, CARD_AVATAR_SIZE);
        float textX = rowX + CARD_TEXT_INSET;
        float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
        float badgeW = renderUnread(context, group.unreadCount(), rowX + rowW - CARD_AVATAR_INSET - 2.0F,
                rowY + DIRECT_CARD_HEIGHT / 2.0F);
        float right = rowX + rowW - 7.0F - badgeW;
        paint.drawMarqueeLabel(context, "group-card:" + group.id(), group.name(), 6.0F,
                textX, nameY, right - 5.0F, rowY, DIRECT_CARD_HEIGHT, MenuStyle.TEXT_PRIMARY, true, hovered);
        String preview = group.lastText() == null || group.lastText().isBlank()
                ? Lang.t("messenger.group_no_messages")
                : (group.lastSender() == null ? "" : group.lastSender() + ": ") + group.lastText();
        paint.drawText(context, paint.textLayout.fitSingleLine(preview, Math.max(24.0F, right - textX), 5.2F, "..."),
                textX, nameY + CARD_TEXT_LINE_STEP, 5.2F, MenuStyle.TEXT_MUTED, false);
    }

    private void renderGroupInviteCard(DrawContext context, GroupInvite invite,
                                       float rowX, float rowY, float rowW, int mouseX, int mouseY) {
        float acceptX = requestAcceptX(rowX, rowW);
        float declineX = requestDeclineX(rowX, rowW);
        float buttonY = rowY + CARD_AVATAR_INSET;
        paint.drawChatCard(context, rowX, rowY, rowW, DIRECT_CARD_HEIGHT, 0.0F);
        paint.renderAvatar(context, rowX + CARD_AVATAR_INSET, rowY + CARD_AVATAR_INSET, CARD_AVATAR_SIZE,
                invite.inviterId(), invite.inviterUsername());
        float textX = rowX + CARD_TEXT_INSET;
        float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
        float right = acceptX - 5.0F;
        paint.drawMarqueeLabel(context, "group-invite:" + invite.id(), invite.groupName(), 6.0F,
                textX, nameY, right, rowY, DIRECT_CARD_HEIGHT, MenuStyle.TEXT_PRIMARY, true,
                inside(mouseX, mouseY, rowX, rowY, right - rowX, DIRECT_CARD_HEIGHT));
        paint.drawText(context, paint.textLayout.fitSingleLine(String.format(Locale.ROOT, Lang.t("messenger.invited_by"), invite.inviterUsername()),
                        Math.max(24.0F, right - textX), 5.2F, "..."),
                textX, nameY + CARD_TEXT_LINE_STEP, 5.2F, MenuStyle.TEXT_MUTED, false);
        renderRequestActionButton(context, "group-invite:accept:" + invite.id(), ACCEPT_ICON, acceptX, buttonY,
                mouseX, mouseY, MenuStyle.ACCENT_GREEN);
        renderRequestActionButton(context, "group-invite:decline:" + invite.id(), DECLINE_ICON, declineX, buttonY,
                mouseX, mouseY, ERROR_COLOR);
    }

    private void renderFriendRequestCard(DrawContext context, FriendRequest request,
                                          float rowX, float rowY, float rowW, int mouseX, int mouseY) {
        float acceptX = requestAcceptX(rowX, rowW);
        float declineX = requestDeclineX(rowX, rowW);
        float buttonY = rowY + CARD_AVATAR_INSET;
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, REQUEST_CARD_HEIGHT);
        boolean buttonHovered = inside(mouseX, mouseY, acceptX, buttonY, REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)
                || inside(mouseX, mouseY, declineX, buttonY, REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE);
        float hover = paint.animatedHover("request:" + request.id(), hovered && !buttonHovered);
        paint.drawChatCard(context, rowX, rowY, rowW, REQUEST_CARD_HEIGHT, hover);
        paint.renderAvatar(context, rowX + CARD_AVATAR_INSET, rowY + CARD_AVATAR_INSET, CARD_AVATAR_SIZE,
                request.requesterId(), request.requesterUsername());
        float textX = rowX + CARD_TEXT_INSET;
        float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
        float right = acceptX - 5.0F;
        paint.drawMarqueeLabel(context, "request:" + request.id(), request.requesterUsername(), 6.0F,
                textX, nameY, right,
                rowY, REQUEST_CARD_HEIGHT, MenuStyle.TEXT_PRIMARY, true, hovered && !buttonHovered);
        paint.drawText(context, paint.textLayout.fitSingleLine(Lang.t("messenger.request_incoming"), Math.max(24.0F, right - textX), 5.2F, "..."),
                textX, nameY + CARD_TEXT_LINE_STEP, 5.2F, MenuStyle.TEXT_MUTED, false);

        renderRequestActionButton(context, "request:accept:" + request.id(), ACCEPT_ICON, acceptX, buttonY,
                mouseX, mouseY, MenuStyle.ACCENT_GREEN);
        renderRequestActionButton(context, "request:decline:" + request.id(), DECLINE_ICON, declineX, buttonY,
                mouseX, mouseY, ERROR_COLOR);
    }

    private void renderOutgoingRequestCard(DrawContext context, FriendRequest request,
                                           float rowX, float rowY, float rowW, int mouseX, int mouseY) {
        float cancelX = requestDeclineX(rowX, rowW);
        float buttonY = rowY + CARD_AVATAR_INSET;
        boolean buttonHovered = inside(mouseX, mouseY, cancelX, buttonY, REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE);
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, REQUEST_CARD_HEIGHT) && !buttonHovered;
        float hover = paint.animatedHover("outgoing:" + request.id(), hovered);
        paint.drawChatCard(context, rowX, rowY, rowW, REQUEST_CARD_HEIGHT, hover);
        paint.renderAvatar(context, rowX + CARD_AVATAR_INSET, rowY + CARD_AVATAR_INSET, CARD_AVATAR_SIZE,
                request.targetId(), request.targetUsername());
        float textX = rowX + CARD_TEXT_INSET;
        float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
        float right = cancelX - 5.0F;
        paint.drawMarqueeLabel(context, "outgoing:" + request.id(), request.targetUsername(), 6.0F,
                textX, nameY, right, rowY, REQUEST_CARD_HEIGHT, MenuStyle.TEXT_PRIMARY, true, hovered);
        paint.drawText(context, paint.textLayout.fitSingleLine(Lang.t("messenger.request_outgoing"), Math.max(24.0F, right - textX), 5.2F, "..."),
                textX, nameY + CARD_TEXT_LINE_STEP, 5.2F, MenuStyle.TEXT_MUTED, false);
        renderRequestActionButton(context, "outgoing:cancel:" + request.id(), DECLINE_ICON, cancelX, buttonY,
                mouseX, mouseY, ERROR_COLOR);
    }

    private static float requestDeclineX(float rowX, float rowW) {
        return rowX + rowW - CARD_AVATAR_INSET - REQUEST_BUTTON_SIZE;
    }

    private static float requestAcceptX(float rowX, float rowW) {
        return requestDeclineX(rowX, rowW) - REQUEST_BUTTON_GAP - REQUEST_BUTTON_SIZE;
    }

    private void renderSelectableUser(DrawContext context, String id, String username, float rowX,
                                      float rowY, float rowW, int mouseX, int mouseY) {
        boolean selected = nav.selection.selected(id);
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, BLOCKED_ROW_HEIGHT);
        float hover = paint.animatedHover("user:" + id, hovered);
        paint.drawButtonSurface(context, rowX, rowY, rowW, BLOCKED_ROW_HEIGHT,
                selected ? MenuStyle.PANEL_ROW_ACTIVE : MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER,
                        0.10F), selected ? MenuStyle.CHIP_ACTIVE : MenuStyle.BORDER, hover);
        paint.renderAvatar(context, rowX + 5.0F, rowY + 5.0F, 15.0F, id, username);
        String unblock = Lang.t("messenger.unblock");
        float unblockW = unblockWidth(unblock);
        float unblockX = unblockX(rowX, rowW, unblockW);
        float unblockY = unblockY(rowY);
        paint.drawMarqueeLabel(context, "user:" + id, username, 5.8F, rowX + 26.0F, rowY + 5.0F,
                unblockX - 6.0F, rowY + 2.0F,
                19.0F, MenuStyle.TEXT_PRIMARY, false, hovered);
        float unblockHover = paint.animatedHover("unblock:" + id,
                inside(mouseX, mouseY, unblockX, unblockY, unblockW, UNBLOCK_HEIGHT));
        paint.drawButtonSurface(context, unblockX, unblockY, unblockW, UNBLOCK_HEIGHT,
                MenuStyle.CARD_INNER, MenuStyle.BORDER, unblockHover);
        paint.drawCentered(context, unblock, unblockX, unblockY, unblockW, UNBLOCK_HEIGHT, UNBLOCK_TEXT_SIZE,
                MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, unblockHover * 0.45F), true);
    }

    private static float unblockWidth(String label) {
        return Math.max(UNBLOCK_MIN_WIDTH, MsdfFonts.bold().getWidth(label, UNBLOCK_TEXT_SIZE) + UNBLOCK_TEXT_PAD * 2.0F);
    }

    private static float unblockX(float rowX, float rowW, float unblockW) {
        return rowX + rowW - UNBLOCK_RIGHT_INSET - unblockW;
    }

    private static float unblockY(float rowY) {
        return rowY + (BLOCKED_ROW_HEIGHT - UNBLOCK_HEIGHT) / 2.0F;
    }

    private float renderUnread(DrawContext context, int count, float right, float centerY) {
        if (count <= 0) return 0.0F;
        String text = count > 99 ? "99+" : String.valueOf(count);
        float w = Math.max(UNREAD_HEIGHT, MsdfFonts.bold().getWidth(text, 4.6F) + 6.0F);
        float pillX = right - w;
        float pillY = centerY - UNREAD_HEIGHT / 2.0F;
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), pillX, pillY, w, UNREAD_HEIGHT)
                .round(UNREAD_HEIGHT / 2.0F).color(paint.applyGlobalAlpha(MenuStyle.CHIP_ACTIVE)).build());
        MsdfFont font = MsdfFonts.bold();
        float textX = pillX + w / 2.0F - (font.getInkLeft(text, 4.6F) + font.getInkRight(text, 4.6F)) / 2.0F;
        float textY = MenuStyle.centerMsdfTextY(4.6F, pillY, UNREAD_HEIGHT, UNREAD_DIGIT_LIFT);
        paint.drawText(context, text, textX, textY, 4.6F, 0xFFFFFFFF, true);
        return w;
    }

    private void renderRequestActionButton(DrawContext context, String key, Identifier icon, float buttonX, float buttonY,
                                           int mouseX, int mouseY, int accent) {
        float hover = paint.animatedHover(key,
                inside(mouseX, mouseY, buttonX, buttonY, REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE));
        int fill = MenuStyle.mix(MenuStyle.CARD_INNER, accent, 0.20F + hover * 0.18F);
        int border = MenuStyle.mix(MenuStyle.BORDER, accent, 0.45F + hover * 0.30F);
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), buttonX, buttonY,
                        REQUEST_BUTTON_SIZE, REQUEST_BUTTON_SIZE)
                .round(paint.avatarRadius(REQUEST_BUTTON_SIZE)).thickness(1.2F)
                .outlineColor(paint.applyGlobalAlpha(border)).color(paint.applyGlobalAlpha(fill)).build());
        int iconColor = MenuStyle.mix(MenuStyle.mix(accent, 0xFFFFFFFF, 0.35F), 0xFFFFFFFF, hover * 0.45F);
        UiMsdfIconAtlas.renderIconInkFitted(context, icon,
                buttonX + REQUEST_BUTTON_SIZE / 2.0F, buttonY + REQUEST_BUTTON_SIZE / 2.0F,
                REQUEST_ICON_SIZE, REQUEST_ICON_SIZE, paint.applyGlobalAlpha(iconColor));
    }
}
