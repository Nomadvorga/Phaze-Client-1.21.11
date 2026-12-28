package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Friend;

import java.util.List;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.SETTINGS_ICON;

/** Owns the profile, section buttons and independently scrolling friend preview. */
final class MessengerSidebar {
    private final MessengerNavigation nav;
    private final MessengerPainter paint;
    private final MessengerService service;
    private double friendsScroll;

    MessengerSidebar(MessengerNavigation nav, MessengerPainter paint) {
        this.nav = nav;
        this.paint = paint;
        this.service = nav.service;
    }

    void render(DrawContext context, MessengerLayout layout, int mouseX, int mouseY) {
        float leftX = layout.pageX + PANEL_PAD;
        renderProfile(context, leftX, layout.contentY, SIDEBAR_WIDTH, mouseX, mouseY);
        renderNavigation(context, leftX, layout.pageY + NAV_TOP_OFFSET, SIDEBAR_WIDTH, mouseX, mouseY);
        renderFriendPreview(context, leftX, layout.pageY + FRIEND_PREVIEW_TOP_OFFSET,
                SIDEBAR_WIDTH, layout.pageY + layout.pageH - PANEL_PAD, mouseX, mouseY);
    }

    boolean click(double mouseX, double mouseY, MessengerLayout layout) {
        float leftX = layout.pageX + PANEL_PAD;
        float profileX = leftX;
        float profileW = SIDEBAR_WIDTH;
        if (inside(mouseX, mouseY, gearX(profileX, profileW), layout.contentY + 4.0F, GEAR_SIZE, GEAR_SIZE)) {
            if (nav.forms.kind() == Form.SETTINGS) nav.closeForm();
            else nav.openForm(Form.SETTINGS);
            return true;
        }

        float navY = layout.pageY + NAV_TOP_OFFSET;
        float navW = SIDEBAR_WIDTH;
        for (Section item : Section.values()) {
            float rowY = navY + item.ordinal() * (NAV_HEIGHT + NAV_GAP);
            if (inside(mouseX, mouseY, leftX, rowY, navW, NAV_HEIGHT)) {
                nav.selectSection(item);
                return true;
            }
        }

        float previewTop = layout.pageY + FRIEND_PREVIEW_TOP_OFFSET + COMPACT_FRIEND_HEADER;
        Friend preview = friendPreviewAt(mouseX, mouseY, leftX, previewTop,
                SIDEBAR_WIDTH, layout.pageY + layout.pageH - PANEL_PAD);
        if (preview != null) {
            nav.selection.selectProfile(preview.id(), preview.username());
            return true;
        }
        return false;
    }

    boolean scroll(double mouseX, double mouseY, double amount, MessengerLayout layout) {
        float previewTop = layout.pageY + FRIEND_PREVIEW_TOP_OFFSET + COMPACT_FRIEND_HEADER;
        float previewBottom = layout.pageY + layout.pageH - PANEL_PAD;
        if (inside(mouseX, mouseY, layout.pageX + PANEL_PAD, previewTop, SIDEBAR_WIDTH,
                Math.max(0.0F, previewBottom - previewTop))) {
            friendsScroll = Math.max(0.0D, friendsScroll - amount * COMPACT_FRIEND_STEP);
            clampFriendsScroll(service.getFriends().size(), previewBottom - previewTop);
            return true;
        }
        return false;
    }

