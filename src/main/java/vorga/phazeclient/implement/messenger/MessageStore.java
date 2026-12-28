package vorga.phazeclient.implement.messenger;

import vorga.phazeclient.implement.messenger.model.Message;
import vorga.phazeclient.implement.messenger.model.SharedPoint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;

/**
 * Each read returns an immutable snapshot. The IO worker fetches history outside the lock,
 * while stream events are visible immediately and replayed over the pending response.
 */
public final class MessageStore implements AutoCloseable {
    public static final int HISTORY_LIMIT = 100;
    private static final int MAX_SHARED_POINTS = 300;
    private final Map<String, List<Message>> messages = new HashMap<>();
    private final Set<String> loaded = new HashSet<>();
    // SSE can repeat the original frame after a delete (even before the HTTP echo).
    // Keep only a bounded window, independent of the number of conversations.
    private record Deleted(String chat, long id) {}
    private final LinkedHashSet<Deleted> deleted = new LinkedHashSet<>();
    private List<SharedPoint> points;
    private volatile int version;
    private Refresh active;
    private boolean closed;

    @Override
    public synchronized void close() {
        closed = true;
        active = null;
        loaded.clear();
        deleted.clear();
        messages.clear();
        points = null;
        version++;
    }

    public synchronized List<Message> get(String conversationId) {
        return messages.getOrDefault(conversationId, List.of());
    }

    public synchronized boolean hasHistory(String conversationId) {
        return loaded.contains(conversationId);
    }

    public int version() {
        return version;
    }

    public synchronized List<SharedPoint> sharedPoints() {
        if (points != null) return points;
        List<SharedPoint> next = new ArrayList<>();
        messages.forEach((conversationId, rows) -> {
            if (GLOBAL_CONVERSATION_ID.equals(conversationId)) return;
            for (Message message : rows) {
                if (message.attachment() != null && message.attachment().isPoint()) {
                    next.add(new SharedPoint(conversationId, message));
                }
            }
        });
        next.sort(Comparator.comparingLong((SharedPoint point) -> point.message().id()).reversed());
        points = List.copyOf(next.subList(0, Math.min(MAX_SHARED_POINTS, next.size())));
        return points;
    }

    /** The HTTP acknowledgement and SSE echo can arrive in either order. Only the first is fresh. */
    public synchronized boolean append(String conversationId, Message message) {
        List<Message> current = get(conversationId);
        if (closed || isDeleted(conversationId, message.id())) return false;
        int index = current.size();
        while (index > 0 && current.get(index - 1).id() > message.id()) index--;
        if (index > 0 && current.get(index - 1).id() == message.id()) return false;
        if (current.size() == HISTORY_LIMIT && index == 0) return false;
        List<Message> next = new ArrayList<>(current);
        next.add(index, message);
        publish(conversationId, next);
        if (active != null) active.record(conversationId, message.id(), message, true);
        return true;
    }

    synchronized boolean isDeleted(String conversationId, long id) {
        return !deleted.isEmpty() && deleted.contains(new Deleted(conversationId, id));
    }

    public synchronized void edit(String conversationId, Message message) {
        if (!closed && !isDeleted(conversationId, message.id())) change(conversationId, message.id(), message);
    }

    public synchronized void delete(String conversationId, long messageId) {
        if (closed) return;
        deleted.add(new Deleted(conversationId, messageId));
        if (deleted.size() > HISTORY_LIMIT) deleted.removeFirst();
        change(conversationId, messageId, null);
    }

    private void change(String conversationId, long messageId, Message replacement) {
        // The message may only exist in the not-yet-delivered history page.
        if (active != null) active.record(conversationId, messageId, replacement, false);
        List<Message> current = get(conversationId);
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i).id() != messageId) continue;
            List<Message> next = new ArrayList<>(current);
            if (replacement == null) next.remove(i);
            else next.set(i, replacement);
            publish(conversationId, next);
            return;
        }
    }

    public synchronized void removeConversation(String conversationId) {
        if (active != null) active.removed.add(conversationId);
        loaded.remove(conversationId);
        if (messages.remove(conversationId) != null) {
            points = null;
            version++;
        }
    }

    private void publish(String conversationId, List<Message> rows) {
        int first = Math.max(0, rows.size() - HISTORY_LIMIT);
        List<Message> snapshot = List.copyOf(rows.subList(first, rows.size()));
        if (snapshot.equals(messages.put(conversationId, snapshot))) return;
        if (!GLOBAL_CONVERSATION_ID.equals(conversationId)) points = null;
        version++;
    }

    /** All history requests run on the service's single IO worker. Closing discards the event journal on failure. */
    public synchronized Refresh beginRefresh() {
        if (active != null) throw new IllegalStateException("Messenger history refresh already active");
        return active = new Refresh();
    }

    private record Change(Message value, boolean inserted) {}

    public final class Refresh implements AutoCloseable {
        private final Map<String, Map<Long, Change>> changes = new HashMap<>();
        private final Set<String> removed = new HashSet<>();

        private Refresh() {}

        private void record(String conversationId, long id, Message value, boolean inserted) {
            Map<Long, Change> pending = changes.computeIfAbsent(conversationId, ignored -> new HashMap<>());
            Change previous = pending.get(id);
            pending.put(id, new Change(value, inserted || (previous != null && previous.inserted())));
        }

        public boolean isRemoved(String conversationId) {
            synchronized (MessageStore.this) {
                return removed.contains(conversationId);
            }
        }

        public void install(String conversationId, List<Message> history) {
            synchronized (MessageStore.this) {
                if (closed || active != this || removed.contains(conversationId)) return;
                // The API paginates with before=<id>, including global history without a sequence.
                Map<Long, Message> merged = new TreeMap<>();
                for (Message message : history) {
                    if (!isDeleted(conversationId, message.id())) merged.put(message.id(), message);
                }
                changes.getOrDefault(conversationId, Map.of()).forEach((id, change) -> {
                    if (change.value() == null) merged.remove(id);
                    else if (change.inserted() || merged.containsKey(id)) merged.put(id, change.value());
                });
                loaded.add(conversationId);
                publish(conversationId, new ArrayList<>(merged.values()));
            }
        }

        /** Prune only after a successful bootstrap. Keep conversations discovered by the stream meanwhile. */
        public void retainConversations(Set<String> ids) {
            synchronized (MessageStore.this) {
                if (active != this) return;
                for (String id : List.copyOf(messages.keySet())) {
                    if (!GLOBAL_CONVERSATION_ID.equals(id) && !ids.contains(id) && !changes.containsKey(id)) {
                        removeConversation(id);
                    }
                }
            }
        }

        @Override
        public void close() {
            synchronized (MessageStore.this) {
                if (active == this) active = null;
            }
        }
    }
}
