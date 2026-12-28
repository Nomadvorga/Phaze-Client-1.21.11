package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.MessengerSession.Post;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Message;

import java.util.List;
import java.util.function.Consumer;

import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;
import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;

/** Focus, history demand and read cursors share one lifetime. Only the visible chat is marked read. */
public final class MessengerConversations implements AutoCloseable {
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final MessengerSync sync;
    private final ChatRoster roster;
    private final MessageStore messages;
    private final ReadReceipts receipts;
    private final Consumer<String> status;
    private volatile String selectedConversation;
    private boolean closed;

    MessengerConversations(MessengerSession session, MessengerRequests requests, MessengerSync sync,
                           ChatRoster roster, MessageStore messages, Consumer<String> status) {
        this.session = session;
        this.requests = requests;
        this.sync = sync;
        this.roster = roster;
        this.messages = messages;
        this.status = status;
        receipts = requests.readReceipts(this::sendReadReceipt);
    }

    void retryPending() {
        receipts.retryPending();
    }

    synchronized void forget(String id) {
        if (id.equals(selectedConversation)) selectedConversation = null;
        receipts.forget(id);
    }

    @Override public synchronized void close() {
        closed = true;
        selectedConversation = null;
        receipts.close();
    }

    public String selected() {
        return selectedConversation;
    }

    public void select(String conversationId) {
        synchronized (this) {
            if (closed) return;
            if (conversationId != null && roster.removedConversation(conversationId)) return;
            selectedConversation = conversationId;
        }
        if (conversationId == null) return;
        if (!messages.hasHistory(conversationId)) {
            requests.post(() -> {
                if (!conversationId.equals(selectedConversation)) return;
                if (!messages.hasHistory(conversationId) && (!session.ensure() || !sync.loadMessages(conversationId))) return;
                markSelected(conversationId);
            });
        } else {
            markSelected(conversationId);
        }
    }

    synchronized void markSelected(String id) {
        if (id != null && id.equals(selectedConversation)) markRead(id);
    }

    public void markRead(String conversationId) {
        if (conversationId == null || GLOBAL_CONVERSATION_ID.equals(conversationId)) return;
        List<Message> list = messages.get(conversationId);
        long last = list.isEmpty() ? 0L : list.get(list.size() - 1).sequence();
        roster.clearUnread(conversationId);
        receipts.mark(conversationId, last);
    }

    private boolean sendReadReceipt(String conversationId, long sequence) {
        if (!session.ensure()) return false;
        JsonObject body = new JsonObject();
        body.addProperty("sequence", sequence);
        HttpResult result = session.request("POST", "/api/chat/conversations/" + conversationId + "/read", body.toString());
        return result.status() == 200 || result.status() == 204;
    }

    /** Resolve the direct conversation. Only its still-visible UI may select it and mark it read. */
    public void openConversation(String participantId, Consumer<String> completion) {
        if (participantId == null || participantId.isBlank()) {
            complete(completion, null);
            return;
        }
        requests.submit("Conversation unavailable", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("participantId", participantId);
            Post post = session.post("/api/chat/conversations", body.toString());
            if (post.result().status() != 201 && post.result().status() != 200) {
                post.reportFailure("Conversation unavailable");
                return null;
            }
            String id = post.decode("Conversation unavailable", root -> root.get("conversationId").getAsString());
            if (id == null || !post.isCurrent()) return null;
            Conversation chat = findConversation(id);
            if (chat == null && sync.refreshConversations()) chat = findConversation(id);
            if (chat == null || !participantId.equals(chat.participantId())) {
                post.apply(() -> status.accept("Conversation unavailable"));
                return null;
            }
            return post.isCurrent() ? id : null;
        });
    }

    void refreshUnknown(String conversationId, Post source) {
        requests.postCurrent(() -> {
            if (roster.removedConversation(conversationId) || (source != null && !source.isCurrent())) return;
            // A concurrent bootstrap may already have supplied the previously unknown chat.
            if (findConversation(conversationId) != null || roster.group(conversationId) != null) return;
            sync.refreshConversations();
            if (source == null || source.isCurrent()) sync.refreshGroups();
        });
    }

    private Conversation findConversation(String conversationId) {
        for (Conversation conversation : roster.conversations()) {
            if (conversation.id().equals(conversationId)) return conversation;
        }
        return null;
    }
}
