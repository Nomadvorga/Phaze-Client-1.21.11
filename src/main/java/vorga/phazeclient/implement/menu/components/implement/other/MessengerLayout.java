package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.implement.menu.MenuLayout;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;

/** Shared dimensions and reusable page bounds for drawing, clicking and dragging. */
final class MessengerLayout {
    static final float SIDE = 8.0F;
    static final float TOP = 42.0F;
    static final float GAP = MenuLayout.PANEL_GAP;
    static final float LEFT_WIDTH = 92.0F;
    static final float RIGHT_WIDTH = 90.0F;
    static final float PANEL_RADIUS = 4.0F;
    static final float PANEL_PAD = MenuLayout.CONTENT_INSET;
    static final float HEADER_TEXT_INSET = 2.0F;
    static final float NAV_HEIGHT = 14.0F;
    static final float NAV_GAP = 2.0F;
    static final float PROFILE_HEIGHT = 42.0F;
    static final float NAV_TOP_OFFSET = PROFILE_HEIGHT + 9.0F;
    static final float FRIEND_PREVIEW_TOP_OFFSET = NAV_TOP_OFFSET
            + Section.values().length * NAV_HEIGHT - NAV_GAP + 16.0F;
    static final float COMPACT_FRIEND_ROW = 18.0F;
    static final float COMPACT_FRIEND_STEP = 20.0F;
    static final float COMPACT_FRIEND_HEADER = 11.0F;
    static final float COMPACT_FRIEND_AVATAR_SIZE = 15.0F;
    static final float COMPACT_FRIEND_AVATAR_INSET = (COMPACT_FRIEND_ROW - COMPACT_FRIEND_AVATAR_SIZE) / 2.0F;
    static final float COMPACT_FRIEND_TEXT_INSET = COMPACT_FRIEND_AVATAR_INSET + COMPACT_FRIEND_AVATAR_SIZE + 5.0F;
    static final float COMPACT_FRIEND_NAME_OFFSET = (COMPACT_FRIEND_ROW - (7.0F + 4.8F)) / 2.0F;
    static final float COMPACT_FRIEND_STATUS_OFFSET = COMPACT_FRIEND_NAME_OFFSET + 7.0F;
    static final float FRIEND_CARD_HEIGHT = AbstractSettingComponent.ROW_HEIGHT;
    static final float DIRECT_CARD_HEIGHT = FRIEND_CARD_HEIGHT;
    static final float DIRECT_ROW_STEP = DIRECT_CARD_HEIGHT + 5.0F;
    static final float CARD_AVATAR_SIZE = 17.5F;
    static final float CARD_AVATAR_INSET = (FRIEND_CARD_HEIGHT - CARD_AVATAR_SIZE) / 2.0F;
    static final float CARD_TEXT_INSET = CARD_AVATAR_INSET + CARD_AVATAR_SIZE + 6.0F;
    static final float CARD_TEXT_LINE_STEP = 10.0F;
    static final float DIRECT_CARD_NAME_OFFSET = (DIRECT_CARD_HEIGHT - (CARD_TEXT_LINE_STEP + 5.2F)) / 2.0F;
    static final float REQUEST_CARD_HEIGHT = DIRECT_CARD_HEIGHT;
    static final float REQUEST_ROW_STEP = DIRECT_ROW_STEP;
    static final float REQUEST_BUTTON_SIZE = CARD_AVATAR_SIZE;
    static final float REQUEST_BUTTON_GAP = 4.0F;
    static final float REQUEST_ICON_SIZE = 7.0F;
    static final float BLOCKED_ROW_HEIGHT = 25.0F;
    static final float BLOCKED_ROW_STEP = BLOCKED_ROW_HEIGHT + 4.0F;
    static final float UNBLOCK_TEXT_SIZE = 5.2F;
    static final float UNBLOCK_HEIGHT = 17.0F;
    static final float UNBLOCK_MIN_WIDTH = 44.0F;
    static final float UNBLOCK_TEXT_PAD = 7.0F;
    static final float UNBLOCK_RIGHT_INSET = 6.0F;
    static final float EMPTY_STATE_TEXT_SIZE = 5.8F;
    static final float DIRECT_HEADER_HEIGHT = 27.0F;
    static final float DIRECT_BACK_INSET = 3.0F;
    static final float DIRECT_BACK_SIZE = DIRECT_HEADER_HEIGHT - DIRECT_BACK_INSET * 2.0F;
    static final float DIRECT_BACK_ICON_SIZE = 10.0F;
    static final float INPUT_HEIGHT = 18.0F;
    static final float INPUT_ERROR_RESERVE = 9.0F;
    static final float INPUT_TEXT_SIZE = 7.2F;
    static final float SEND_WIDTH = 42.0F;
    static final float HEADER_CONTROL_HEIGHT = 15.0F;
    static final float GEAR_SIZE = 13.0F;
    static final float GEAR_ICON_SIZE = 7.6F;
    static final float UNREAD_HEIGHT = 9.0F;
    static final float UNREAD_DIGIT_LIFT = -0.45F;
    static final float ADD_BUTTON_WIDTH = 52.0F;
    static final float ADD_ROW_RESERVE = MessengerTextField.HEIGHT + 11.0F;
    static final float ATTACH_ICON_SIZE = 10.0F;
    static final float PICK_CHECK_SIZE = 12.0F;
    static final float FORM_BUTTON_HEIGHT = 18.0F;
    static final float MEMBER_ROW = 18.0F;
    static final float MEMBER_STEP = 20.0F;
    static final float DETAIL_BUTTON_HEIGHT = 18.0F;
    static final float DETAIL_BUTTON_STEP = 22.0F;
    static final float SETTINGS_FOOTER = 12.0F;
    static final float SWITCH_WIDTH = 18.0F;
    static final float SWITCH_HEIGHT = 10.0F;
    static final float LIST_SCROLL_STEP = 24.0F;

