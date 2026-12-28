package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** A response from the previous world must never repopulate the new world's teammate list. */
public final class MessengerTeammates {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private final MessengerSession session;
    private final MessengerRequests requests;
    private long generation;
    private boolean inFlight;
    private volatile Set<String> names = Set.of();

    public MessengerTeammates(MessengerSession session, MessengerRequests requests) {
        this.session = session;
        this.requests = requests;
    }

    public Set<String> names() {
        return names;
    }

    public synchronized void clear() {
        generation++;
        inFlight = false;
        names = Set.of();
    }

    public synchronized void refresh() {
        if (inFlight) return;
        long requested = generation;
        inFlight = requests.post(() -> load(requested));
    }

    private void load(long requested) {
        synchronized (this) {
            if (requested != generation) return;
        }
        try {
            if (!session.ensure()) return;
            MessengerSession.Login login = session.generation();
            HttpResult response = session.get(login, "/api/chat/teammates");
            if (response.status() != 200) return;
            Set<String> next = new HashSet<>();
            for (JsonElement element : JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("usernames")) {
                next.add(element.getAsString().toLowerCase(Locale.ROOT));
            }
            Set<String> result = Set.copyOf(next);
            session.publish(login, () -> {
                synchronized (this) {
                    if (requested == generation) names = result;
                }
            });
        } catch (RuntimeException malformed) {
            LOG.debug("Teammates response could not be parsed", malformed);
        } finally {
            synchronized (this) {
                if (requested == generation) inFlight = false;
            }
        }
    }
}
