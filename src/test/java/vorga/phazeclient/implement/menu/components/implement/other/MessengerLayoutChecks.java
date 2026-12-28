package vorga.phazeclient.implement.menu.components.implement.other;

import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.menu.components.implement.other.MessengerForms.Form;
import vorga.phazeclient.implement.messenger.ChatRoster;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class MessengerLayoutChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        MessengerViewComponent view = new MessengerViewComponent();
        MessengerService service = MessengerService.getInstance();
        ChatRoster roster = (ChatRoster) field(MessengerService.class, "roster").get(service);
        List<MessengerService.Friend> originalFriends = roster.friends();
        try {
            List<MessengerService.Friend> rows = new ArrayList<>();
            for (int index = 0; index < 8; index++) {
                rows.add(new MessengerService.Friend("friend" + index, "Friend" + index, index));
            }
            publishFriends(roster, rows);
            keyboard();
            formsAndActions(service, roster);
            friendViewport(view, roster, rows);
            groupViewport();
            settingsViewport(view);
        } finally {
            publishFriends(roster, originalFriends);
            service.stop();
        }
        System.out.println("Messenger layout checks passed: " + checks);
    }

    private static void formsAndActions(MessengerService service, ChatRoster roster) {
        var owner = new MessengerService.ChatUser("owner", "Alex");
        var admin = new MessengerService.ChatUser("admin", "Sam");
        var user = new MessengerService.ChatUser("friend0", "Friend0");
        var members = List.of(new MessengerService.GroupMember(owner.id(), owner.username(), "owner"),
                new MessengerService.GroupMember(admin.id(), admin.username(), "admin"),
                new MessengerService.GroupMember("admin2", "Lee", "admin"),
                new MessengerService.GroupMember(user.id(), user.username(), "member"));
        var group = new MessengerService.Group("team", "Team", owner.id(), members, "", "", 0, 0);
        var originalGroups = roster.groups();
        var originalInvites = roster.invites();
        var actions = new MessengerActions(() -> "Online");
        var messages = new MessengerFeedback();
        var forms = new MessengerForms(service, actions, messages, (id, status) -> {
            throw new AssertionError("invalid form submitted");
        }, () -> { throw new AssertionError("stale callback closed a new form"); });
        try {
            try (var snapshot = roster.beginRefresh(false)) {
                snapshot.groups(List.of(group), originalInvites);
                snapshot.commit();
            }
            navigation(service, roster, group);
            forms.open(Form.CREATE_GROUP, null);
            forms.name().setValue("  ");
            forms.submit();
            check(!forms.canSubmit() && !forms.pending(), "blank name cannot submit or lock the form");
            forms.name().setValue("Team");
            for (int i = 0; i < 20; i++) forms.toggle("friend" + i);
            check(forms.count() == 19 && !forms.picked("friend19") && forms.canSubmit(), "group reserves one slot for its creator");
            forms.toggle("friend1");
            forms.toggle("friend19");
            check(forms.picked("friend19") && !forms.picked("friend1"), "can replace a selection at the limit");
            var old = actions.form.<String>begin((id, status) -> { throw new AssertionError("old form response delivered"); });
            forms.toggle("friend19");
            check(forms.picked("friend19") && !forms.canSubmit(), "submitted draft is frozen");
            forms.open(Form.INVITE, group);
            old.accept("stale");
            actions.drain();
            check(forms.count() == 0 && !forms.pending() && !forms.canSubmit() && !forms.name().focused(),
                    "new invitation does not inherit draft or response from another form");
            check(forms.friends().size() == 7 && forms.friends().stream().noneMatch(f -> f.id().equals(user.id())),
                    "current members are filtered out of the invite list");
            forms.toggle("friend2");
            check(forms.canSubmit(), "invitation enabled after picking a new friend");
            forms.open(Form.RENAME, group);
            check(forms.name().focused() && forms.name().value().equals("Team") && forms.canSubmit(),
                    "renaming a group loads its own draft");
            try (var snapshot = roster.beginRefresh(false)) {
                snapshot.groups(List.of(), originalInvites);
                snapshot.commit();
            }
            forms.submit();
            check(!forms.canSubmit() && !forms.pending(), "no request for a group removed during editing");
            forms.close();
            check(!forms.active() && forms.name().value().isEmpty() && !forms.name().focused(), "closing clears draft and focus");

            var details = new MessengerDetails(service, actions, messages, id -> {}, () -> {}, next -> forms.open(next, group));
            var ownerButtons = details.group(group, owner);
            check(buttonKeys(ownerButtons).equals(List.of("group:invite", "group:rename", "group:leave", "group:delete")),
                    "owner action order matches button hitboxes");
            check(buttonKeys(details.group(group, admin)).equals(List.of("group:invite", "group:rename", "group:leave")),
                    "administrators can rename but cannot delete a group");
            check(buttonKeys(details.group(group, user)).equals(List.of("group:invite", "group:leave")),
                    "ordinary group members get no management buttons");
            ownerButtons.get(1).action().run();
            check(forms.kind() == Form.RENAME, "rename opens the group form");
            var moderation = details.profile(user.id(), false, group, owner);
            check(buttonKeys(moderation).containsAll(List.of("details:admin", "details:owner", "details:kick")),
                    "owner can manage a group member");
            check(buttonKeys(details.profile(user.id(), false, group, admin)).contains("details:kick")
                    && !buttonKeys(details.profile("admin2", false, group, admin)).contains("details:kick")
                    && !buttonKeys(details.profile(owner.id(), false, group, admin)).contains("details:kick"),
                    "administrators can remove ordinary members only");
            moderation.stream().filter(b -> b.key().equals("details:kick")).findFirst().orElseThrow().action().run();
            long now = System.currentTimeMillis();
            check(actions.armed("details:kick", group.id(), user.id(), now)
                    && !actions.armed("details:kick", group.id(), admin.id(), now) && !actions.profile.pending(),
                    "confirmation belongs to the specific member and first click sends nothing");
            forms.close();
            check(!actions.armed("details:kick", group.id(), user.id(), now), "closing a form disarms destructive actions");
            messages.showActionError("one");
            messages.showInputNotice("two");
            messages.showActionResult(true, "Online");
            check(messages.activeAction() == null && messages.activeInputNotice().text().equals("two"),
                    "profile feedback cannot clear an unrelated composer notice");
        } finally {
            try (var snapshot = roster.beginRefresh(false)) {
                snapshot.groups(originalGroups, originalInvites);
                snapshot.commit();
            }
        }
    }

    private static List<String> buttonKeys(List<MessengerDetails.DetailButton> buttons) {
        return buttons.stream().map(MessengerDetails.DetailButton::key).toList();
    }

    private static void navigation(MessengerService service, ChatRoster roster, MessengerService.Group group) {
        var chat = new MessengerService.Conversation("dm", "friend1", "Friend1", "", 0, 0);
        var original = roster.conversations();
        try {
            try (var snapshot = roster.beginRefresh(false)) {
                snapshot.conversations(List.of(chat));
                snapshot.commit();
            }
            var actions = new MessengerActions(() -> "Online");
            var selection = new MessengerSelection(service, actions, () -> {});
            selection.selectGroup(group.id());
            selection.selectProfile("friend0", "Friend0");
            check(group.id().equals(selection.openId()) && selection.profile().id().equals("friend0"),
                    "inspecting a profile does not redirect messages out of a group");
            var old = actions.navigation.<String>begin((id, status) -> { throw new AssertionError("old navigation applied"); });
            selection.selectDirect(chat.id(), chat.participantId(), chat.username());
            old.accept("stale");
            actions.drain();
            check(selection.group() == null && chat.id().equals(selection.openId()) && selection.selected(chat.participantId()),
                    "switching to a direct thread detaches stale navigation and clears group selection");
            selection.selectProfile("friend2", "Friend2");
            check(selection.profile().id().equals("friend2") && selection.direct().equals(chat),
                    "explicit sidebar profile overrides the current participant independently");
            selection.clearProfile();
            check(!selection.hasProfile() && selection.profile().id().equals(chat.participantId()),
                    "closing the profile restores the direct participant");
            var editor = new MessageComposer();
            var menu = new MessengerMentions(selection::collectMentions, service::isSelf);
            editor.replaceSelection("@");
            check(menu.update(editor, selection.openId()) && menu.size() == 1 && menu.get(0).id().equals(chat.participantId()),
                    "direct chat mentions only its participant");
            selection.selectGroup(group.id());
            check(menu.update(editor, selection.openId()) && menu.size() == group.members().size(),
                    "group mentions never include unrelated friends");
            selection.close();
            check(selection.openId() == null && selection.profile() == null && !selection.groupMissing(),
                    "closing detaches conversation and profile");
        } finally {
            try (var snapshot = roster.beginRefresh(false)) {
                snapshot.conversations(original);
                snapshot.commit();
            }
        }
    }

    private static void keyboard() {
        var editor = new MessageComposer();
        var mentions = new MessengerMentions(menu -> {
            menu.offer("a", "Anna");
            menu.offer("b", "Alex");
        }, id -> false);
        var sent = new ArrayList<String>();
        var clipboard = new StringBuilder();
        var input = new MessengerInput(editor, mentions, () -> sent.add(editor.text()), clipboard::toString,
                text -> clipboard.replace(0, clipboard.length(), text));
        input.charTyped('@');
        check(mentions.update(editor, "chat"), "typed mention opens menu");
        input.keyPressed(GLFW.GLFW_KEY_UP, 0);
        input.keyPressed(GLFW.GLFW_KEY_KP_ENTER, 0);
        check(sent.isEmpty() && editor.text().equals("@Alex "), "mention consumes keypad enter before send");
        input.keyPressed(GLFW.GLFW_KEY_ENTER, 0);
        check(sent.equals(List.of("@Alex ")), "enter submits after mention is applied");
        check(!input.keyPressed(GLFW.GLFW_KEY_V, 0), "typing V is not a paste");
        input.charTyped(0x1F600);
        input.keyPressed(GLFW.GLFW_KEY_LEFT, GLFW.GLFW_MOD_SHIFT);
        input.keyPressed(GLFW.GLFW_KEY_X, GLFW.GLFW_MOD_CONTROL);
        check(clipboard.toString().equals(Character.toString(0x1F600)) && editor.text().equals("@Alex "),
                "shift and cut preserve whole non-BMP characters");
        input.keyPressed(GLFW.GLFW_KEY_A, GLFW.GLFW_MOD_CONTROL);
        input.keyPressed(GLFW.GLFW_KEY_V, GLFW.GLFW_MOD_CONTROL);
        check(editor.text().equals(clipboard.toString()), "paste replaces selection");
        clipboard.setLength(0);
        input.keyPressed(GLFW.GLFW_KEY_A, GLFW.GLFW_MOD_CONTROL);
        editor.beginSend();
        input.keyPressed(GLFW.GLFW_KEY_X, GLFW.GLFW_MOD_CONTROL);
        input.keyPressed(GLFW.GLFW_KEY_V, GLFW.GLFW_MOD_CONTROL);
        check(!input.charTyped('x') && clipboard.isEmpty() && editor.text().equals(Character.toString(0x1F600)),
                "pending send protects draft and clipboard");
    }

    private static void publishFriends(ChatRoster roster, List<MessengerService.Friend> rows) {
        try (var snapshot = roster.beginRefresh(false)) {
            snapshot.friends(rows);
            snapshot.commit();
        }
    }

    private static void friendViewport(MessengerViewComponent view, ChatRoster roster,
                                       List<MessengerService.Friend> rows) throws Exception {
        Field scroll = field(MessengerViewComponent.class, "friendsScroll");
        Method clamp = method("clampFriendsScroll", int.class, float.class);
        Method hit = method("friendPreviewAt", double.class, double.class,
                float.class, float.class, float.class, float.class);

        scroll.setDouble(view, 1_000.0D);
        check((float) clamp.invoke(view, rows.size(), 58.0F) == 100.0F,
                "scroll stops with the final friend fully visible");
        check(index(hit, view, 5.0D, 11.0D) == 5, "the sixth friend is reachable after scrolling");
        check(index(hit, view, 5.0D, 67.0D) == 7, "the final friend is reachable");
        check(index(hit, view, 5.0D, 29.0D) == -1, "the gap between rows is not clickable");
        check(index(hit, view, 5.0D, 9.0D) == -1, "clipped rows cannot be clicked above the viewport");
        check(index(hit, view, 5.0D, 69.0D) == -1, "clipped rows cannot be clicked below the viewport");
        check(index(hit, view, 101.0D, 11.0D) == -1, "friend hitboxes remain inside the sidebar");

        scroll.setDouble(view, 10.0D);
        check(index(hit, view, 5.0D, 11.0D) == 0, "the visible part of a clipped first row remains clickable");
        scroll.setDouble(view, -100.0D);
        check((float) clamp.invoke(view, rows.size(), 58.0F) == 0.0F, "scroll cannot move before the first row");
        scroll.setDouble(view, 100.0D);
        publishFriends(roster, rows.subList(0, 2));
        check(index(hit, view, 5.0D, 11.0D) == 0 && scroll.getDouble(view) == 0.0D,
                "hit testing clamps stale scroll when the friend list shrinks");
        publishFriends(roster, List.of());
        check(index(hit, view, 5.0D, 11.0D) == -1, "an empty list has no friend hitboxes");
    }

    private static int index(Method hit, MessengerViewComponent view, double x, double y) throws Exception {
        var friend = (MessengerService.Friend) hit.invoke(view, x, y, 0.0F, 10.0F, 100.0F, 68.0F);
        return friend == null ? -1 : Integer.parseInt(friend.id().substring("friend".length()));
    }

    private static void settingsViewport(MessengerViewComponent view) throws Exception {
        Class<?> owner = MessengerViewComponent.class;
        Field scroll = field(owner, "listScroll");
        int count = ((List<?>) field(owner, "settings").get(view)).size();
        float height = field(owner, "DIRECT_CARD_HEIGHT").getFloat(null);
        float step = field(owner, "DIRECT_ROW_STEP").getFloat(null);
        float footer = field(owner, "SETTINGS_FOOTER").getFloat(null);
        float bottom = step + height + footer;
        Method hit = method("settingIndex", double.class, double.class, float.class, float.class, float.class, float.class);
        scroll.setDouble(view, 1_000.0D);
        check((int) hit.invoke(view, 5.0D, step + 1.0D, 0.0F, 0.0F, 100.0F, bottom) == count - 1,
                "a two-card viewport scrolls all the way to the last messenger toggle");
        check((int) hit.invoke(view, 5.0D, height + 1.0D, 0.0F, 0.0F, 100.0F, bottom) == -1
                        && (int) hit.invoke(view, 5.0D, bottom - 1.0D, 0.0F, 0.0F, 100.0F, bottom) == -1,
                "the settings gap and footer cannot toggle a preference");
        check((int) hit.invoke(view, 5.0D, 1.0D, 0.0F, 0.0F, 100.0F, 500.0F) == 0 && scroll.getDouble(view) == 0,
                "resizing the menu restores the first row when all settings fit");
    }

    private static void groupViewport() throws Exception {
        Method bottom = method("groupMembersBottom", float.class, float.class);
        check((float) bottom.invoke(null, 10.0F, 100.0F) == 88.0F,
                "the member viewport contains whole rows and preserves the button gap");
        check((float) bottom.invoke(null, 10.0F, 34.0F) == 28.0F, "one full member row fits exactly");
        check((float) bottom.invoke(null, 10.0F, 25.0F) == 19.0F,
                "a viewport smaller than one row uses only its available space");
        check((float) bottom.invoke(null, 10.0F, 15.0F) == 10.0F,
                "a collapsed viewport never has negative height");
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... types) throws Exception {
        Method method = MessengerViewComponent.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
