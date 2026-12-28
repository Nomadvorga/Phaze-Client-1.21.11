package vorga.phazeclient.base.util;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.UUID;

/** Compiled only with the three pinned v1.3 sources, never on the game's classpath. */
final class VersionPeer {
    static final boolean LEGACY = true;

    static MessengerService open(int port) throws Exception {
        RemoteRulesService.INSTANCE.port = port;
        // v1.3 has no injection constructor. Install an ephemeral identity before its first login.
        var identity = ChatIdentity.class.getDeclaredField("instance");
        identity.setAccessible(true);
        if (identity.get(null) == null) {
            var keys = KeyPairGenerator.getInstance("Ed25519");
            var constructor = ChatIdentity.class.getDeclaredConstructor(KeyPair.class, KeyPair.class);
            constructor.setAccessible(true);
            identity.set(null, constructor.newInstance(keys.generateKeyPair(), keys.generateKeyPair()));
        }
        var constructor = MessengerService.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    static boolean ready(MessengerService client) {
        return client.isConnected();
    }
}

final class RemoteRulesService {
    static final RemoteRulesService INSTANCE = new RemoteRulesService();
    private final String id = UUID.randomUUID().toString();
    int port;

    static RemoteRulesService getInstance() { return INSTANCE; }
    String getApiBase() { return "http://127.0.0.1:" + port; }
    String getClientId() { return id; }
    int getOnlineCount() { return 0; }
}

final class SkinAvatarService {
    private static final SkinAvatarService INSTANCE = new SkinAvatarService();

    static SkinAvatarService getInstance() { return INSTANCE; }
    void preload(Iterable<String> names) {}
}