    float pageX, pageY, pageW, pageH;
    float centerX, centerW, rightX;
    float contentX, contentY, contentW, contentH, inputY;
    static final float SIDEBAR_WIDTH = LEFT_WIDTH - PANEL_PAD * 2.0F;
    static final float DETAILS_WIDTH = RIGHT_WIDTH - PANEL_PAD * 2.0F;

    void update(float x, float y, float width, float height) {
        pageX = x + SIDE;
        pageY = y + TOP;
        pageW = width - SIDE * 2.0F;
        pageH = height - TOP - SIDE;
        centerX = pageX + LEFT_WIDTH + GAP;
        rightX = pageX + pageW - RIGHT_WIDTH;
        centerW = rightX - GAP - centerX;
        contentX = centerX + PANEL_PAD;
        contentY = pageY + PANEL_PAD;
        contentW = centerW - PANEL_PAD * 2.0F;
        contentH = pageH - PANEL_PAD * 2.0F;
        inputY = contentY + contentH - INPUT_HEIGHT;
    }

    boolean contains(double mouseX, double mouseY) {
        return inside(mouseX, mouseY, pageX, pageY, pageW, pageH);
    }

    static float listTop(float contentY, boolean conversationOpen) {
        return contentY + (conversationOpen ? DIRECT_HEADER_HEIGHT + 5.0F : 27.0F);
    }

    static boolean overViewport(double mouseX, double mouseY, float x, float y, float width, float height) {
        return mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
    }

    static boolean inside(double mouseX, double mouseY, float boxX, float boxY, float boxW, float boxH) {
        return mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= boxY && mouseY <= boxY + boxH;
    }

    static boolean onHeaderBack(double mouseX, double mouseY, float contentX, float contentY) {
        return inside(mouseX, mouseY, contentX + DIRECT_BACK_INSET, contentY + DIRECT_BACK_INSET,
                DIRECT_BACK_SIZE, DIRECT_BACK_SIZE);
    }

    static float headerRightTextX(float contentX, float contentW, float textWidth) {
        return contentX + contentW - textWidth - HEADER_TEXT_INSET;
    }

    static float listBottom(float contentY, float contentH, boolean hasInput) {
        return contentY + contentH - (hasInput ? INPUT_HEIGHT + 5.0F : 2.0F);
    }

    static int cardIndex(double mouseX, double mouseY, float listX, float listTop, float listW,
                          float cardHeight, float step, float listBottom, int size) {
        if (!inside(mouseX, mouseY, listX, listTop, listW, Math.max(0.0F, listBottom - listTop))) {
            return -1;
        }
        int index = (int) ((mouseY - listTop) / step);
        if (index < 0 || index >= size) return -1;
        float rowY = listTop + index * step;
        if (rowY + cardHeight > listBottom) return -1;
        return inside(mouseX, mouseY, listX, rowY, listW, cardHeight) ? index : -1;
    }
}
