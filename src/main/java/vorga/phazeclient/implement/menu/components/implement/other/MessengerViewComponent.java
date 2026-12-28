package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.SkinAvatarService;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerNavigation.Section;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupMember;

import java.util.Locale;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;

/** Composes the three panels and routes events in overlay, field, sidebar and content order. */
public final class MessengerViewComponent extends AbstractComponent {
    private final MessengerService service;
    private final MessengerLayout layout = new MessengerLayout();
    private final Animation pageAnimation = new DecelerateAnimation().setMs(180).setValue(1);
    final MessengerNavigation nav;
    final MessengerPainter paint;
    final MessengerSidebar sidebar;
    final MessengerFormPanel formPanel;
    final MessengerMessageList messages;
    final MessengerComposerPanel composerPanel;
    private final MessengerDirectory directory;
    private final MessengerDetailsPanel details;

    public MessengerViewComponent() {
        this(MessengerService.getInstance());
    }

    MessengerViewComponent(MessengerService service) {
        this(service, MessengerPrefs::get, SkinAvatarService.getInstance(),
                () -> Main.getInstance().getScissorManager(), () -> MenuScreen.INSTANCE, ConfigManager::getInstance);
    }

    MessengerViewComponent(MessengerService service, Supplier<MessengerPrefs> preferences, SkinAvatarService skins,
                           Supplier<ScissorManager> scissors, Supplier<MenuScreen> menu, Supplier<ConfigManager> configs) {
        this.service = service;
        nav = new MessengerNavigation(service, preferences);
        paint = new MessengerPainter(service, skins, scissors);
        MessengerAttachments attachments = new MessengerAttachments(service, nav.fields.composer, nav.actions.point,
                nav::openConversationId, nav.feedback::showInputNotice, preferences, menu, configs);
        sidebar = new MessengerSidebar(nav, paint);
        details = new MessengerDetailsPanel(nav, paint);
        directory = new MessengerDirectory(nav, paint);
        formPanel = new MessengerFormPanel(nav, paint, preferences);
        messages = new MessengerMessageList(nav, paint, attachments);
        composerPanel = new MessengerComposerPanel(nav, paint, attachments, this::playButtonClickSound,
                MessengerKeyboard::shiftDown, MessengerKeyboard::paste, MessengerKeyboard::copy);
        pageAnimation.setDirectionAndFinish(Direction.BACKWARDS);
    }

    public void open() {
        paint.setOpen(true);
        pageAnimation.setDirectionAndFinish(Direction.FORWARDS);
        service.start();
        service.refreshRequestsAsync();
        String conversationId = nav.openConversationId();
        if (conversationId != null) service.selectConversation(conversationId);
    }

    public void close() {
        paint.setOpen(false);
        nav.feedback.clearInput();
        pageAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        nav.fields.composer.reset();
        nav.fields.inputFocused = false;
        composerPanel.close();
        if (nav.forms.pending()) nav.closeForm();
        nav.actions.detachAll();
        nav.fields.finishNoteEdit();
        nav.forms.name().setFocused(false);
        nav.fields.nickField.setFocused(false);
        service.selectConversation(null);
    }

    public boolean isOpen() {
        return paint.isOpen() || pageAnimation.getOutputFloat() > 0.002F;
    }

    public boolean shouldRender() {
        return isOpen();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (!shouldRender()) return;
        paint.beginFrame(globalAlpha * pageAnimation.getOutputFloat());
        try {
            nav.applyAsyncState();
            layout.update(x, y, width, height);
            paint.drawSurface(context, layout.pageX, layout.pageY, LEFT_WIDTH, layout.pageH, MenuStyle.PANEL_SIDEBAR);
            paint.drawSurface(context, layout.centerX, layout.pageY, layout.centerW, layout.pageH, MenuStyle.PANEL_CONTENT);
            paint.drawSurface(context, layout.rightX, layout.pageY, RIGHT_WIDTH, layout.pageH, MenuStyle.PANEL_SIDEBAR);
            sidebar.render(context, layout, mouseX, mouseY);
            renderCenter(context, layout.contentX, layout.contentY, layout.contentW, layout.contentH, mouseX, mouseY);
            details.renderDetails(context, layout.rightX + PANEL_PAD, layout.contentY,
                    DETAILS_WIDTH, layout.contentH, mouseX, mouseY);
            composerPanel.renderOverlay(context, layout.contentX, layout.inputY, mouseX, mouseY);
        } finally {
            paint.endFrame();
        }
    }

