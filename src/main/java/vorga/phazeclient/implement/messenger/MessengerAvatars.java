package vorga.phazeclient.implement.messenger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Group;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;

/** Never make a snapshot, a notice or a successful action depend on the texture cache. */
final class MessengerAvatars {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private final Consumer<Iterable<String>> preload;
    private final ChatRoster roster;
    private final MessageStore messages;

    MessengerAvatars(Consumer<Iterable<String>> preload, ChatRoster roster, MessageStore messages) {
        this.preload = preload;
        this.roster = roster;
        this.messages = messages;
    }

    void snapshot(ChatUser self) {
        Set<String> names = new LinkedHashSet<>();
        if (self != null) names.add(self.username());
        roster.friends().forEach(friend -> names.add(friend.username()));
        roster.blocked().forEach(friend -> names.add(friend.username()));
        roster.conversations().forEach(chat -> names.add(chat.username()));
        roster.groups().forEach(group -> addMembers(group, names));
        addRequests(names);
        messages.get(GLOBAL_CONVERSATION_ID).forEach(message -> names.add(message.senderUsername()));
        submit(names);
    }

    void requests() {
        Set<String> names = new LinkedHashSet<>();
        addRequests(names);
        submit(names);
    }

    void group(Group group) {
        Set<String> names = new LinkedHashSet<>();
        addMembers(group, names);
        submit(names);
    }

    private static void addMembers(Group group, Set<String> names) {
        group.members().forEach(member -> names.add(member.username()));
    }

    private void addRequests(Set<String> names) {
        roster.incoming().forEach(request -> names.add(request.requesterUsername()));
        roster.outgoing().forEach(request -> names.add(request.targetUsername()));
    }

    void submit(Iterable<String> names) {
        try {
            preload.accept(names);
        } catch (RuntimeException failure) {
            LOG.debug("Messenger avatars could not be preloaded", failure);
        }
    }
}
