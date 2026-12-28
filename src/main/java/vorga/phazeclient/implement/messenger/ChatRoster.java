package vorga.phazeclient.implement.messenger;

import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.FriendRequest;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupInvite;
import vorga.phazeclient.implement.messenger.model.Message;
import vorga.phazeclient.implement.messenger.model.ServerInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The stream updates the visible roster immediately. A pending HTTP snapshot keeps only the
 * metadata changes it needs to replay. Notices, receipts and history writes are never replayed.
 */
public final class ChatRoster implements AutoCloseable {
    public record Presence(boolean online, ServerInfo server) {}

    /** Older group rows omit one of these fields, while an explicit null clears the server. */
    public record MemberPresence(Boolean online, boolean hasServer, ServerInfo server) {
        private Presence merge(Presence previous) {
            boolean active = online != null ? online : previous != null && previous.online();
            ServerInfo host = hasServer || previous == null ? server : previous.server();
            return new Presence(active, active ? host : null);
        }
    }

    private record FriendOrder(String self, boolean connected, List<Friend> rows) {}

    private static final class State {
        volatile List<Conversation> conversations = List.of();
        volatile List<Group> groups = List.of();
        volatile List<GroupInvite> invites = List.of();
        volatile List<Friend> friends = List.of();
        volatile FriendOrder ordered;
        volatile List<FriendRequest> incoming = List.of();
        volatile List<FriendRequest> outgoing = List.of();
        volatile List<Friend> blocked = List.of();
        volatile Set<String> blockedBy = Set.of();
        final Map<String, Presence> presence = new ConcurrentHashMap<>();
        final Map<String, Long> lastIds = new HashMap<>();
        final Set<String> awaitingHistory = new HashSet<>();

        void setPresence(String user, Presence next) {
            Presence previous = presence.put(user, next);
            if (next.online() != (previous != null && previous.online())) ordered = null;
        }

        State() {}

        State(State from) {
            conversations = from.conversations;
            groups = from.groups;
            invites = from.invites;
            friends = from.friends;
            incoming = from.incoming;
            outgoing = from.outgoing;
            blocked = from.blocked;
            blockedBy = from.blockedBy;
            presence.putAll(from.presence);
            lastIds.putAll(from.lastIds);
            awaitingHistory.addAll(from.awaitingHistory);
        }
    }

    private volatile State visible = new State();
    // A successful send may return only the status. The next complete outgoing list supplies the IDs.
    private final Set<String> unlistedOutgoing = new HashSet<>();
    // A late push after a removal must not restore a resolved request or an old membership.
    private final LinkedHashSet<Long> resolvedRequests = new LinkedHashSet<>();
    private final LinkedHashSet<Long> resolvedInvites = new LinkedHashSet<>();
    private final LinkedHashSet<String> removedGroups = new LinkedHashSet<>();
    private final LinkedHashSet<String> removedDirects = new LinkedHashSet<>();
    private Refresh active;
    private boolean closed;

    @Override
    public synchronized void close() {
        closed = true;
        active = null;
        unlistedOutgoing.clear();
        resolvedRequests.clear();
        resolvedInvites.clear();
        removedGroups.clear();
        removedDirects.clear();
        visible = new State();
    }

    public List<Conversation> conversations() { return visible.conversations; }
    public List<Group> groups() { return visible.groups; }
    public Group group(String id) {
        if (id == null) return null;
        for (Group group : visible.groups) if (group.id().equals(id)) return group;
        return null;
    }

    public List<GroupInvite> invites() { return visible.invites; }
    public List<Friend> friends() { return visible.friends; }
    public List<FriendRequest> incoming() { return visible.incoming; }
    public List<FriendRequest> outgoing() { return visible.outgoing; }
    public List<Friend> blocked() { return visible.blocked; }
    public Set<String> blockedBy() { return visible.blockedBy; }
    public Presence presence(String user) { return visible.presence.get(user); }

    synchronized void sentRequest(String user) {
        if (!closed && visible.friends.stream().noneMatch(friend -> friend.id().equals(user))) unlistedOutgoing.add(user);
    }

    synchronized boolean hasOutgoing(String user) {
        if (unlistedOutgoing.contains(user)) return true;
        for (FriendRequest request : visible.outgoing) if (request.targetId().equals(user)) return true;
        return false;
    }

    synchronized boolean hasUnlistedOutgoing() {
        return !unlistedOutgoing.isEmpty();
    }

