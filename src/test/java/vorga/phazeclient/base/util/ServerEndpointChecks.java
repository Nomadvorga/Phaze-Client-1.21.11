package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.messenger.ChatWorld;

public final class ServerEndpointChecks {
    public static void main(String[] args) {
        check("  PLAY.Example.Org:25565 ", "play.example.org", "play.example.org");
        check("play.example.org:25566", "play.example.org", "play.example.org:25566");
        check("[2001:DB8::ABCD]:25566", "2001:db8::abcd", "[2001:db8::abcd]:25566");
        check("2001:db8::abcd", "2001:db8::abcd", "[2001:db8::abcd]");
        check("[::1]:25565", "::1", "[::1]");
        check("127.0.0.1:25566", "127.0.0.1", "127.0.0.1:25566");
        check("bad:65536", "", "");
        check(null, "", "");
        String legacy = ChatWorld.keyOf("example.org");
        if (!legacy.equals(key("example.org:25565")) || legacy.equals(key("example.org:25566"))) {
            throw new AssertionError("Default key must remain compatible and custom ports isolated");
        }
    }

    private static String key(String input) { return ChatWorld.keyOf(ServerEndpoint.parse(input).worldAddress()); }
    private static void check(String input, String host, String world) {
        if (!ServerEndpoint.parse(input).equals(new ServerEndpoint(host, world))) throw new AssertionError(input);
    }
}
