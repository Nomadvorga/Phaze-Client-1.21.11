package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerDetails.DetailButton;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerDetails.Style;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupMember;

import java.util.List;
import java.util.Map;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.ActionMessage;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.ADMIN_NAME_COLOR;

/** Renders the selected profile or group and dispatches actions against the same panel bounds. */
final class MessengerDetailsPanel {
    private final MessengerNavigation nav;
    private final MessengerPainter paint;
    private final MessengerService service;
    private final MessengerDetails details;
    private final Map<String, String> memberKeys = MessengerPainter.boundedCache(256);
    private static final float ACTION_MESSAGE_SIZE = 5.2F;

    MessengerDetailsPanel(MessengerNavigation nav, MessengerPainter paint) {
        this.nav = nav;
        this.paint = paint;
        this.service = nav.service;
        details = new MessengerDetails(service, nav.actions, nav.feedback, nav::openDirect,
                nav.selection::clearProfile, nav::openForm);
    }

    void renderDetails(DrawContext context, float panelX, float panelY, float panelW,
                               float panelH, int mouseX, int mouseY) {
        Group group = nav.panelGroup();
        if (group != null) {
            renderGroupPanel(context, group, panelX, panelY, panelW, panelH, mouseX, mouseY);
            return;
        }
        Friend selected = nav.selection.profile();
        if (selected == null) {
            paint.drawCentered(context, Lang.t("messenger.no_selected"), panelX, panelY + panelH / 2.0F - 8.0F,
                    panelW, 16.0F, 5.8F, MenuStyle.TEXT_MUTED, false);
            return;
        }
        if (nav.section() == Section.GROUPS && nav.selection.group() != null) {
            float backHover = paint.animatedHover("details:back", inside(mouseX, mouseY, panelX, panelY, GEAR_SIZE, GEAR_SIZE));
            if (backHover > 0.0F) paint.drawChatCard(context, panelX, panelY, GEAR_SIZE, GEAR_SIZE, backHover, backHover);
            UiMsdfIconAtlas.renderBackArrow(context, panelX + GEAR_SIZE / 2.0F, panelY + GEAR_SIZE / 2.0F, 7.5F,
                    paint.applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, 0.55F + backHover * 0.45F)));
        }
        paint.renderAvatar(context, panelX + (panelW - 34.0F) / 2.0F, panelY + 10.0F,
                34.0F, selected.id(), selected.username());
        paint.drawCentered(context, clip(selected.username(), 16), panelX, panelY + 49.0F,
                panelW, 12.0F, 6.4F, MenuStyle.TEXT_PRIMARY, true);
        paint.drawCenteredStatus(context, panelX, panelY + 61.0F, panelW, selected.id());
        renderNote(context, selected, panelX, panelY + 70.0F, panelW, mouseX, mouseY);

        float buttonY = detailButtonsTop(panelY);
        List<DetailButton> buttons = detailButtons(selected);
        float limit = panelY + panelH;
        int shown = 0;
        for (DetailButton button : buttons) {
            float rowY = buttonY + shown * DETAIL_BUTTON_STEP;
            if (rowY + DETAIL_BUTTON_HEIGHT > limit) break;
            renderActionButton(context, button.key(), button.label(), panelX, rowY, panelW, mouseX, mouseY,
                    button.style() == Style.ACTIVE, button.style() == Style.DESTRUCTIVE);
            shown++;
        }
        ActionMessage message = nav.feedback.activeAction();
        float messageY = buttonY + shown * DETAIL_BUTTON_STEP + 1.0F;
        if (message != null) {
            List<String> lines = paint.splitToWidth(message.text(), panelW, ACTION_MESSAGE_SIZE);
            float lineH = ACTION_MESSAGE_SIZE + 2.5F;
            for (int index = 0; index < lines.size(); index++) {
                if (messageY + (index + 1) * lineH > limit) break;
                paint.drawCentered(context, lines.get(index), panelX, messageY + index * lineH, panelW, lineH,
                        ACTION_MESSAGE_SIZE, message.color(), false);
            }
        }
    }

    private static float detailButtonsTop(float panelY) {
        return panelY + 70.0F + MessengerTextField.HEIGHT + 4.0F;
    }

    private void renderNote(DrawContext context, Friend selected, float panelX, float noteY, float panelW,
                            int mouseX, int mouseY) {
        if (service.isSelf(selected.id())) return;
        if (nav.fields.editingNote()) {
            nav.fields.noteField.render(context.getMatrices(), panelX, noteY, panelW, Lang.t("messenger.note_placeholder"),
                    paint.alpha());
            return;
        }
        String note = nav.fields.note(selected.id());
        boolean hovered = inside(mouseX, mouseY, panelX, noteY, panelW, MessengerTextField.HEIGHT);
        float hover = paint.animatedHover("details:note", hovered);
        if (hover > 0.0F) paint.drawChatCard(context, panelX, noteY, panelW, MessengerTextField.HEIGHT, hover, hover);
        String text = note.isEmpty() ? Lang.t("messenger.note_add") : note;
        paint.drawCentered(context, paint.textLayout.fitSingleLine(text, panelW - 8.0F, 4.8F, "..."), panelX, noteY, panelW,
                MessengerTextField.HEIGHT, 4.8F,
                note.isEmpty() ? MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, hover * 0.45F)
                        : MenuStyle.mix(MenuStyle.TEXT_PRIMARY, MenuStyle.TEXT_MUTED, 0.25F), false);
    }

    private List<DetailButton> detailButtons(Friend selected) {
        return details.profile(selected.id(), nav.selection.isFriendSelected(selected.id()),
                nav.section() == Section.GROUPS ? nav.selection.group() : null, service.getCurrentUser());
    }

    private static float groupButtonsTop(float panelY, float panelH, int buttons) {
        return panelY + panelH - buttons * DETAIL_BUTTON_STEP + (DETAIL_BUTTON_STEP - DETAIL_BUTTON_HEIGHT);
    }

    static float groupMembersBottom(float listTop, float buttonsTop) {
        float available = Math.max(0.0F, buttonsTop - 6.0F - listTop);
        if (available < MEMBER_ROW) return listTop + available;
        float steps = (float) Math.floor((available - MEMBER_ROW) / MEMBER_STEP);
        return listTop + steps * MEMBER_STEP + MEMBER_ROW;
    }

    private void renderGroupPanel(DrawContext context, Group group, float panelX, float panelY,
                                  float panelW, float panelH, int mouseX, int mouseY) {
        paint.drawText(context, Lang.t("messenger.members") + " · " + group.members().size(), panelX + 2.0F, panelY + 2.0F,
                5.6F, MenuStyle.TEXT_PRIMARY, true);
        List<DetailButton> buttons = details.group(group, service.getCurrentUser());
        float buttonsTop = groupButtonsTop(panelY, panelH, buttons.size());
        float listTop = panelY + 14.0F;
        float listBottom = groupMembersBottom(listTop, buttonsTop);
        nav.members.clamp(group.members().size(), MEMBER_STEP, MEMBER_ROW, listBottom - listTop);
        ScissorManager scissor = paint.pushViewportClip(context, panelX, listTop, panelW, listBottom);
        try {
            if (!overViewport(mouseX, mouseY, panelX, listTop, panelW, listBottom - listTop)) mouseX = mouseY = INACTIVE_MOUSE;
            for (int index = 0; index < group.members().size(); index++) {
                float rowY = listTop - (float) nav.members.offset + index * MEMBER_STEP;
                if (rowY + MEMBER_ROW < listTop || rowY > listBottom) continue;
                GroupMember member = group.members().get(index);
                boolean hovered = mouseY >= listTop && mouseY <= listBottom
                        && inside(mouseX, mouseY, panelX, rowY, panelW, MEMBER_ROW);
                String memberKey = memberKeys.computeIfAbsent(member.id(), id -> "member:" + id);
                float hover = paint.animatedHover(memberKey, hovered);
                if (hover > 0.0F) paint.drawChatCard(context, panelX, rowY, panelW, MEMBER_ROW, hover, hover);
                paint.renderAvatar(context, panelX + 1.5F, rowY + 1.5F, 15.0F, member.id(), member.username());
                paint.drawMarqueeLabel(context, memberKey, member.username(), 5.0F,
                        panelX + 20.0F, rowY + COMPACT_FRIEND_NAME_OFFSET, panelX + panelW, rowY, 12.0F,
                        MessengerService.isAdmin(member.id()) ? ADMIN_NAME_COLOR
                                : service.isSelf(member.id()) ? MenuStyle.CHIP_ACTIVE : MenuStyle.TEXT_PRIMARY, false, hovered);
                String role = member.isOwner() ? Lang.t("messenger.role_owner") : member.isAdmin() ? Lang.t("messenger.role_admin") : null;
                boolean online = service.isUserOnline(member.id());
                String status = Lang.t(online ? "messenger.online" : "messenger.offline");
                String line = MessengerService.isAdmin(member.id()) ? role
                        : role == null ? status : role + " · " + status;
                paint.drawText(context, paint.textLayout.fitSingleLine(line, panelW - 21.0F, 4.8F, "..."), panelX + 20.0F,
                        rowY + COMPACT_FRIEND_STATUS_OFFSET, 4.8F,
                        role != null ? MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.CHIP_ACTIVE, 0.6F)
                                : online ? MenuStyle.ACCENT_GREEN : MenuStyle.TEXT_MUTED, false);
            }
        } finally {
            paint.popViewportClip(scissor);
        }
        for (int index = 0; index < buttons.size(); index++) {
            DetailButton button = buttons.get(index);
            renderActionButton(context, button.key(), button.label(), panelX, buttonsTop + index * DETAIL_BUTTON_STEP,
                    panelW, mouseX, mouseY, button.style() == Style.ACTIVE, button.style() == Style.DESTRUCTIVE);
        }
    }

    private void renderActionButton(DrawContext context, String key, String label, float buttonX, float buttonY,
                                    float buttonW, int mouseX, int mouseY, boolean active, boolean destructive) {
        boolean hovered = inside(mouseX, mouseY, buttonX, buttonY, buttonW, 18.0F);
        float hover = paint.animatedHover(key, hovered);
        int fill = destructive
                ? MenuStyle.mix(0xFFB64055, MenuStyle.CARD_INNER, 0.42F)
                : active ? MenuStyle.mix(MenuStyle.PANEL_ROW_ACTIVE, MenuStyle.CHIP_ACTIVE, 0.42F)
                : MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER, 0.10F);
        paint.drawButtonSurface(context, buttonX, buttonY, buttonW, 18.0F, fill,
                destructive ? 0xFFE76868 : active ? MenuStyle.CHIP_ACTIVE : MenuStyle.BORDER, hover);
        int text = destructive ? 0xFFFFC1C8 : active ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED;
        paint.drawCentered(context, paint.textLayout.fitSingleLine(label, buttonW - 6.0F, 5.2F, "..."), buttonX, buttonY, buttonW, 18.0F, 5.2F,
                MenuStyle.mix(text, MenuStyle.TEXT_PRIMARY, hover * 0.45F), true);
    }

    boolean clickDetails(double mouseX, double mouseY, float panelX, float panelY, float panelW, float panelH) {
        if (!inside(mouseX, mouseY, panelX - PANEL_PAD, panelY - PANEL_PAD, panelW + PANEL_PAD * 2.0F, panelH + PANEL_PAD * 2.0F)) {
            return false;
        }
        Group group = nav.panelGroup();
        if (group != null) {
            List<DetailButton> buttons = details.group(group, service.getCurrentUser());
            float buttonsTop = groupButtonsTop(panelY, panelH, buttons.size());
            for (int index = 0; index < buttons.size(); index++) {
                if (inside(mouseX, mouseY, panelX, buttonsTop + index * DETAIL_BUTTON_STEP, panelW, DETAIL_BUTTON_HEIGHT)) {
                    buttons.get(index).action().run();
                    return true;
                }
            }
            float listTop = panelY + 14.0F;
            float listBottom = groupMembersBottom(listTop, buttonsTop);
            if (mouseY >= listTop && mouseY <= listBottom) {
                int index = (int) ((mouseY - listTop + nav.members.offset) / MEMBER_STEP);
                float rowY = listTop - (float) nav.members.offset + index * MEMBER_STEP;
                if (index >= 0 && index < group.members().size() && mouseY <= rowY + MEMBER_ROW) {
                    GroupMember member = group.members().get(index);
                    nav.selection.selectProfile(member.id(), member.username());
                }
            }
            return true;
        }
        Friend selected = nav.selection.profile();
        if (selected == null) return true;
        if (nav.section() == Section.GROUPS && nav.selection.group() != null && inside(mouseX, mouseY, panelX, panelY, GEAR_SIZE, GEAR_SIZE)) {
            nav.selection.clearProfile();
            return true;
        }
        if (!service.isSelf(selected.id()) && !nav.fields.editingNote()
                && inside(mouseX, mouseY, panelX, panelY + 70.0F, panelW, MessengerTextField.HEIGHT)) {
            nav.fields.startNoteEdit(selected.id());
            return true;
        }
        float buttonY = detailButtonsTop(panelY);
        List<DetailButton> buttons = detailButtons(selected);
        for (int index = 0; index < buttons.size(); index++) {
            float rowY = buttonY + index * DETAIL_BUTTON_STEP;
            if (rowY + DETAIL_BUTTON_HEIGHT > panelY + panelH) break;
            if (inside(mouseX, mouseY, panelX, rowY, panelW, DETAIL_BUTTON_HEIGHT)) {
                buttons.get(index).action().run();
                return true;
            }
        }
        return true;
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, Math.max(1, max - 1)) + "…";
    }
}
