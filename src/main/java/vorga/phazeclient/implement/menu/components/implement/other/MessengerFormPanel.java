package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.messenger.model.Friend;

import java.util.List;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.ActionMessage;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.ACCEPT_ICON;

/** Group forms and preference rows use the same scrolling and hit geometry as their controls. */
final class MessengerFormPanel {
    private final MessengerNavigation nav;
    private final MessengerPainter paint;
    private final MessengerService service;
    private final List<MessengerSettingRow> settings;
    private final Supplier<MessengerPrefs> preferences;

    MessengerFormPanel(MessengerNavigation nav, MessengerPainter paint, Supplier<MessengerPrefs> preferences) {
        this.nav = nav;
        this.paint = paint;
        this.service = nav.service;
        this.preferences = preferences;
        settings = MessengerSettingRow.rows(service, nav.actions.feedback,
                () -> nav.feedback.showActionError(Lang.t("messenger.error_action")));
    }

    private float formListTop(float contentY) {
        float top = contentY + DIRECT_HEADER_HEIGHT + 6.0F;
        return nav.forms.kind() == Form.CREATE_GROUP ? top + MessengerTextField.HEIGHT + 16.0F : top + 10.0F;
    }

    private float formListBottom(float contentY, float contentH) {
        return contentY + contentH - FORM_BUTTON_HEIGHT - 6.0F;
    }

    void renderForm(DrawContext context, float contentX, float contentY, float contentW, float contentH,
                            int mouseX, int mouseY) {
        paint.renderConversationHeader(context, contentX, contentY, contentW, mouseX, mouseY);
        paint.drawText(context, paint.textLayout.fitSingleLine(nav.forms.title(), contentW - 34.0F, 6.4F, "..."), contentX + 28.0F,
                MenuStyle.centerMsdfTextY(6.4F, contentY, DIRECT_HEADER_HEIGHT), 6.4F, MenuStyle.TEXT_PRIMARY, true);
        float top = contentY + DIRECT_HEADER_HEIGHT + 6.0F;
        float bottom = contentY + contentH;
        switch (nav.forms.kind()) {
            case CREATE_GROUP, INVITE -> {
                if (nav.forms.kind() == Form.CREATE_GROUP) {
                    nav.forms.name().render(context.getMatrices(), contentX, top, contentW, Lang.t("messenger.group_name"),
                            paint.alpha());
                }
                float labelY = nav.forms.kind() == Form.CREATE_GROUP ? top + MessengerTextField.HEIGHT + 7.0F : top + 1.0F;
                String label = Lang.t("messenger.pick_friends") + (nav.forms.count() == 0 ? "" : " · " + nav.forms.count());
                paint.drawText(context, label, contentX + HEADER_TEXT_INSET, labelY, 5.0F, MenuStyle.TEXT_MUTED, true);
                renderPickList(context, contentX, formListTop(contentY), contentW, formListBottom(contentY, contentH),
                        mouseX, mouseY);
                boolean enabled = nav.forms.canSubmit();
                String button = nav.forms.kind() == Form.CREATE_GROUP ? Lang.t("messenger.group_create")
                        : Lang.t("messenger.invite") + (nav.forms.count() == 0 ? "" : " (" + nav.forms.count() + ")");
                paint.renderPrimaryButton(context, "form:submit", nav.forms.pending() ? "..." : button, contentX,
                        bottom - FORM_BUTTON_HEIGHT, contentW, FORM_BUTTON_HEIGHT, enabled, mouseX, mouseY);
            }
            case RENAME -> {
                nav.forms.name().render(context.getMatrices(), contentX, top, contentW, Lang.t("messenger.group_name"),
                        paint.alpha());
                paint.renderPrimaryButton(context, "form:submit", nav.forms.pending() ? "..." : Lang.t("messenger.save"), contentX,
                        top + MessengerTextField.HEIGHT + 6.0F, contentW, FORM_BUTTON_HEIGHT,
                        nav.forms.canSubmit(), mouseX, mouseY);
            }
            case SETTINGS -> renderSettings(context, contentX, top, contentW, bottom, mouseX, mouseY);
            case NONE -> {
            }
        }
        ActionMessage message = nav.feedback.activeAction();
        if (nav.forms.kind() != Form.SETTINGS && message != null) {
            String line = paint.textLayout.fitSingleLine(message.text(), contentW - 4.0F, 4.8F, "...");
            float lineW = MsdfFonts.medium().getWidth(line, 4.8F);
            paint.drawText(context, line, contentX + (contentW - lineW) / 2.0F,
                    bottom - FORM_BUTTON_HEIGHT - 4.0F - 4.8F, 4.8F, message.color(), false);
        }
    }