    private void renderProfile(DrawContext context, float panelX, float panelY, float panelW,
                               int mouseX, int mouseY) {
        paint.drawSurface(context, panelX, panelY, panelW, PROFILE_HEIGHT, MenuStyle.CARD_INNER);
        ChatUser user = service.getCurrentUser();
        String username = user == null ? "Player" : user.username();
        paint.renderAvatar(context, panelX + 6.0F, panelY + 8.0F, 25.0F, null, username);
        float gearX = gearX(panelX, panelW);
        float gearY = panelY + 4.0F;
        paint.drawMarqueeLabel(context, "profile", username, 6.2F, panelX + 36.0F, panelY + 9.0F,
                gearX - 2.0F, panelY + 5.0F, 12.0F,
                MenuStyle.TEXT_PRIMARY, true,
                inside(mouseX, mouseY, panelX + 34.0F, panelY + 4.0F, gearX - panelX - 34.0F, 16.0F));
        paint.drawStatus(context, panelX + 36.0F, panelY + 18.0F, service.isConnected(), null, panelW - 38.0F);

        float hover = paint.animatedHover("profile:settings", inside(mouseX, mouseY, gearX, gearY, GEAR_SIZE, GEAR_SIZE));
        boolean active = nav.forms.kind() == Form.SETTINGS;
        if (hover > 0.0F || active) {
            paint.drawChatCard(context, gearX, gearY, GEAR_SIZE, GEAR_SIZE, hover, Math.max(hover, active ? 1.0F : 0.0F));
        }
        UiMsdfIconAtlas.renderIconInkFitted(context, SETTINGS_ICON, gearX + GEAR_SIZE / 2.0F, gearY + GEAR_SIZE / 2.0F,
                GEAR_ICON_SIZE, GEAR_ICON_SIZE,
                paint.applyGlobalAlpha(MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, Math.max(hover, active ? 1.0F : 0.0F))));
    }

    private static float gearX(float panelX, float panelW) {
        return panelX + panelW - GEAR_SIZE - 4.0F;
    }

    private void renderNavigation(DrawContext context, float navX, float navY, float navW,
                                  int mouseX, int mouseY) {
        for (Section item : Section.values()) {
            float rowY = navY + item.ordinal() * (NAV_HEIGHT + NAV_GAP);
            boolean active = nav.section() == item;
            boolean hovered = inside(mouseX, mouseY, navX, rowY, navW, NAV_HEIGHT);
            float hover = paint.animatedHover("nav:" + item.name(), hovered);
            int fill = active
                    ? MenuStyle.mix(MenuStyle.PANEL_ROW_ACTIVE, MenuStyle.CHIP_ACTIVE, 0.42F)
                    : MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER, 0.12F);
            int border = active ? MenuStyle.mix(MenuStyle.BORDER_LIGHT, MenuStyle.CHIP_ACTIVE, 0.55F)
                    : MenuStyle.BORDER;
            paint.drawButtonSurface(context, navX, rowY, navW, NAV_HEIGHT, fill, border, hover);
            paint.drawCentered(context, Lang.t(item.label), navX, rowY, navW, NAV_HEIGHT, 5.2F,
                    active ? MenuStyle.TEXT_PRIMARY
                            : MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, hover * 0.45F), true);
            int badge = switch (item) {
                case GROUPS -> service.getGroupUnread() + service.getGroupInvites().size();
                case DIRECT -> service.getDirectUnread();
                case REQUESTS -> service.getRequests().size();
                default -> 0;
            };
            if (badge > 0) paint.drawBadge(context, navX, rowY, navW, NAV_HEIGHT, badge > 99 ? "99+" : String.valueOf(badge));
        }
    }

    private void renderFriendPreview(DrawContext context, float listX, float listY, float listW, float bottom,
                                     int mouseX, int mouseY) {
        paint.drawText(context, Lang.t("messenger.friends"), listX + 2.0F, listY, 5.6F, MenuStyle.TEXT_PRIMARY, true);
        List<Friend> friends = service.getFriends();
        float listTop = listY + COMPACT_FRIEND_HEADER;
        if (friends.isEmpty()) {
            paint.drawText(context, Lang.t("messenger.no_friends"), listX + 2.0F, listTop, 5.2F, MenuStyle.TEXT_MUTED, false);
            return;
        }
        float offset = clampFriendsScroll(friends.size(), bottom - listTop);
        ScissorManager scissor = paint.pushViewportClip(context, listX, listTop, listW, bottom);
        try {
            if (!overViewport(mouseX, mouseY, listX, listTop, listW, bottom - listTop)) mouseX = mouseY = INACTIVE_MOUSE;
            for (int index = 0; index < friends.size(); index++) {
                float rowY = listTop - offset + index * COMPACT_FRIEND_STEP;
                if (rowY + COMPACT_FRIEND_ROW < listTop || rowY > bottom) continue;
                renderCompactFriend(context, friends.get(index), listX, rowY, listW, mouseX, mouseY);
            }
        } finally {
            paint.popViewportClip(scissor);
        }
    }

    float clampFriendsScroll(int count, float viewport) {
        float total = count == 0 ? 0.0F : (count - 1) * COMPACT_FRIEND_STEP + COMPACT_FRIEND_ROW;
        friendsScroll = Math.max(0.0D, Math.min(Math.max(0.0D, total - viewport), friendsScroll));
        return (float) friendsScroll;
    }

    Friend friendPreviewAt(double mouseX, double mouseY, float listX, float listTop,
                                                      float listW, float listBottom) {
        float viewport = listBottom - listTop;
        if (viewport <= 0.0F || !inside(mouseX, mouseY, listX, listTop, listW, viewport)) return null;
        List<Friend> friends = service.getFriends();
        float offset = clampFriendsScroll(friends.size(), viewport);
        int index = (int) ((mouseY - listTop + offset) / COMPACT_FRIEND_STEP);
        if (index < 0 || index >= friends.size()) return null;
        float rowY = listTop - offset + index * COMPACT_FRIEND_STEP;
        if (rowY >= listBottom || rowY + COMPACT_FRIEND_ROW <= listTop) return null;
        return inside(mouseX, mouseY, listX, rowY, listW, COMPACT_FRIEND_ROW) ? friends.get(index) : null;
    }

    private void renderCompactFriend(DrawContext context, Friend friend,
                                      float rowX, float rowY, float rowW, int mouseX, int mouseY) {
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, COMPACT_FRIEND_ROW);
        float hover = paint.animatedHover("compact:" + friend.id(), hovered);
        if (hover > 0.0F) paint.drawChatCard(context, rowX, rowY, rowW, COMPACT_FRIEND_ROW, hover, hover);
        paint.renderAvatar(context, rowX + COMPACT_FRIEND_AVATAR_INSET, rowY + COMPACT_FRIEND_AVATAR_INSET,
                COMPACT_FRIEND_AVATAR_SIZE, friend.id(), friend.username());
        float textX = rowX + COMPACT_FRIEND_TEXT_INSET;
        float nameY = rowY + (COMPACT_FRIEND_ROW - (7.0F + 4.8F * 0.7F)) / 2.0F;
        paint.drawMarqueeLabel(context, "compact:" + friend.id(), friend.username(), 5.0F,
                textX, nameY, rowX + rowW, rowY, 12.0F,
                MenuStyle.TEXT_PRIMARY, false,
                inside(mouseX, mouseY, textX, rowY, rowW - COMPACT_FRIEND_TEXT_INSET, COMPACT_FRIEND_ROW));
        paint.drawStatus(context, textX, nameY + 7.0F, service.isUserOnline(friend.id()),
                paint.serverName(friend.id()), rowW - COMPACT_FRIEND_TEXT_INSET - 1.0F);
    }
}