    /** Stable partition on one roster revision. Repeated menu frames reuse the immutable list. */
    public List<Friend> friendsOnlineFirst(String self, boolean connected) {
        FriendOrder order = visible.ordered;
        if (order != null && order.connected() == connected && Objects.equals(order.self(), self)) return order.rows();
        synchronized (this) {
            State state = visible;
            List<Friend> online = new ArrayList<>(state.friends.size());
            List<Friend> offline = new ArrayList<>();
            for (Friend friend : state.friends) {
                String id = friend.id();
                Presence presence = state.presence.get(id);
                boolean active = !id.isBlank() && (id.equals(self) ? connected : presence != null && presence.online());
                (active ? online : offline).add(friend);
            }
            online.addAll(offline);
            state.ordered = new FriendOrder(self, connected, List.copyOf(online));
            return state.ordered.rows();
        }
    }

    public synchronized Refresh beginRefresh(boolean full) {
        if (active != null) throw new IllegalStateException("Overlapping messenger roster requests");
        State next = full ? new State() : new State(visible);
        // Older bootstrap responses omit outgoing. Only an explicit list can replace it.
        if (full) next.outgoing = visible.outgoing;
        return active = new Refresh(next);
    }

    public final class Refresh implements AutoCloseable {
        private final State next;
        private final List<Consumer<State>> changes = new ArrayList<>();
        private boolean receivedOutgoing;

        private Refresh(State next) { this.next = next; }

        public void friends(List<Friend> friends) { next.friends = List.copyOf(friends); }
        public void requests(List<FriendRequest> incoming, List<FriendRequest> outgoing) {
            next.incoming = List.copyOf(incoming);
            if (outgoing != null) {
                next.outgoing = List.copyOf(outgoing);
                receivedOutgoing = true;
            }
        }
        public void blocked(List<Friend> blocked) { next.blocked = List.copyOf(blocked); }
        public void blockedBy(Set<String> users) { next.blockedBy = Set.copyOf(users); }
        public void conversations(List<Conversation> chats) { next.conversations = List.copyOf(chats); }
        public void groups(List<Group> groups, List<GroupInvite> invites) {
            next.groups = List.copyOf(groups);
            next.invites = List.copyOf(invites);
        }
        public void presence(Map<String, Presence> players) { next.presence.putAll(players); }
        public void members(Map<String, MemberPresence> members) { applyMembers(next, members); }
        public void lastMessageId(String chat, long id) {
            next.awaitingHistory.remove(chat);
            if (id > 0L) next.lastIds.put(chat, id);
            else next.lastIds.remove(chat);
        }

        // Only a complete, parsed direct roster can revoke a conversation. Blocking also emits
        // "friend: removed" to the initiator, but the server keeps that conversation readable.
        List<String> commitConversations() {
            synchronized (ChatRoster.this) {
                if (closed) return List.of();
                if (active != this) throw new IllegalStateException("Roster refresh is closed");
                Set<String> retained = new HashSet<>();
                for (Conversation chat : next.conversations) retained.add(chat.id());
                List<String> departed = new ArrayList<>();
                for (Conversation chat : visible.conversations) {
                    if (!retained.contains(chat.id())) departed.add(chat.id());
                }
                commit();
                for (String id : departed) {
                    remember(removedDirects, id);
                    visible.lastIds.remove(id);
                    visible.awaitingHistory.remove(id);
                }
                removedDirects.removeAll(retained);
                return departed;
            }
        }

        public void commit() {
            synchronized (ChatRoster.this) {
                if (closed) return;
                if (active != this) throw new IllegalStateException("Roster refresh is closed");
                changes.forEach(change -> change.accept(next));
                if (receivedOutgoing) unlistedOutgoing.clear();
                if (!removedGroups.isEmpty()) next.groups.forEach(group -> removedGroups.remove(group.id()));
                visible = next;
                active = null;
                changes.clear();
            }
        }

        @Override public void close() {
            synchronized (ChatRoster.this) {
                if (active == this) active = null;
            }
        }
    }

    private synchronized void apply(Consumer<State> change) {
        if (closed) return;
        change.accept(visible);
        if (active != null) active.changes.add(change);
    }

    public void setPresence(String user, boolean online, ServerInfo server) {
        Presence info = new Presence(online, server);
        apply(state -> state.setPresence(user, info));
    }

