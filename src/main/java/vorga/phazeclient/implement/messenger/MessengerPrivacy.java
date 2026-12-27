package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;

import java.util.function.Consumer;

import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;

/** Tracks the latest local choice independently of the last server-confirmed value. */
public final class MessengerPrivacy {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final Object privacyLock = new Object();
    private volatile boolean shareServer;
    private boolean confirmedShareServer;
    private long privacyVersion;
    private long settledPrivacyVersion;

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
        synchronized (privacyLock) {
            long version = ++privacyVersion;
            shareServer = share;
            // Enqueue in tap order. The IO worker serializes acknowledgements and bootstrap reads.
            requests.submit("Privacy update failed", (Boolean acknowledged) -> {
                synchronized (privacyLock) {
                    if (version > settledPrivacyVersion) {
                        settledPrivacyVersion = version;
                        if (acknowledged != null) confirmedShareServer = acknowledged;
                        if (version == privacyVersion) shareServer = confirmedShareServer;
                    }
                }
                complete(completion, acknowledged != null && acknowledged == share);
            }, null, () -> savePrivacy(share, version));
        }
    }

    private Boolean savePrivacy(boolean share, long version) {
        JsonObject body = new JsonObject();
        body.addProperty("shareServer", share);
        HttpResult result = session.request("POST", "/api/chat/me/privacy", body.toString());
        Boolean saved = privacyValue(result);
        if (saved == null && (result.status() == 200 || result.status() == 408 || result.status() >= 500)) {
            requests.post(() -> {
                synchronized (privacyLock) {
                    if (privacyVersion != version) return;
                }
                HttpResult snapshot = session.request("GET", "/api/chat/bootstrap?history=none", null);
                acceptPrivacySnapshot(privacyValue(snapshot));
            });
        }
        return saved;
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
            confirmedShareServer = saved;
            if (privacyVersion == settledPrivacyVersion) shareServer = saved;
        }
    }
}