    private void renderPickList(DrawContext context, float listX, float listTop, float listW, float listBottom,
                                int mouseX, int mouseY) {
        List<Friend> friends = nav.forms.friends();
        ScissorManager scissor = paint.pushViewportClip(context, listX, listTop, listW, listBottom);
        try {
            if (!overViewport(mouseX, mouseY, listX, listTop, listW, listBottom - listTop)) mouseX = mouseY = INACTIVE_MOUSE;
            float offset = nav.list.clamp(friends.size(), DIRECT_ROW_STEP, DIRECT_CARD_HEIGHT, listBottom - listTop);
            for (int index = 0; index < friends.size(); index++) {
                float rowY = listTop - offset + index * DIRECT_ROW_STEP;
                if (rowY + DIRECT_CARD_HEIGHT < listTop || rowY > listBottom) continue;
                renderPickRow(context, friends.get(index), listX, rowY, listW, mouseX, mouseY);
            }
            if (friends.isEmpty()) {
                paint.drawEmptyState(context, Lang.t("messenger.no_friends_to_invite"), listX, listTop, listW, listBottom);
            }
        } finally {
            paint.popViewportClip(scissor);
        }
    }

    private void renderPickRow(DrawContext context, Friend friend, float rowX, float rowY, float rowW,
                               int mouseX, int mouseY) {
        boolean picked = nav.forms.picked(friend.id());
        boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, DIRECT_CARD_HEIGHT);
        float hover = paint.animatedHover("pick:" + friend.id(), hovered);
        paint.drawChatCard(context, rowX, rowY, rowW, DIRECT_CARD_HEIGHT, hover);
        paint.renderAvatar(context, rowX + CARD_AVATAR_INSET, rowY + CARD_AVATAR_INSET, CARD_AVATAR_SIZE,
                friend.id(), friend.username());
        float textX = rowX + CARD_TEXT_INSET;
        float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
        float checkX = rowX + rowW - CARD_AVATAR_INSET - (CARD_AVATAR_SIZE + PICK_CHECK_SIZE) / 2.0F;
        float checkY = rowY + (DIRECT_CARD_HEIGHT - PICK_CHECK_SIZE) / 2.0F;
        paint.drawMarqueeLabel(context, "pick:" + friend.id(), friend.username(), 6.0F, textX, nameY, checkX - 6.0F,
                rowY, DIRECT_CARD_HEIGHT, MenuStyle.TEXT_PRIMARY, true, hovered);
        paint.drawStatus(context, textX, nameY + CARD_TEXT_LINE_STEP, service.isUserOnline(friend.id()),
                paint.serverName(friend.id()), checkX - 6.0F - textX);
        float state = paint.animatedState("pick-state:" + friend.id(), picked);
        int fill = MenuStyle.mix(MenuStyle.CARD_INNER, MenuStyle.ACCENT_GREEN, 0.20F + state * 0.35F);
        int border = MenuStyle.mix(MenuStyle.BORDER, MenuStyle.ACCENT_GREEN, 0.25F + state * 0.55F);
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), checkX, checkY, PICK_CHECK_SIZE, PICK_CHECK_SIZE)
                .round(paint.avatarRadius(PICK_CHECK_SIZE)).thickness(1.2F)
                .outlineColor(paint.applyGlobalAlpha(border))
                .color(paint.applyGlobalAlpha(MenuStyle.withAlpha(fill, 0.35F + state * 0.65F))).build());
        if (state > 0.01F) {
            UiMsdfIconAtlas.renderIconInkFitted(context, ACCEPT_ICON, checkX + PICK_CHECK_SIZE / 2.0F,
                    checkY + PICK_CHECK_SIZE / 2.0F, 6.5F, 6.5F,
                    paint.applyGlobalAlpha(MenuStyle.withAlpha(0xFFFFFFFF, state)));
        }
    }

    private void renderSettings(DrawContext context, float contentX, float top, float contentW, float bottom,
                                int mouseX, int mouseY) {
        MessengerPrefs prefs = preferences.get();
        int first = firstSetting(top, bottom);
        for (int index = first; index < settings.size(); index++) {
            float rowY = top + (index - first) * DIRECT_ROW_STEP;
            if (rowY + DIRECT_CARD_HEIGHT > bottom - SETTINGS_FOOTER) break;
            MessengerSettingRow row = settings.get(index);
            boolean dimmed = !row.enabled(prefs);
            boolean hovered = !dimmed && inside(mouseX, mouseY, contentX, rowY, contentW, DIRECT_CARD_HEIGHT);
            float hover = paint.animatedHover(row.hoverKey(), hovered);
            paint.drawChatCard(context, contentX, rowY, contentW, DIRECT_CARD_HEIGHT, hover);
            float textX = contentX + 8.0F;
            float switchX = contentX + contentW - 8.0F - SWITCH_WIDTH;
            float nameY = rowY + DIRECT_CARD_NAME_OFFSET;
            paint.drawText(context, paint.textLayout.fitSingleLine(row.label(), switchX - 6.0F - textX, 6.0F, "..."), textX, nameY, 6.0F,
                    dimmed ? MenuStyle.TEXT_MUTED : MenuStyle.TEXT_PRIMARY, true);
            paint.drawText(context, paint.textLayout.fitSingleLine(row.description(), switchX - 6.0F - textX, 5.0F, "..."), textX,
                    nameY + CARD_TEXT_LINE_STEP, 5.0F, MenuStyle.TEXT_MUTED, false);
            renderSwitch(context, row.switchKey(), switchX, rowY + (DIRECT_CARD_HEIGHT - SWITCH_HEIGHT) / 2.0F,
                    row.value(prefs), dimmed);
        }
        paint.drawCentered(context, paint.textLayout.fitSingleLine(Lang.t("messenger.ping_hint"), contentW - 8.0F, 4.8F, "..."), contentX,
                bottom - 10.0F, contentW, 10.0F, 4.8F, MenuStyle.TEXT_MUTED, false);
    }

    /** Settings scroll by whole cards so both the clickable and drawn rows clear the footer. */
    private int firstSetting(float top, float bottom) {
        int visible = 0;
        while (visible < settings.size() && top + visible * DIRECT_ROW_STEP + DIRECT_CARD_HEIGHT <= bottom - SETTINGS_FOOTER) {
            visible++;
        }
        nav.list.offset = Math.clamp(nav.list.offset, 0.0D, Math.max(0, settings.size() - Math.max(1, visible)) * DIRECT_ROW_STEP);
        return (int) Math.round(nav.list.offset / DIRECT_ROW_STEP);
    }

    int settingIndex(double mouseX, double mouseY, float contentX, float top, float contentW, float bottom) {
        int first = firstSetting(top, bottom);
        int index = cardIndex(mouseX, mouseY, contentX, top, contentW, DIRECT_CARD_HEIGHT, DIRECT_ROW_STEP,
                bottom - SETTINGS_FOOTER, settings.size() - first);
        return index < 0 ? -1 : first + index;
    }

    private void renderSwitch(DrawContext context, String key, float switchX, float switchY, boolean on, boolean dimmed) {
        float state = paint.animatedState(key, on);
        int track = MenuStyle.mix(MenuStyle.mix(MenuStyle.PANEL_ROW, MenuStyle.CARD_INNER, 0.2F), MenuStyle.ACCENT_GREEN,
                state * 0.85F);
        if (dimmed) track = MenuStyle.withAlpha(track, 0.5F);
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), switchX, switchY, SWITCH_WIDTH, SWITCH_HEIGHT)
                .round(SWITCH_HEIGHT / 2.0F).thickness(1.0F)
                .outlineColor(paint.applyGlobalAlpha(MenuStyle.BORDER)).color(paint.applyGlobalAlpha(track)).build());
        float knob = SWITCH_HEIGHT - 3.0F;
        float knobX = switchX + 1.5F + state * (SWITCH_WIDTH - knob - 3.0F);
        QuickImports.rectangle.render(ShapeProperties.create(context.getMatrices(), knobX, switchY + 1.5F, knob, knob)
                .round(knob / 2.0F).color(paint.applyGlobalAlpha(MenuStyle.withAlpha(0xFFFFFFFF, dimmed ? 0.5F : 0.95F))).build());
    }
    void clickForm(double mouseX, double mouseY, float contentX, float contentY, float contentW, float contentH) {
        if (onHeaderBack(mouseX, mouseY, contentX, contentY)) {
            nav.closeForm();
            return;
        }
        if (nav.forms.pending()) return;
        float top = contentY + DIRECT_HEADER_HEIGHT + 6.0F;
        float bottom = contentY + contentH;
        switch (nav.forms.kind()) {
            case CREATE_GROUP, INVITE -> {
                if (inside(mouseX, mouseY, contentX, bottom - FORM_BUTTON_HEIGHT, contentW, FORM_BUTTON_HEIGHT)) {
                    nav.forms.submit();
                    return;
                }
                List<Friend> friends = nav.forms.friends();
                float listTop = formListTop(contentY);
                int index = nav.list.index(mouseX, mouseY, contentX, listTop, contentW,
                        DIRECT_CARD_HEIGHT, DIRECT_ROW_STEP, formListBottom(contentY, contentH), friends.size());
                if (index >= 0) nav.forms.toggle(friends.get(index).id());
            }
            case RENAME -> {
                if (inside(mouseX, mouseY, contentX, top + MessengerTextField.HEIGHT + 6.0F, contentW, FORM_BUTTON_HEIGHT)) {
                    nav.forms.submit();
                }
            }
            case SETTINGS -> {
                int index = settingIndex(mouseX, mouseY, contentX, top, contentW, bottom);
                if (index >= 0) settings.get(index).toggle(preferences.get());
            }
            case NONE -> {
            }
        }
    }
}
