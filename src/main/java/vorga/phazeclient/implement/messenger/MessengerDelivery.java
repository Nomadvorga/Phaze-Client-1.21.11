package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import vorga.phazeclient.implement.messenger.MessengerSession.Post;
import vorga.phazeclient.implement.messenger.model.Message;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static vorga.phazeclient.implement.messenger.MessengerPayloads.messageOf;
import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;
import static vorga.phazeclient.implement.messenger.MessengerSync.messagesPath;
import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;

/** Serial HTTP writes and their reconciliation with concurrent stream events. */
public final class MessengerDelivery implements AutoCloseable {
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final ChatRoster roster;
    private final MessageStore messages;
    private final Consumer<String> status;
    private final BiConsumer<String, Post> refreshUnknown;

    // Guarded by messages. Only one POST can be running, even during paged history loads.
    private final Set<Write> groupWrites = new HashSet<>();
    private Write sending;
    private boolean closed;

    public MessengerDelivery(MessengerSession session, MessengerRequests requests, ChatRoster roster,
                             MessageStore messages, Consumer<String> status, BiConsumer<String, Post> refreshUnknown) {
        this.session = session;
        this.requests = requests;
        this.roster = roster;
        this.messages = messages;
        this.status = status;
        this.refreshUnknown = refreshUnknown;
    }

    public void send(String chat, String text, JsonObject attachment, Consumer<Boolean> completion) {
        if (chat == null || chat.isBlank() || text == null || text.isBlank()) {
            complete(completion, false);
            return;
        }
        Write write = new Write(chat);
        requests.submitSend(write.finish(completion), () -> {
            JsonObject body = payload(text, attachment);
            body.addProperty("clientMessageId", UUID.randomUUID().toString());
            synchronized (messages) {
                if (!write.currentLocked()) return false;
                sending = write;
            }
            Post post = session.post(messagesPath(chat), body.toString());
            if (post.result().status() != 201 && post.result().status() != 200) {
                post.reportFailure("Send failed");
                return false;
            }
            Message message = post.decode("Send failed", root -> messageOf(root.getAsJsonObject("message")));
            if (message == null) return false;
            write.apply(post, () -> {
                if (!write.deleted.contains(message.id())) append(chat, message, 0, post);
                status.accept("Online");
            });
            return true;
        });
    }

    private static JsonObject payload(String text, JsonObject attachment) {
        JsonObject body = new JsonObject();
        body.addProperty("text", text.strip());
        if (attachment != null) body.add("attachment", attachment);
        return body;
    }

    public void editPoint(String chat, long id, String text, JsonObject attachment, Consumer<Boolean> completion) {
        if (chat == null || chat.isBlank() || id <= 0L || attachment == null || text == null || text.isBlank()) {
            complete(completion, false);
            return;
        }
        Write write = new Write(chat);
        requests.submit("Edit failed", write.finish(completion), () -> {
            if (!write.current()) return false;
            Post post = session.post(messagesPath(chat) + "/" + id + "/point", payload(text, attachment).toString());
            if (post.result().status() != 200) {
                post.reportFailure("Edit failed");
                return false;
            }
            Message edited = post.decode("Edit failed", root -> messageOf(root.getAsJsonObject("message")));
            if (edited == null) return false;
            write.apply(post, () -> change(chat, edited.id(), edited));
            return true;
        });
    }

    public void deletePoint(String chat, long id, Consumer<Boolean> completion) {
        if (chat == null || chat.isBlank() || id <= 0L) {
            complete(completion, false);
            return;
        }
        Write write = new Write(chat);
        requests.submit("Delete failed", write.finish(completion), () -> {
            if (!write.current()) return false;
            Post post = session.post(messagesPath(chat) + "/" + id + "/delete", "{}");
            if (post.result().status() != 200) {
                post.reportFailure("Delete failed");
                return false;
            }
            write.apply(post, () -> change(chat, id, null));
            return true;
        });
    }

    /** Only a fresh SSE message can trigger a read receipt or notice. */
    public boolean receive(String chat, Message message, int unread) {
        return append(chat, message, unread, null);
    }

    private boolean append(String chat, Message message, int unread, Post source) {
        boolean known;
        synchronized (messages) {
            if (closed || roster.removedConversation(chat) || !messages.append(chat, message)) return false;
            known = GLOBAL_CONVERSATION_ID.equals(chat) || roster.message(chat, message, unread);
        }
        if (!known) refreshUnknown.accept(chat, source);
        return true;
    }

    public void onUpdate(String chat, JsonObject message) {
        if (message == null || !message.has("id")) return;
        Message edited = messageOf(message);
        change(chat, edited.id(), edited);
    }

    public void onDelete(String chat, long id) {
        change(chat, id, null);
    }

    /** Edits and deletes from both transports must advance the history and preview together. */
    private void change(String chat, long id, Message edited) {
        synchronized (messages) {
            if (closed || roster.removedConversation(chat) || (edited != null && messages.isDeleted(chat, id))) return;
            List<Message> before = messages.get(chat);
            if (edited == null) {
                // The stream may have echoed and deleted our message before the POST returns its ID.
                if (sending != null && sending.chat.equals(chat)) sending.deleted.add(id);
                messages.delete(chat, id);
            } else {
                messages.edit(chat, edited);
            }
            if (GLOBAL_CONVERSATION_ID.equals(chat)) return;
            Message previous = before.isEmpty() ? null : before.getLast();
            List<Message> after = messages.get(chat);
            Message preview = edited != null || after.isEmpty() ? edited : after.getLast();
            roster.revisePreview(chat, id, previous, preview);
        }
    }

    public void removeGroup(String chat) {
        synchronized (messages) {
            groupWrites.removeIf(write -> write.chat.equals(chat));
            messages.removeConversation(chat);
            roster.removeGroup(chat);
        }
    }

    @Override public void close() {
        synchronized (messages) {
            closed = true;
            groupWrites.clear();
            sending = null;
        }
    }

    // Track identity from enqueue through completion. Rejoining the same group cannot revive old writes.
    private final class Write {
        final String chat;
        final boolean group;
        final Set<Long> deleted = new HashSet<>();

        Write(String chat) {
            this.chat = chat;
            synchronized (messages) {
                group = !closed && !GLOBAL_CONVERSATION_ID.equals(chat) && member();
                if (group) groupWrites.add(this);
            }
        }

        private boolean member() {
            return roster.groups().stream().anyMatch(row -> row.id().equals(chat));
        }

        boolean current() {
            synchronized (messages) {
                return currentLocked();
            }
        }

        private boolean currentLocked() {
            return !closed && !roster.removedConversation(chat) && (!group || (groupWrites.contains(this) && member()));
        }

        // A valid server ACK completes successfully even if publication is no longer allowed.
        void apply(Post post, Runnable mutation) {
            post.apply(() -> {
                synchronized (messages) {
                    if (currentLocked()) mutation.run();
                }
            });
        }

        Consumer<Boolean> finish(Consumer<Boolean> completion) {
            return success -> {
                synchronized (messages) {
                    if (group) groupWrites.remove(this);
                    if (sending == this) sending = null;
                }
                complete(completion, success);
            };
        }
    }
}
