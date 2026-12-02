package vorga.phazeclient.api.system.discord;

import java.util.HashMap;
import java.util.Map;

import static vorga.phazeclient.api.system.discord.DiscordPresenceRenderer.Mode;

/** Pure offline world-name privacy checks; requires only the renderer and javac/java. */
public final class DiscordWorldPrivacyChecks {
    private static final String WORLD = "Confidential cached save";
    private static final DiscordPresenceRenderer.Privacy VISIBLE = privacy(true, true, true);
    private static final DiscordPresenceRenderer.Privacy HIDDEN = privacy(true, false, true);
    private static int checks;

    public static void main(String[] args) {
        allContextsAndPrivacyCombinations();
        staleContextAfterDisabling();
        fallbackSyntax();
        missingAndNullValues();
        otherPrivacyTogglesStayIndependent();
        System.out.println("Discord world privacy checks passed: " + checks);
    }

    private static void allContextsAndPrivacyCombinations() {
        var templates = new DiscordPresenceRenderer.Templates(
                "menu details [{world_name}] [{world_name|private}]", "menu state [{world_name|private}] [{world_name}]",
                "solo details [{world_name}] [{world_name|private}]", "solo state [{world_name|private}] [{world_name}]",
                "server details [{world_name}] [{world_name|private}]", "server state [{world_name|private}] [{world_name}]");
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, cachedValues());
            String prefix = switch (mode) {
                case MENU -> "menu";
                case SINGLEPLAYER -> "solo";
                case MULTIPLAYER -> "server";
            };
            for (boolean showServer : new boolean[]{false, true}) {
                for (boolean showWorld : new boolean[]{false, true}) {
                    for (boolean showCoordinates : new boolean[]{false, true}) {
                        var privacy = privacy(showServer, showWorld, showCoordinates);
                        boolean allowed = mode == Mode.SINGLEPLAYER && showWorld;
                        String expectedWorld = allowed ? WORLD : "";
                        String expectedFallback = allowed ? WORLD : "private";
                        String label = mode + " server=" + showServer + " world=" + showWorld
                                + " coordinates=" + showCoordinates;
                        equal(render("[{world_name}]", context, privacy), "[" + expectedWorld + "]",
                                label + " direct token");
                        equal(render("[{world_name|private}]", context, privacy), "[" + expectedFallback + "]",
                                label + " user fallback");
                        var lines = DiscordPresenceRenderer.render(templates, context, privacy);
                        equal(lines.details(), prefix + " details [" + expectedWorld + "] [" + expectedFallback + "]",
                                label + " selected Details");
                        equal(lines.state(), prefix + " state [" + expectedFallback + "] [" + expectedWorld + "]",
                                label + " selected State");
                        if (!allowed) noWorldLeak(lines, label);
                    }
                }
            }
        }
    }

    private static void staleContextAfterDisabling() {
        var context = new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, cachedValues());
        var templates = templates("Details [{world_name}] [{world_name|private}]",
                "State [{world_name|private}] [{world_name}]");
        var visible = DiscordPresenceRenderer.render(templates, context, VISIBLE);
        equal(visible.details(), "Details [" + WORLD + "] [" + WORLD + "]", "enabled Details exposes opted-in save");
        equal(visible.state(), "State [" + WORLD + "] [" + WORLD + "]", "enabled State exposes opted-in save");

        // Reuse the exact opted-in snapshot: disabling must not depend on collecting fresh values.
        var hidden = DiscordPresenceRenderer.render(templates, context, HIDDEN);
        equal(context.values().get("world_name"), WORLD, "stale snapshot still contains the real save name");
        equal(hidden.details(), "Details [] [private]", "disabling redacts stale Details immediately on render");
        equal(hidden.state(), "State [private] []", "disabling redacts stale State immediately on render");
        noWorldLeak(hidden, "disabled cached singleplayer snapshot");

        var reenabled = DiscordPresenceRenderer.render(templates, context, VISIBLE);
        equal(reenabled.details(), visible.details(), "re-enabling can use the same cached Details values");
        equal(reenabled.state(), visible.state(), "re-enabling can use the same cached State values");
        noWorldLeak(DiscordPresenceRenderer.render(templates, context, HIDDEN), "second disable on same snapshot");

        for (Mode mode : new Mode[]{Mode.MENU, Mode.MULTIPLAYER}) {
            var moved = new DiscordPresenceRenderer.Context(mode, context.values());
            var lines = DiscordPresenceRenderer.render(templates, moved, VISIBLE);
            equal(lines.details(), "Details [] [private]", mode + " rejects stale save in Details even when enabled");
            equal(lines.state(), "State [private] []", mode + " rejects stale save in State even when enabled");
            noWorldLeak(lines, mode + " transition with stale save");
        }
    }

    private static void fallbackSyntax() {
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, cachedValues());
            equal(render("{world_name|private}", context, HIDDEN), "private", mode + " preserves user private fallback");
            equal(render("a{world_name}b{world_name|}c", context, HIDDEN), "abc", mode + " empty tokens do not invent text");
            equal(render("[{world_name|private}] [{world_name}] [{world_name|private}]", context, HIDDEN),
                    "[private] [] [private]", mode + " every repeated token is guarded");
            equal(render("{world_name|$1\\private|literal}", context, HIDDEN), "$1\\private|literal",
                    mode + " custom fallback remains literal");
            equal(render("{future|private} [{world_name|private}]", context, HIDDEN), "{future|private} [private]",
                    mode + " unknown-token syntax is preserved beside guarded world token");
        }
        var context = new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, Map.of("world_name", "$1\\save {fps}"));
        equal(render("{world_name|private}", context, VISIBLE), "$1\\save {fps}", "enabled world value stays literal and single-pass");
        equal(render("{world_name|private}", context, HIDDEN), "private", "literal cached value is still guarded after disabling");
    }

    private static void missingAndNullValues() {
        for (Mode mode : Mode.values()) {
            for (boolean showWorld : new boolean[]{false, true}) {
                var privacy = privacy(true, showWorld, true);
                assertUnavailable(new DiscordPresenceRenderer.Context(mode, Map.of()), privacy, mode + " missing value");
                assertUnavailable(new DiscordPresenceRenderer.Context(mode, null), privacy, mode + " null map");
                assertUnavailable(new DiscordPresenceRenderer.Context(mode, Map.of("world_name", "")), privacy, mode + " empty value");
                assertUnavailable(new DiscordPresenceRenderer.Context(mode, Map.of("world_name", " \t\r\n")), privacy, mode + " blank value");
                var context = new DiscordPresenceRenderer.Context(mode, cachedValues());
                equal(render(null, context, privacy), "", mode + " null template");
                equal(render("", context, privacy), "", mode + " empty template");
                var lines = DiscordPresenceRenderer.render(templates(null, null), context, privacy);
                equal(lines.details(), "", mode + " null Details template");
                equal(lines.state(), "", mode + " null State template");
            }
        }
        var defaultMenu = new DiscordPresenceRenderer.Context(null, cachedValues());
        assertUnavailable(defaultMenu, VISIBLE, "null mode defaults to menu with stale values");
        assertUnavailable(new DiscordPresenceRenderer.Context(null, null), VISIBLE, "null mode and null map");

        // Context deliberately rejects null entries through Map.copyOf; null maps are supported above.
        Map<String, String> nullWorld = new HashMap<>();
        nullWorld.put("world_name", null);
        try {
            new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, nullWorld);
            throw new AssertionError("Context must reject a null world-name entry");
        } catch (NullPointerException expected) {
            checks++;
        }
    }

    private static void assertUnavailable(DiscordPresenceRenderer.Context context,
                                          DiscordPresenceRenderer.Privacy privacy, String label) {
        equal(render("[{world_name}] [{world_name|private}]", context, privacy), "[] [private]", label + " direct rendering");
        var lines = DiscordPresenceRenderer.render(templates("Details [{world_name}] [{world_name|private}]",
                "State [{world_name|private}] [{world_name}]"), context, privacy);
        equal(lines.details(), "Details [] [private]", label + " Details");
        equal(lines.state(), "State [private] []", label + " State");
    }

    private static void otherPrivacyTogglesStayIndependent() {
        String unrelated = "[{server}] [{server_name}] [{x},{y},{z}] [{player}] [{fps}]";
        for (Mode mode : Mode.values()) {
            var context = new DiscordPresenceRenderer.Context(mode, cachedValues());
            for (boolean showServer : new boolean[]{false, true}) {
                for (boolean showCoordinates : new boolean[]{false, true}) {
                    var worldOff = privacy(showServer, false, showCoordinates);
                    var worldOn = privacy(showServer, true, showCoordinates);
                    String label = mode + " server=" + showServer + " coordinates=" + showCoordinates;
                    equal(render(unrelated, context, worldOff), render(unrelated, context, worldOn),
                            label + " changing world permission leaves other values unchanged");
                    var templates = templates("{world_name|private} " + unrelated, unrelated + " {world_name|private}");
                    var offLines = DiscordPresenceRenderer.render(templates, context, worldOff);
                    var onLines = DiscordPresenceRenderer.render(templates, context, worldOn);
                    String expectedWorld = mode == Mode.SINGLEPLAYER ? WORLD : "private";
                    String expectedOthers = render(unrelated, context, worldOff);
                    equal(offLines.details(), "private " + expectedOthers, label + " disabled Details retains other values");
                    equal(offLines.state(), expectedOthers + " private", label + " disabled State retains other values");
                    equal(onLines.details(), expectedWorld + " " + expectedOthers, label + " enabled Details respects only world opt-in");
                    equal(onLines.state(), expectedOthers + " " + expectedWorld, label + " enabled State respects only world opt-in");
                    noWorldLeak(offLines, label + " independent flags");
                }
            }
        }
    }

    private static Map<String, String> cachedValues() {
        return Map.of("world_name", WORLD, "server", "play.example.test", "server_name", "Friends server",
                "x", "-123", "y", "64", "z", "456", "player", "Alex", "fps", "144");
    }

    private static DiscordPresenceRenderer.Privacy privacy(boolean server, boolean world, boolean coordinates) {
        return new DiscordPresenceRenderer.Privacy(server, world, coordinates);
    }

    private static DiscordPresenceRenderer.Templates templates(String details, String state) {
        return new DiscordPresenceRenderer.Templates(details, state, details, state, details, state);
    }

    private static String render(String template, DiscordPresenceRenderer.Context context,
                                 DiscordPresenceRenderer.Privacy privacy) {
        return DiscordPresenceRenderer.render(template, context, privacy);
    }

    private static void noWorldLeak(DiscordPresenceRenderer.Lines lines, String label) {
        check(!lines.details().contains(WORLD), label + " no real cached save name in Details");
        check(!lines.state().contains(WORLD), label + " no real cached save name in State");
    }

    private static void equal(String actual, String expected, String label) {
        check(expected.equals(actual), label + ": expected <" + expected + ">, got <" + actual + ">");
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }
}