    void renderCenter(DrawContext context, float contentX, float contentY, float contentW,
                              float contentH, int mouseX, int mouseY) {
        if (nav.forms.active()) {
            formPanel.renderForm(context, contentX, contentY, contentW, contentH, mouseX, mouseY);
            return;
        }
        Conversation conversation = nav.section() == Section.DIRECT ? nav.selection.direct() : null;
        Group group = nav.section() == Section.GROUPS ? nav.selection.group() : null;
        boolean conversationOpen = conversation != null || group != null;
        if (conversation != null) {
            renderDirectHeader(context, conversation, contentX, contentY, contentW, mouseX, mouseY);
        } else if (group != null) {
            renderGroupHeader(context, group, contentX, contentY, contentW, mouseX, mouseY);
        } else {
            String title = nav.section() == Section.GLOBAL ? Lang.t("messenger.title") : Lang.t(nav.section().label);
            paint.drawText(context, title, contentX + HEADER_TEXT_INSET, contentY + 2.0F, 8.2F, MenuStyle.TEXT_PRIMARY, true);
        }
        if (nav.section() == Section.GLOBAL) {
            String online = service.getOnlineCount() < 0 ? "—" : service.getOnlineCount() + " online";
            float onlineWidth = MsdfFonts.medium().getWidth(online, 5.0F);
            paint.drawText(context, online, headerRightTextX(contentX, contentW, onlineWidth), contentY + 4.0F,
                    5.0F, MenuStyle.TEXT_MUTED, false);
        } else if (!conversationOpen) {
            directory.renderControls(context, contentX, contentY, contentW, mouseX, mouseY);
        }
        if (!conversationOpen) {
            paint.drawLine(context, contentX - PANEL_PAD, contentY + 21.0F, contentW + PANEL_PAD * 2.0F, MenuStyle.BORDER);
        }

        float inputY = contentY + contentH - INPUT_HEIGHT;
        float listTop = listTop(contentY, conversationOpen);
        boolean hasInput = conversationOpen || nav.section() == Section.GLOBAL;
        float listBottom = listBottom(contentY, contentH, hasInput) - (hasInput ? composerPanel.inputErrorReserve() : 0.0F);
        ScissorManager scissor = paint.pushViewportClip(context, contentX, listTop, contentW, listBottom);
        try {
            boolean overList = overViewport(mouseX, mouseY, contentX, listTop, contentW, listBottom - listTop);
            int listMouseX = overList ? mouseX : INACTIVE_MOUSE;
            int listMouseY = overList ? mouseY : INACTIVE_MOUSE;
            if (nav.section() == Section.GLOBAL) {
                messages.renderGlobalMessages(context, contentX, listTop, contentW, listBottom, listMouseX, listMouseY);
            } else if (conversationOpen) {
                messages.renderConversationMessages(context, nav.openConversationId(), group != null,
                        contentX, listTop, contentW, listBottom, listMouseX, listMouseY);
            } else {
                directory.renderSectionRows(context, contentX, listTop, contentW, listBottom, listMouseX, listMouseY);
            }
        } finally {
            paint.popViewportClip(scissor);
        }

        if (hasInput) {
            composerPanel.renderInput(context, contentX, inputY, contentW, mouseX, mouseY);
        }
    }

    private void renderDirectHeader(DrawContext context, Conversation conversation,
                                    float contentX, float contentY, float contentW, int mouseX, int mouseY) {
        paint.renderConversationHeader(context, contentX, contentY, contentW, mouseX, mouseY);
        paint.renderAvatar(context, contentX + 28.0F, contentY + 3.0F, 21.0F,
                conversation.participantId(), conversation.username());
        paint.drawMarqueeLabel(context, "conversation:" + conversation.id(), conversation.username(), 6.0F,
                contentX + 54.0F, contentY + 3.0F, contentX + contentW - 6.0F,
                contentY + 2.0F, 12.0F, MenuStyle.TEXT_PRIMARY, true, false);
        paint.drawStatus(context, contentX + 54.0F, contentY + 12.0F,
                service.isUserOnline(conversation.participantId()), paint.serverName(conversation.participantId()),
                contentW - 60.0F);
    }

