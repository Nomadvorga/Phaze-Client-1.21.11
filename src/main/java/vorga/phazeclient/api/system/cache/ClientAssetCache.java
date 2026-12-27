package vorga.phazeclient.api.system.cache;

import vorga.phazeclient.api.system.logging.FailureNotice;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class ClientAssetCache {
    private static final StartupCache INSTANCE = new StartupCache(
            FabricLoader.getInstance().getGameDir().resolve("Phaze/cache"), fingerprint());

    private ClientAssetCache() { }
    public static StartupCache get() { return INSTANCE; }

    private static String fingerprint() {
        try (InputStream stream = ClientAssetCache.class.getResourceAsStream("/phaze/startup-fingerprint.txt")) {
            if (stream != null) {
                String value = new String(stream.readAllBytes(), StandardCharsets.UTF_8).trim();
                if (value.matches("[0-9a-f]{64}")) return value;
            }
        } catch (IOException | SecurityException failure) { FailureNotice.CACHE_FINGERPRINT.warnOnce(failure); }
        return "unstamped-" + java.util.UUID.randomUUID();
    }
}
