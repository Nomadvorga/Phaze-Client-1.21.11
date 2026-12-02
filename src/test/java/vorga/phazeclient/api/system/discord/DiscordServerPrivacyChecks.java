package vorga.phazeclient.api.system.discord;

import java.util.List;
import java.util.Map;

import static vorga.phazeclient.api.system.discord.DiscordPresenceRenderer.Mode;

/** Standalone offline checks; compile with the renderer using only javac/java. */
public final class DiscordServerPrivacyChecks {
    private static final Map<String, String> STALE_VALUES = Map.ofEntries(
            Map.entry("server", "private.example.test"),
            Map.entry("server_name", "Private friends server"),
            Map.entry("world_name", "Private save"),
            Map.entry("x", "-123"), Map.entry("y", "64"), Map.entry("z", "456"),
            Map.entry("player", "Alex"), Map.entry("fps", "144"));
    private static int checks;

    public static void main(String[] args) {
        serverTokensInEveryContext();
        bothLinesInEveryContext();
        explicitFallbacks();
        togglingExistingSnapshots();
        independentPrivacyFlags();
        System.out.println("Discord server privacy checks passed: " + checks);
    }

    private static void serverTokensInEveryContext() {
        for (Mode mode : Mode.values()) {
            for (Map<String, String> values : List.<Map<String, String>>of(Map.of(), STALE_VALUES,
                    Map.of("server", " ", "server_name", " "))) {
                var context = new DiscordPresenceRenderer.Context(mode, values);
                for (boolean enabled : new boolean[]{false, true}) {
                    var privacy = new DiscordPresenceRenderer.Privacy(enabled, true, true);
                    for (String token : new String[]{"server", "server_name"}) {
                        String expected = serverValue(token, context, enabled);
                        equal(render("[{" + token + "}]", context, privacy), "[" + expected + "]",
                                mode + " " + token + " enabled=" + enabled + " values=" + values);
                    }
                }
            }
        }
    }

