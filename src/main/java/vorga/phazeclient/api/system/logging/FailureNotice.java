package vorga.phazeclient.api.system.logging;

import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/** One warning per operation per run. Do not expose paths, server addresses or clipboard data. */
public enum FailureNotice {
    CACHE_READ, CACHE_WRITE, CACHE_CLEANUP, CACHE_TRIM, CACHE_FINGERPRINT, CACHE_ORDER,
    FONT_RESOURCE, FONT_DECODE, FONT_ENCODE, CHUNK_BORDERS, HEARTBEAT_STOP,
    SERVER_ICON_LOAD, SERVER_ICON_CLOSE, SCREENSHOT_CLEANUP, PACK_CLOSE, DISCORD_CLOSE,
    NETWORK_INTERFACES, NETWORK_ADAPTER, ITEM_LANGUAGE, SODIUM_FOG, SKIN_TEXTURE, SKIN_RESOURCE, SKIN_CAPTURE;

    private final AtomicBoolean reported = new AtomicBoolean();

    public void warnOnce(Throwable failure) {
        if (reported.compareAndSet(false, true)) {
            LoggerFactory.getLogger("Phaze").warn("{} failed ({}). Further warnings for this operation are suppressed.",
                    name(), failure.getClass().getSimpleName());
        }
    }
}