    public synchronized void addFriend(Friend friend, boolean online) {
        unlistedOutgoing.remove(friend.id());
        apply(state -> {
            String user = friend.id();
            Presence previous = state.presence.get(user);
            state.presence.put(user, new Presence(online, previous == null ? null : previous.server()));
            List<Friend> next = new ArrayList<>(without(state.friends, existing -> existing.id().equals(user)));
            next.add(friend);
            next.sort(Comparator.comparing(item -> item.username().toLowerCase(Locale.ROOT)));
            state.friends = List.copyOf(next);
            state.ordered = null;
            state.outgoing = without(state.outgoing, request -> request.targetId().equals(user));
            state.incoming = without(state.incoming, request -> request.requesterId().equals(user));
        });
    }

    public void removeFriend(String user) {
        apply(state -> {
            if (state.groups.stream().noneMatch(group -> group.member(user) != null)) state.presence.remove(user);
            state.friends = without(state.friends, friend -> friend.id().equals(user));
            state.ordered = null;
        });
    }

    public void setBlockedBy(String user, boolean blocked) {
        apply(state -> {
            Set<String> next = new HashSet<>(state.blockedBy);
            if (blocked) next.add(user);
            else next.remove(user);
            state.blockedBy = Set.copyOf(next);
        });
    }

    public void unblock(String user) {
        apply(state -> state.blocked = without(state.blocked, friend -> friend.id().equals(user)));
    }

    private static <T> void remember(LinkedHashSet<T> recent, T id) {
        recent.add(id);
        if (recent.size() > 128) recent.removeFirst();
    }

    public synchronized boolean addRequest(FriendRequest request) {
        if (closed || resolvedRequests.contains(request.id())) return false;
        boolean fresh = visible.incoming.stream().noneMatch(row -> row.id() == request.id());
        // Even a duplicate must survive an older HTTP response that omitted the row.
        apply(state -> state.incoming = first(state.incoming, request, item -> item.id() == request.id()));
        return fresh;
    }

    public synchronized void removeRequest(long id) {
        if (closed) return;
        remember(resolvedRequests, id);
        apply(state -> {
            state.incoming = without(state.incoming, request -> request.id() == id);
            state.outgoing = without(state.outgoing, request -> request.id() == id);
        });
    }

    public synchronized boolean addInvite(GroupInvite invite) {
        if (closed || resolvedInvites.contains(invite.id())) return false;
        boolean fresh = visible.invites.stream().noneMatch(row -> row.id() == invite.id());
        apply(state -> state.invites = first(state.invites, invite, item -> item.id() == invite.id()));
        return fresh;
    }

    public synchronized void removeInvite(long id) {
        if (closed) return;
        remember(resolvedInvites, id);
        apply(state -> state.invites = without(state.invites, invite -> invite.id() == id));
    }

    private static void applyMembers(State state, Map<String, MemberPresence> members) {
        members.forEach((id, info) -> state.setPresence(id, info.merge(state.presence.get(id))));
    }

    public synchronized void upsertGroup(Group group, Map<String, MemberPresence> members) {
        removedGroups.remove(group.id());
        apply(state -> {
            applyMembers(state, members);
            List<Group> next = new ArrayList<>(state.groups);
            for (int i = 0; i < next.size(); i++) {
                Group old = next.get(i);
                if (!old.id().equals(group.id())) continue;
                next.set(i, new Group(group.id(), group.name(), group.ownerId(), group.members(),
                        old.lastSender(), old.lastText(), old.lastCreatedAt(), old.unreadCount()));
                state.groups = List.copyOf(next);
                return;
            }
            next.addFirst(group);
            state.groups = List.copyOf(next);
        });
    }

    synchronized boolean removedConversation(String chat) {
        return removedGroups.contains(chat) || removedDirects.contains(chat);
    }

    public synchronized void removeGroup(String chat) {
        if (closed) return;
        remember(removedGroups, chat);
        apply(state -> {
            state.groups = without(state.groups, group -> group.id().equals(chat));
            state.lastIds.remove(chat);
            state.awaitingHistory.remove(chat);
        });
    }

    public void clearUnread(String chat) {
        apply(state -> {
            for (Conversation old : state.conversations) {
                if (!old.id().equals(chat) || old.unreadCount() == 0) continue;
                state.conversations = replace(state.conversations, old, new Conversation(chat, old.participantId(),
                        old.username(), old.lastText(), old.lastCreatedAt(), 0));
                return;
            }
            for (Group old : state.groups) {
                if (!old.id().equals(chat) || old.unreadCount() == 0) continue;
                state.groups = replace(state.groups, old, new Group(chat, old.name(), old.ownerId(), old.members(),
                        old.lastSender(), old.lastText(), old.lastCreatedAt(), 0));
                return;
            }
        });
    }

