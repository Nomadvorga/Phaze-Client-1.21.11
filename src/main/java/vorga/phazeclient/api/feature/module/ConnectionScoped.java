package vorga.phazeclient.api.feature.module;

/** Clears transient world data on the client thread at both JOIN and DISCONNECT, even when disabled. */
public interface ConnectionScoped {
    void resetConnectionState();

    /** Held inputs must also be released while the game window has no focus. */
    interface Input extends ConnectionScoped {}
}
