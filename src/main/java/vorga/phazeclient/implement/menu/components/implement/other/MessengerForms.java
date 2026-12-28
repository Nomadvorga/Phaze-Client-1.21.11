package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.base.util.MessengerService;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/** Each open form owns a draft and the response to its own submission. */
final class MessengerForms {
    enum Form { NONE, CREATE_GROUP, INVITE, RENAME, SETTINGS }

    private static final int MAX_INVITEES = 19;
    private final MessengerService service;
    private final MessengerActions actions;
    private final MessengerFeedback feedback;
    private final BiConsumer<String, String> enterGroup;
    private final Runnable closeForm;
    private final Set<String> picked = new LinkedHashSet<>();
    private final MessengerTextField name = new MessengerTextField(32, codePoint -> true);
    private Form kind = Form.NONE;
    private String groupId;

    MessengerForms(MessengerService service, MessengerActions actions, MessengerFeedback feedback,
                   BiConsumer<String, String> enterGroup, Runnable closeForm) {
        this.service = service;
        this.actions = actions;
        this.feedback = feedback;
        this.enterGroup = enterGroup;
        this.closeForm = closeForm;
    }

    Form kind() { return kind; }
    boolean active() { return kind != Form.NONE; }
    boolean pending() { return actions.form.pending(); }
    boolean hasName() { return kind == Form.CREATE_GROUP || kind == Form.RENAME; }
    MessengerTextField name() { return name; }
    boolean picked(String id) { return picked.contains(id); }
    int count() { return picked.size(); }

    void open(Form next, Group group) {
        actions.navigation.detach();
        actions.form.detach();
        actions.nick.detach();
        actions.feedback.detach();
        actions.disarm();
        picked.clear();
        kind = next;
        groupId = (kind == Form.RENAME || kind == Form.INVITE) && group != null ? group.id() : null;
        name.setValue(kind == Form.RENAME && group != null ? group.name() : "");
        name.setFocused(hasName());
    }

    void close() {
        open(Form.NONE, null);
    }

    void toggle(String id) {
        if (pending() || (kind != Form.INVITE && kind != Form.CREATE_GROUP)) return;
        if (!picked.remove(id) && picked.size() < MAX_INVITEES) picked.add(id);
    }

    String title() {
        return switch (kind) {
            case CREATE_GROUP -> Lang.t("messenger.group_new");
            case INVITE -> Lang.t("messenger.group_invite_title");
            case RENAME -> Lang.t("messenger.group_rename_title");
            case SETTINGS -> Lang.t("messenger.settings");
            case NONE -> "";
        };
    }

    List<Friend> friends() {
        List<Friend> friends = service.getFriends();
        if (kind == Form.CREATE_GROUP) return friends;
        if (kind != Form.INVITE) return List.of();
        Group group = service.getGroup(groupId);
        if (group == null) return List.of();
        List<Friend> outside = new ArrayList<>();
        for (Friend friend : friends) if (group.member(friend.id()) == null) outside.add(friend);
        return outside;
    }

    boolean canSubmit() {
        if (pending()) return false;
        return switch (kind) {
            case CREATE_GROUP -> !name.value().isBlank();
            case INVITE -> !picked.isEmpty() && service.getGroup(groupId) != null;
            case RENAME -> !name.value().isBlank() && service.getGroup(groupId) != null;
            case NONE, SETTINGS -> false;
        };
    }

    void submit() {
        if (!canSubmit()) return;
        switch (kind) {
            case CREATE_GROUP -> service.createGroup(name.value().strip(), List.copyOf(picked), actions.form.begin(enterGroup));
            case INVITE -> {
                var batch = actions.inviteBatch(picked, (failed, error) -> {
                    picked.retainAll(failed);
                    if (failed.isEmpty()) closeForm.run();
                    else feedback.showActionError(MessengerFeedback.actionErrorFor(error));
                });
                for (String target : picked) {
                    service.inviteToGroup(groupId, target, success -> batch.accept(target, success));
                }
            }
            case RENAME -> service.renameGroup(groupId, name.value().strip(), actions.form.begin((success, status) -> {
                if (success) closeForm.run();
                else feedback.showActionError(MessengerFeedback.actionErrorFor(status));
            }));
            case NONE, SETTINGS -> { }
        }
    }
}
