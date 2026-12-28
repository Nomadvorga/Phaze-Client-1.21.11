package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupMember;
import vorga.phazeclient.implement.messenger.model.ServerInfo;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.ServerEndpoint;
import vorga.phazeclient.base.util.ServerUtil;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.messenger.ChatWorld;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The details panel uses the same ordered actions for drawing and hit testing. */
final class MessengerDetails {
    enum Style { NORMAL, ACTIVE, DESTRUCTIVE }
    record DetailButton(String key, String label, Style style, Runnable action) {}

    private final MessengerService service;
    private final MessengerActions actions;
    private final MessengerFeedback feedback;
    private final Consumer<String> openDirect;
    private final Runnable clearProfile;
    private final Consumer<Form> openForm;

    MessengerDetails(MessengerService service, MessengerActions actions, MessengerFeedback feedback,
                     Consumer<String> openDirect, Runnable clearProfile, Consumer<Form> openForm) {
        this.service = service;
        this.actions = actions;
        this.feedback = feedback;
        this.openDirect = openDirect;
        this.clearProfile = clearProfile;
        this.openForm = openForm;
    }

    List<DetailButton> profile(String id, boolean active, Group group, ChatUser me) {
        List<DetailButton> buttons = new ArrayList<>();
        boolean self = me != null && me.id().equals(id);
        if (service.isBlocked(id)) {
            buttons.add(new DetailButton("details:message", Lang.t("messenger.unblock"), Style.NORMAL,
                    () -> service.unblockUser(id, actions.feedback.begin(feedback::showActionResult))));
        } else if (!self) {
            buttons.add(new DetailButton("details:message", Lang.t("messenger.message"), active ? Style.ACTIVE : Style.NORMAL,
                    () -> openDirect.accept(id)));
            boolean friend = service.isFriend(id);
            String friendLabel = friend ? Lang.t("messenger.remove_friend")
                    : service.hasSentFriendRequest(id) ? Lang.t("messenger.request_sent_button")
                    : Lang.t("messenger.add_friend");
            buttons.add(new DetailButton("details:friend", friendLabel, friend ? Style.DESTRUCTIVE : Style.NORMAL,
                    () -> toggleFriend(id)));
            buttons.add(new DetailButton("details:block", Lang.t("messenger.block"), Style.NORMAL, () -> {
                service.blockUser(id);
                clearProfile.run();
            }));
        }
        ServerInfo server = service.getServer(id);
        if (server != null && !self && !isCurrentServer(server.address())) {
            buttons.add(new DetailButton("details:join", Lang.t("messenger.join"), Style.ACTIVE,
                    () -> ChatWorld.join(server.address(), server.name())));
        }
        if (group != null) appendModeration(buttons, group, id, me);
        return buttons;
    }

    private void appendModeration(List<DetailButton> buttons, Group group,
                                  String id, ChatUser me) {
        if (me == null || me.id().equals(id)) return;
        GroupMember mine = group.member(me.id());
        GroupMember target = group.member(id);
        if (mine == null || target == null || target.isOwner()) return;
        if (mine.isOwner()) {
            boolean admin = target.isAdmin();
            buttons.add(new DetailButton("details:admin", Lang.t(admin ? "messenger.remove_admin" : "messenger.make_admin"),
                    Style.NORMAL, () -> service.setGroupRole(group.id(), id, admin ? "member" : "admin",
                    actions.feedback.begin(feedback::showActionResult))));
            buttons.add(confirmation("details:owner", "messenger.make_owner", Style.NORMAL, group.id(), id,
                    () -> service.setGroupRole(group.id(), id, "owner", actions.feedback.begin(feedback::showActionResult))));
        }
        if (mine.isOwner() || (mine.isAdmin() && !target.isAdmin())) {
            buttons.add(confirmation("details:kick", "messenger.kick", Style.DESTRUCTIVE, group.id(), id,
                    () -> service.kickFromGroup(group.id(), id, actions.profile.begin(this::onProfileRemoved))));
        }
    }

    private void onProfileRemoved(boolean success, String status) {
        if (success) clearProfile.run();
        feedback.showActionResult(success, status);
    }

    private static boolean isCurrentServer(String address) {
        String current = ServerUtil.currentEndpoint().worldAddress();
        return !current.isEmpty() && current.equals(ServerEndpoint.parse(address).worldAddress());
    }

    private void toggleFriend(String userId) {
        if (service.isFriend(userId)) {
            service.removeFriend(userId, actions.profile.begin(this::onProfileRemoved));
        } else if (service.isSelf(userId)) {
            feedback.showFriendResult(false, MessengerService.FRIEND_REQUEST_SELF);
        } else {
            service.sendFriendRequest(userId, actions.profile.begin(feedback::showFriendResult));
        }
    }

    List<DetailButton> group(Group group, ChatUser me) {
        List<DetailButton> buttons = new ArrayList<>();
        GroupMember mine = me == null ? null : group.member(me.id());
        buttons.add(new DetailButton("group:invite", Lang.t("messenger.invite"), Style.ACTIVE, () -> openForm.accept(Form.INVITE)));
        if (mine != null && (mine.isAdmin() || mine.isOwner())) {
            buttons.add(new DetailButton("group:rename", Lang.t("messenger.rename"), Style.NORMAL, () -> openForm.accept(Form.RENAME)));
        }
        buttons.add(confirmation("group:leave", "messenger.leave_group", Style.DESTRUCTIVE, group.id(), null,
                () -> service.leaveGroup(group.id(), actions.group.begin(this::onGroupRemoved))));
        if (mine != null && mine.isOwner()) {
            buttons.add(confirmation("group:delete", "messenger.delete_group", Style.DESTRUCTIVE, group.id(), null,
                    () -> service.deleteGroup(group.id(), actions.group.begin(this::onGroupRemoved))));
        }
        return buttons;
    }

    private DetailButton confirmation(String key, String label, Style style, String group, String profile, Runnable action) {
        boolean armed = actions.armed(key, group, profile, System.currentTimeMillis());
        return new DetailButton(key, Lang.t(armed ? "messenger.confirm" : label), style, () -> {
            if (actions.confirm(key, group, profile, System.currentTimeMillis())) action.run();
        });
    }

    private void onGroupRemoved(boolean success, String status) {
        if (!success) feedback.showInputNotice(MessengerFeedback.actionErrorFor(status));
        // The service updates its roster first. The view closes only a group that disappeared.
    }
}
