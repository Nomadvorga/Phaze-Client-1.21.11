package vorga.phazeclient.base.util;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSession.Account;

/** Resolve the game account only when the network worker needs a new session. */
final class MessengerAccount {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");

    private MessengerAccount() {}

    static Account current() {
        RemoteRulesService rules = RemoteRulesService.getInstance();
        String base = rules.getApiBase();
        if (base == null || base.isBlank()) return null;
        return forIdentity(rules.getClientId(), chatUsername(), ChatIdentity.get());
    }

    static Account forIdentity(String clientId, String username, ChatIdentity identity) {
        return new Account(clientId, username, identity == null ? null : value -> {
            ChatIdentity.Proof signed = identity.sign(value, clientId, username);
            JsonObject proof = new JsonObject();
            proof.addProperty("challenge", value);
            proof.addProperty("deviceKey", signed.deviceKey());
            proof.addProperty("deviceSignature", signed.deviceSignature());
            proof.addProperty("machineKey", signed.machineKey());
            proof.addProperty("machineSignature", signed.machineSignature());
            return proof;
        });
    }

    private static String currentUsername() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            return client == null || client.getSession() == null ? "Player" : client.getSession().getUsername();
        } catch (RuntimeException | LinkageError unavailable) {
            LOG.debug("Messenger username unavailable", unavailable);
            return "Player";
        }
    }

    private static String chatUsername() {
        String name = currentUsername();
        if (name == null) return null;
        String trimmed = name.trim();
        return trimmed.matches("[A-Za-z0-9_]{1,16}") ? trimmed : null;
    }
}
