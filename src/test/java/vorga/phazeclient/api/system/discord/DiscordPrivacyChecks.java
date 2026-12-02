package vorga.phazeclient.api.system.discord;

/** Runs the independent checks for the three privacy switches. */
public final class DiscordPrivacyChecks {
    private DiscordPrivacyChecks() { }

    public static void main(String[] args) throws Exception {
        DiscordServerPrivacyChecks.main(args);
        DiscordWorldPrivacyChecks.main(args);
        DiscordCoordinatePrivacyChecks.main(args);
    }
}
