package vorga.phazeclient.implement.messenger;

import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.FriendRequest;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupMember;
import vorga.phazeclient.implement.messenger.model.Message;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** No client, textures or transport required. */
public final class MessengerModelChecks {
    public static void main(String[] args) {
        realms();
        mentions();
        avatarSources();
        lateMessages();
        System.out.println("Messenger model checks passed");
    }

    private static void realms() {
        require(MessengerRealm.forHost("play.funtime.example") == MessengerRealm.FUNTIME
                && MessengerRealm.forHost("holyworld.example") == MessengerRealm.HOLYWORLD
                && MessengerRealm.forHost("play.hollyworld.example") == MessengerRealm.HOLYWORLD,
                "server name segments");
        require(MessengerRealm.forHost(null) == null && MessengerRealm.forHost("notfuntime.example") == null,
                "realm detection must not use substrings");
        require("Анархия 7".equals(MessengerRealm.FUNTIME.parse(" ⚔ АНАРХИЯ #007 "))
                && "Лайт(1.20) #14".equals(MessengerRealm.HOLYWORLD.parse(" Лайт ( 1.20 ) # 14 "))
                && MessengerRealm.FUNTIME.parse("Баланс: 103") == null
                && MessengerRealm.HOLYWORLD.parse("Онлайн: 1200") == null, "sidebar labels");
        require("Анархия 103".equals(MessengerWorldKeys.normalize("Анархия-103"))
                && !MessengerWorldKeys.isValidLabel("bad\nlabel"), "legacy attachment labels");
    }

    private static void mentions() {
        ChatUser self = new ChatUser("self", "Local_2");
        require(self.matches("self") && !self.matches(null) && self.mentionedIn("(@LOCAL_2)")
                && self.mentionedIn("mail@Local_2 привет @local_2!")
                && !self.mentionedIn("a@Local_2 @Local_20 @Local_2_ @")
                && !self.mentionedIn(null) && !new ChatUser("empty", null).mentionedIn("@"),
                "mention boundaries and missing names");
    }

    private static void avatarSources() {
        try (var roster = new ChatRoster(); var store = new MessageStore()) {
            List<String> names = new ArrayList<>();
            MessengerAvatars avatars = new MessengerAvatars(rows -> rows.forEach(names::add), roster, store);
            try (var snapshot = roster.beginRefresh(true)) {
                snapshot.friends(List.of(new Friend("f", "Friend", 0)));
                snapshot.blocked(List.of(new Friend("b", "Blocked", 0)));
                snapshot.conversations(List.of(new Conversation("d", "p", "Direct", "", 0, 0)));
                snapshot.groups(List.of(new Group("g", "Team", "me", List.of(
                        new GroupMember("me", "Self", "owner"), new GroupMember("m", "Member", "member")),
                        null, "", 0, 0)), List.of());
                snapshot.requests(List.of(new FriendRequest(1, "i", "Incoming", "me", "Self", "pending", 0)),
                        List.of(new FriendRequest(2, "me", "Self", "o", "Outgoing", "pending", 0)));
                snapshot.commit();
            }
            store.append(Conversation.GLOBAL_CONVERSATION_ID, new Message(1, 0, "g", "Global", "", null, 0));
            avatars.snapshot(new ChatUser("me", "Self"));
            require(names.equals(List.of("Self", "Friend", "Blocked", "Direct", "Member", "Incoming", "Outgoing", "Global")),
                    "avatar sources or deduplication changed");
            names.clear();
            avatars.requests();
            require(names.equals(List.of("Incoming", "Outgoing")), "request refresh must not rescan unrelated avatars");
        }
    }

    private static void lateMessages() {
        try (var roster = new ChatRoster(); var store = new MessageStore()) {
            var row = new Message(7, 7, "a", "Sender", "removed", null, 7);
            store.delete("a", row.id());
            try (var history = store.beginRefresh()) {
                store.edit("a", row);
                history.install("a", List.of(row));
            }
            require(!store.append("a", row) && store.get("a").isEmpty() && store.append("b", row),
                    "a delayed edit, page or repeated frame revived a deletion, or affected another chat");
            var group = new Group("g", "Team", "a", List.of(), null, "", 0, 0);
            roster.removeGroup("g");
            require(roster.removedConversation("g"), "late traffic should be ignored after leaving");
            roster.upsertGroup(group, Map.of());
            require(!roster.removedConversation("g"), "joining the same group must allow new events");
            roster.removeGroup("g");
            try (var snapshot = roster.beginRefresh(true)) {
                snapshot.groups(List.of(group), List.of());
                snapshot.commit();
            }
            require(!roster.removedConversation("g"), "restored membership must allow new events");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
