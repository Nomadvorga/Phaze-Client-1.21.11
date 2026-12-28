package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;

/** Tracks the latest local choice independently of the last server-confirmed value. */
public final class MessengerPrivacy implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final Object privacyLock = new Object();
    private volatile boolean shareServer;
    private boolean confirmedShareServer;
    private long privacyVersion;
    private long settledPrivacyVersion;
    private boolean closed;

    @Override
    public void close() {
        synchronized (privacyLock) {
            closed = true;
            settledPrivacyVersion = privacyVersion;
            shareServer = confirmedShareServer = false;
        }
    }

    public MessengerPrivacy(MessengerSession session, MessengerRequests requests) {
        this.session = session;
        this.requests = requests;
    }

    public boolean sharing() {
        return shareServer;
    }

    public void acceptSnapshot(JsonObject root) {
        acceptPrivacySnapshot(privacyValue(root));
    }

    public void setShareServer(boolean share, Consumer<Boolean> completion) {
        // Register the UI callback after unlocking: a stopped worker may reject inline.
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        synchronized (privacyLock) {
            if (closed) {
                result.complete(false);
            } else {
                long version = ++privacyVersion;
                shareServer = share;
                // Enqueue in tap order. A cancelled, failed or stale write only retires its optimistic value.
                requests.submit("Privacy update failed", success -> {
                    settle(version, null);
                    result.complete(success);
                }, () -> savePrivacy(share, version));
            }
        }
        result.thenAccept(success -> complete(completion, success));
    }

    private void settle(long version, Boolean acknowledged) {
        synchronized (privacyLock) {
            if (version <= settledPrivacyVersion) return;
            settledPrivacyVersion = version;
            if (acknowledged != null) confirmedShareServer = acknowledged;
            if (version == privacyVersion) shareServer = confirmedShareServer;
        }
    }

    private boolean savePrivacy(boolean share, long version) {
        JsonObject body = new JsonObject();
        body.addProperty("shareServer", share);
        var post = session.post("/api/chat/me/privacy", body.toString());
        HttpResult result = post.result();
        Boolean saved = privacyValue(result);
        if (saved != null) {
            post.apply(() -> settle(version, saved));
            return saved == share;
        }
        if (result.status() == 200 || result.status() == 408 || result.status() >= 500) {
            requests.post(() -> {
                synchronized (privacyLock) {
                    if (closed || privacyVersion != version) return;
                }
                if (!post.isCurrent()) return;
                Boolean snapshot = privacyValue(session.request("GET", "/api/chat/bootstrap?history=none", null));
                post.apply(() -> acceptPrivacySnapshot(snapshot));
            });
        }
        return false;
    }

    private static Boolean privacyValue(HttpResult result) {
        if (result.status() != 200) return null;
        try {
            return privacyValue(JsonParser.parseString(result.body()).getAsJsonObject());
        } catch (RuntimeException malformed) {
            LOG.debug("Messenger privacy response could not be parsed", malformed);
            return null;
        }
    }

    private static Boolean privacyValue(JsonObject root) {
        JsonElement privacy = root.get("privacy");
        if (privacy == null || !privacy.isJsonObject()) return null;
        JsonElement value = privacy.getAsJsonObject().get("shareServer");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return null;
        return value.getAsBoolean();
    }

    private void acceptPrivacySnapshot(Boolean saved) {
        if (saved == null) return;
        synchronized (privacyLock) {
            if (closed) return;
            confirmedShareServer = saved;
            if (privacyVersion == settledPrivacyVersion) shareServer = saved;
        }
    }
}