    private static void bothLinesInEveryContext() {
        var templates = new DiscordPresenceRenderer.Templates(
                "menu details [{server}][{server_name}]", "menu state [{server_name}][{server}]",
                "solo details [{server}][{server_name}]", "solo state [{server_name}][{server}]",
                "multi details [{server}][{server_name}]", "multi state [{server_name}][{server}]");
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, STALE_VALUES);
            String prefix = switch (mode) {
                case MENU -> "menu";
                case SINGLEPLAYER -> "solo";
                case MULTIPLAYER -> "multi";
            };
            for (boolean server : new boolean[]{false, true}) {
                for (boolean world : new boolean[]{false, true}) {
                    for (boolean coordinates : new boolean[]{false, true}) {
                        var privacy = new DiscordPresenceRenderer.Privacy(server, world, coordinates);
                        var lines = DiscordPresenceRenderer.render(templates, context, privacy);
                        String address = serverValue("server", context, server);
                        String name = serverValue("server_name", context, server);
                        equal(lines.details(), prefix + " details [" + address + "][" + name + "]",
                                mode + " Details " + privacy);
                        equal(lines.state(), prefix + " state [" + name + "][" + address + "]",
                                mode + " State " + privacy);
                    }
                }
            }
        }
    }

    private static void explicitFallbacks() {
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, STALE_VALUES);
            var hidden = new DiscordPresenceRenderer.Privacy(false, true, true);
            equal(render("{server|typed address} / {server_name|typed name}", context, hidden),
                    "typed address / typed name", mode + " typed fallbacks override stale private values");
            equal(render("[{server|}][{server_name|}]", context, hidden), "[][]",
                    mode + " explicitly empty fallbacks");
            equal(render("{server|Multiplayer} / {server_name|Singleplayer}", context, hidden),
                    "Multiplayer / Singleplayer", mode + " explicitly typed mode labels remain allowed");
            equal(render("{server|$1\\path|literal} / {server_name|$2\\name}", context, hidden),
                    "$1\\path|literal / $2\\name", mode + " fallbacks remain literal");
            equal(render("{server}|{server_name}|{server|typed}|{server_name|name}", context, hidden),
                    "||typed|name", mode + " repeated tokens cannot restore a cached value");
            var templates = new DiscordPresenceRenderer.Templates(
                    "{server|details address} {server_name|details name}",
                    "{server_name|state name} {server|state address}",
                    "{server|details address} {server_name|details name}",
                    "{server_name|state name} {server|state address}",
                    "{server|details address} {server_name|details name}",
                    "{server_name|state name} {server|state address}");
            var lines = DiscordPresenceRenderer.render(templates, context, hidden);
            equal(lines.details(), "details address details name", mode + " Details explicit fallbacks");
            equal(lines.state(), "state name state address", mode + " State explicit fallbacks");
        }
        var context = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, STALE_VALUES);
        var visible = new DiscordPresenceRenderer.Privacy(true, false, false);
        equal(render("{server|fallback} / {server_name|fallback}", context, visible),
                "private.example.test / Private friends server", "permitted values still take priority");
        var absent = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, Map.of());
        equal(render("{server|missing address} / {server_name|missing name}", absent, visible),
                "missing address / missing name", "missing permitted values still use typed fallbacks");
    }

    private static void togglingExistingSnapshots() {
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, STALE_VALUES);
            for (boolean enabled : new boolean[]{true, false, true, false}) {
                var privacy = new DiscordPresenceRenderer.Privacy(enabled, false, false);
                equal(render("[{server}][{server_name}]", context, privacy),
                        "[" + serverValue("server", context, enabled) + "]["
                                + serverValue("server_name", context, enabled) + "]",
                        mode + " repeated on/off changes apply to the same snapshot: " + enabled);
            }
        }
        var menu = new DiscordPresenceRenderer.Context(null, STALE_VALUES);
        equal(render("[{server}][{server_name}]", menu,
                new DiscordPresenceRenderer.Privacy(false, true, true)), "[][]",
                "null mode defaults to menus and cannot expose stale server identity");
    }

    private static void independentPrivacyFlags() {
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, STALE_VALUES);
            String activity = switch (mode) {
                case MENU -> "In menus";
                case SINGLEPLAYER -> "Singleplayer";
                case MULTIPLAYER -> "Multiplayer";
            };
            for (boolean server : new boolean[]{false, true}) {
                for (boolean world : new boolean[]{false, true}) {
                    for (boolean coordinates : new boolean[]{false, true}) {
                        var privacy = new DiscordPresenceRenderer.Privacy(server, world, coordinates);
                        String worldValue = mode == Mode.SINGLEPLAYER && world ? "Private save" : "";
                        String coordinateValues = mode != Mode.MENU && coordinates ? "[-123][64][456]" : "[][][]";
                        String playerValue = mode == Mode.MENU ? "" : "Alex";
                        equal(render("[{world_name}][{x}][{y}][{z}][{activity}][{player}][{fps}]", context, privacy),
                                "[" + worldValue + "]" + coordinateValues + "[" + activity + "][" + playerValue + "][144]",
                                mode + " other tokens retain their independent permissions " + privacy);
                    }
                }
            }
        }
    }

    private static String serverValue(String token, DiscordPresenceRenderer.Context context, boolean enabled) {
        if (!enabled || context.mode() == Mode.MENU) return "";
        if (context.mode() == Mode.SINGLEPLAYER) return token.equals("server") ? "Singleplayer" : "";
        String value = context.values().getOrDefault(token, "");
        return value.isBlank() ? "" : value;
    }

    private static String render(String template, DiscordPresenceRenderer.Context context,
                                 DiscordPresenceRenderer.Privacy privacy) {
        return DiscordPresenceRenderer.render(template, context, privacy);
    }

    private static void equal(String actual, String expected, String message) {
        checks++;
        if (!expected.equals(actual)) {
            throw new AssertionError(message + ": expected <" + expected + ">, got <" + actual + ">");
        }
    }
}