    private void renderGroupHeader(DrawContext context, Group group,
                                   float contentX, float contentY, float contentW, int mouseX, int mouseY) {
        paint.renderConversationHeader(context, contentX, contentY, contentW, mouseX, mouseY);
        paint.renderAvatarGrid(context, group.members(), contentX + 28.0F, contentY + 3.0F, 21.0F);
        paint.drawMarqueeLabel(context, "group-header:" + group.id(), group.name(), 6.0F,
                contentX + 54.0F, contentY + 3.0F, contentX + contentW - 6.0F,
                contentY + 2.0F, 12.0F, MenuStyle.TEXT_PRIMARY, true, false);
        paint.drawText(context, paint.textLayout.fitSingleLine(membersLine(group), contentW - 60.0F, 4.8F, "..."),
                contentX + 54.0F, contentY + 12.0F, 4.8F, MenuStyle.TEXT_MUTED, false);
    }

    private String membersLine(Group group) {
        int online = 0;
        for (GroupMember member : group.members()) if (service.isUserOnline(member.id())) online++;
        return String.format(Locale.ROOT, Lang.t("messenger.members_count"), group.members().size(), online);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!paint.isOpen() || button != 0) return false;
        layout.update(x, y, width, height);
        float contentX = layout.contentX;
        float contentY = layout.contentY;
        float contentW = layout.contentW;
        if (composerPanel.clickOverlay(mouseX, mouseY, contentX, layout.inputY)) return true;
        boolean nickVisible = !nav.forms.active() && nav.section() == Section.REQUESTS;
        if (nav.fields.click(mouseX, mouseY, nav.forms, nickVisible)) return true;
        if (sidebar.click(mouseX, mouseY, layout)) return true;
        if (details.clickDetails(mouseX, mouseY, layout.rightX + PANEL_PAD, contentY, DETAILS_WIDTH, layout.contentH)) {
            return true;
        }
        if (nav.forms.active()) {
            formPanel.clickForm(mouseX, mouseY, contentX, contentY, contentW, layout.contentH);
            return layout.contains(mouseX, mouseY);
        }

        boolean conversationOpen = nav.conversationOpen();
        if (conversationOpen && onHeaderBack(mouseX, mouseY, contentX, contentY)) {
            nav.closeConversation();
            return true;
        }
        if (!conversationOpen && directory.clickHeader(mouseX, mouseY, contentX, contentY, contentW)) return true;
        boolean hasInput = nav.section() == Section.GLOBAL || conversationOpen;
        if (composerPanel.click(mouseX, mouseY, contentX, layout.inputY, contentW, conversationOpen, hasInput)) return true;
        float listTop = listTop(contentY, conversationOpen);
        float listBottom = listBottom(contentY, layout.contentH, hasInput) - (hasInput ? composerPanel.inputErrorReserve() : 0.0F);
        boolean handled = hasInput
                ? messages.click(mouseX, mouseY, contentX, listTop, contentW, listBottom)
                : directory.clickRows(mouseX, mouseY, contentX, listTop, contentW, listBottom);
        return handled || inside(mouseX, mouseY, layout.centerX, layout.pageY, layout.centerW, layout.pageH)
                || layout.contains(mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (!paint.isOpen()) return false;
        layout.update(x, y, width, height);
        if (sidebar.scroll(mouseX, mouseY, amount, layout)) return true;
        if (mouseX >= layout.rightX) {
            if (nav.panelGroup() == null) return false;
            nav.members.scroll(amount, MEMBER_STEP);
        } else if (nav.canEditInput()) {
            nav.timeline.scrollBy(amount);
        } else {
            nav.list.scroll(amount, nav.forms.kind() == Form.SETTINGS ? DIRECT_ROW_STEP : LIST_SCROLL_STEP);
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (!paint.isOpen() || button != 0) return false;
        layout.update(x, y, width, height);
        return composerPanel.drag(mouseX, layout.contentX, layout.contentW);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) nav.fields.draggingSelection = false;
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return paint.isOpen() && composerPanel.keyPressed(keyCode, modifiers);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        return paint.isOpen() && composerPanel.charTyped(chr);
    }
}
