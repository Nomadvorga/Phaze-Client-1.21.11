package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.Group;

import java.util.function.Supplier;

import static vorga.phazeclient.implement.menu.components.implement.other.MessengerFeedback.actionErrorFor;
import static vorga.phazeclient.implement.menu.components.implement.other.MessengerPainter.renderedTextWidth;

/** Applies section, form and conversation transitions, including late service responses. */
final class MessengerNavigation {
    enum Section {
        GLOBAL("messenger.global"),
        GROUPS("messenger.groups"),
        DIRECT("messenger.direct"),
        REQUESTS("messenger.requests"),
        BLOCKED("messenger.blocked");

        final String label;

        Section(String label) {
            this.label = label;
        }
    }

    final MessengerService service;
    final MessengerActions actions;
    final MessengerFeedback feedback = new MessengerFeedback();
    final MessengerFields fields;
    final MessengerSelection selection;
    final MessengerForms forms;
    final MessengerScroll list = new MessengerScroll();
    final MessengerScroll members = new MessengerScroll();
    final MessageTimeline timeline = new MessageTimeline(MessengerPainter::renderedTextWidth);
    private Section section = Section.GLOBAL;

    MessengerNavigation(MessengerService service, Supplier<MessengerPrefs> preferences) {
        this.service = service;
        actions = new MessengerActions(service::getStatus);
        fields = new MessengerFields(service, actions, feedback, preferences);
        selection = new MessengerSelection(service, actions, fields::finishNoteEdit);
        forms = new MessengerForms(service, actions, feedback, this::enterGroup, this::closeForm);
    }

    Section section() { return section; }

    void selectSection(Section item) {
        boolean same = section == item && !forms.active();
        section = item;
        closeForm();
        resetConversationView();
        service.clearError();
        fields.inputFocused = false;
        fields.composer.reset();
        fields.attachOpen = false;
        if (!same || item == Section.DIRECT || item == Section.GROUPS) closeConversation();
        if (item == Section.REQUESTS) service.refreshRequestsAsync();
    }

    void selectDirect(Conversation conversation) {
        selection.selectDirect(conversation.id(), conversation.participantId(), conversation.username());
        fields.inputFocused = false;
        fields.composer.reset();
        resetConversationView();
        service.clearError();
        service.selectConversation(conversation.id());
    }

    String openConversationId() {
        return (section == Section.DIRECT || section == Section.GROUPS) ? selection.openId() : null;
    }

    boolean conversationOpen() {
        return !forms.active() && openConversationId() != null;
    }

    Group panelGroup() {
        return section == Section.GROUPS && !selection.hasProfile() ? selection.group() : null;
    }

    void openForm(Form next) {
        forms.open(next, selection.group());
        list.offset = 0.0D;
        fields.attachOpen = false;
        fields.inputFocused = false;
        fields.nickField.setFocused(false);
    }

    void closeForm() {
        forms.close();
        list.offset = 0.0D;
    }

    void enterGroup(String groupId, String status) {
        if (groupId == null || service.getGroup(groupId) == null) {
            feedback.showActionError(actionErrorFor(status));
            return;
        }
        section = Section.GROUPS;
        closeForm();
        openGroup(groupId);
    }

    void openDirect(String userId) {
        if (forms.active()) closeForm();
        Friend target = selection.profile();
        actions.profile.detach();
        service.openConversation(userId, actions.navigation.begin((id, status) -> {
            if (id == null) {
                feedback.showActionError(actionErrorFor(status));
                return;
            }
            closeForm();
            selection.selectDirect(id, userId, target != null && userId.equals(target.id()) ? target.username() : null);
            section = Section.DIRECT;
            fields.inputFocused = false;
            fields.attachOpen = false;
            resetConversationView();
            fields.composer.reset();
            feedback.clearAction();
            service.selectConversation(id);
        }));
    }

    void openGroup(String groupId) {
        selection.selectGroup(groupId);
        fields.inputFocused = false;
        fields.composer.reset();
        resetConversationView();
        members.offset = 0.0D;
        fields.attachOpen = false;
        feedback.clearAction();
        service.clearError();
        service.selectConversation(groupId);
    }

    void closeConversation() {
        selection.close();
        fields.composer.reset();
        resetConversationView();
        fields.attachOpen = false;
        feedback.clearAction();
        service.clearError();
        service.selectConversation(null);
    }

    private void resetConversationView() {
        timeline.reset();
        feedback.clearInput();
        actions.point.detach();
    }

    boolean canEditInput() {
        return !forms.active() && (section == Section.GLOBAL || conversationOpen());
    }

    void applyAsyncState() {
        actions.drain();
        if (section == Section.GROUPS && selection.groupMissing()) {
            closeConversation();
            if (forms.kind() == Form.INVITE || forms.kind() == Form.RENAME) closeForm();
        }
        fields.composer.applyResult(System.currentTimeMillis(), failure ->
                feedback.showInputNotice(failure == null ? Lang.t("messenger.error_action") : failure.localized()));
    }
}