    /** Recheck the target on replay so a delayed snapshot with a newer preview keeps it. */
    public void revisePreview(String chat, long id, Message previous, Message preview) {
        apply(state -> {
            Long lastId = state.lastIds.get(chat);
            if (lastId != null && lastId != id) return;
            if (lastId == null && (previous == null || previous.id() != id)) return;
            replacePreview(state, chat, lastId == null ? previous : null, preview);
        });
    }

    /** A delete can arrive while the first history page is still in flight. */
    synchronized void historyLoaded(String chat, List<Message> history) {
        if (!visible.awaitingHistory.remove(chat) || history.isEmpty()) return;
        replacePreview(visible, chat, null, history.getLast());
    }

    private static void replacePreview(State state, String chat, Message expected, Message preview) {
        String text = preview == null ? "" : preview.text();
        long time = preview == null ? 0L : preview.createdAt();
        for (Conversation old : state.conversations) {
            if (!old.id().equals(chat)) continue;
            if (!matchesPreview(expected, old.lastCreatedAt(), old.lastText())) return;
            state.conversations = replace(state.conversations, old, new Conversation(chat, old.participantId(),
                    old.username(), text, time, old.unreadCount()));
            setPreviewId(state, chat, preview);
            return;
        }
        for (Group old : state.groups) {
            if (!old.id().equals(chat)) continue;
            if (!matchesPreview(expected, old.lastCreatedAt(), old.lastText())) return;
            state.groups = replace(state.groups, old, new Group(chat, old.name(), old.ownerId(), old.members(),
                    preview == null ? null : preview.senderUsername(), text, time, old.unreadCount()));
            setPreviewId(state, chat, preview);
            return;
        }
    }

    private static void setPreviewId(State state, String chat, Message preview) {
        if (preview == null) {
            state.lastIds.remove(chat);
            state.awaitingHistory.add(chat);
        } else {
            state.lastIds.put(chat, preview.id());
            state.awaitingHistory.remove(chat);
        }
    }

    private static boolean matchesPreview(Message expected, long time, String text) {
        return expected == null || (expected.createdAt() == time && expected.text().equals(text));
    }

    public synchronized boolean message(String chat, Message message, int unread) {
        if (closed) return false;
        boolean known = message(visible, chat, message, unread);
        if (active != null) active.changes.add(state -> message(state, chat, message, unread));
        return known;
    }

    private static boolean message(State state, String chat, Message message, int unread) {
        for (Conversation old : state.conversations) {
            if (!old.id().equals(chat)) continue;
            if (isNew(state, chat, message, old.lastCreatedAt(), old.lastText())) {
                state.conversations = first(state.conversations, new Conversation(chat, old.participantId(), old.username(),
                        message.text(), message.createdAt(), old.unreadCount() + unread), item -> item.id().equals(chat));
            }
            return true;
        }
        for (Group old : state.groups) {
            if (!old.id().equals(chat)) continue;
            if (isNew(state, chat, message, old.lastCreatedAt(), old.lastText())) {
                state.groups = first(state.groups, new Group(chat, old.name(), old.ownerId(), old.members(),
                        message.senderUsername(), message.text(), message.createdAt(), old.unreadCount() + unread),
                        item -> item.id().equals(chat));
            }
            return true;
        }
        return false;
    }

    private static boolean isNew(State state, String chat, Message message, long lastTime, String lastText) {
        Long lastId = state.lastIds.get(chat);
        if (lastId != null) {
            if (message.id() <= lastId) return false;
        } else if (message.createdAt() < lastTime || (message.createdAt() == lastTime && message.text().equals(lastText))) {
            return false; // Older API versions may omit the last message ID.
        }
        setPreviewId(state, chat, message);
        return true;
    }

    private static <T> List<T> replace(List<T> source, T old, T item) {
        List<T> next = new ArrayList<>(source);
        next.set(next.indexOf(old), item);
        return List.copyOf(next);
    }

    private static <T> List<T> first(List<T> source, T item, Predicate<T> match) {
        List<T> next = new ArrayList<>(source.size() + 1);
        next.add(item);
        for (T row : source) if (!match.test(row)) next.add(row);
        return List.copyOf(next);
    }

    private static <T> List<T> without(List<T> source, Predicate<T> remove) {
        List<T> next = new ArrayList<>(source);
        next.removeIf(remove);
        return List.copyOf(next);
    }
}
