package vorga.phazeclient.api.system.discord;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static vorga.phazeclient.api.system.discord.DiscordPresenceRenderer.Mode;

/** Pure offline coordinate privacy checks; requires only this class, the renderer and javac/java. */
public final class DiscordCoordinatePrivacyChecks {
    private static final String[] AXES = {"x", "y", "z"};
    private static final String[][] COORDINATES = {
            {"17291", "73", "24863"},
            {"-17291", "-73", "-24863"},
            {"0", "0", "0"},
            {"0", "-73", "24863"},
            {"-17291", "0", "-24863"},
            {"17291", "73", "0"}
    };
    private static final Set<String> GLOBAL = Set.of("fps", "mc_version", "client_version", "session_time");
    private static int checks;

    private DiscordCoordinatePrivacyChecks() { }

    public static void main(String[] args) {
        allModesAndPrivacyCombinations();
        staleContextAfterTurningCoordinatesOff();
        explicitFallbacksOnBothLines();
        missingAndBlankCoordinates();
        unrelatedFieldsUnchanged();
        System.out.println("Discord coordinate privacy checks passed: " + checks);
    }

    private static void allModesAndPrivacyCombinations() {
        var templates = templates("x={x};y={y};z={z}", "z={z|hidden};y={y|hidden};x={x|hidden}");
        for (Mode mode : Mode.values()) {
            for (int mask = 0; mask < 8; mask++) {
                var privacy = privacy(mask);
                boolean visible = mode != Mode.MENU && privacy.showCoordinates();
                for (String[] coordinates : COORDINATES) {
                    var context = new DiscordPresenceRenderer.Context(mode, values(coordinates));
                    String label = label(mode, mask, coordinates);
                    for (int axis = 0; axis < AXES.length; axis++) {
                        equal(render("{" + AXES[axis] + "}", context, privacy),
                                visible ? coordinates[axis] : "", label + " bare " + AXES[axis]);
                        equal(render("{" + AXES[axis] + "|hidden}", context, privacy),
                                visible ? coordinates[axis] : "hidden", label + " fallback " + AXES[axis]);
                    }
                    var lines = DiscordPresenceRenderer.render(templates, context, privacy);
                    equal(lines.details(), prefix(mode, "details") + coordinateText(coordinates, visible, ""),
                            label + " details gates every axis");
                    equal(lines.state(), prefix(mode, "state") + reversedCoordinateText(coordinates, visible, "hidden"),
                            label + " state gates every axis");
                    equal(render("[{x}][{y}][{z}][{x}][{y}][{z}]", context, privacy),
                            bracketed(coordinates, visible).repeat(2), label + " repeated coordinates");
                }
            }
        }
    }

    private static void staleContextAfterTurningCoordinatesOff() {
        var templates = templates("x={x|hidden};y={y|hidden};z={z|hidden}", "z={z};y={y};x={x}");
        for (Mode mode : Mode.values()) {
            for (int otherFlags = 0; otherFlags < 4; otherFlags++) {
                var enabled = privacy(otherFlags | 4);
                var disabled = privacy(otherFlags);
                for (String[] coordinates : COORDINATES) {
                    Map<String, String> source = values(coordinates);
                    var cachedContext = new DiscordPresenceRenderer.Context(mode, source);
                    var previouslyRendered = DiscordPresenceRenderer.render(templates, cachedContext, enabled);
                    // Reuse the exact snapshot captured while enabled, including all three stored values.
                    var hidden = DiscordPresenceRenderer.render(templates, cachedContext, disabled);
                    String label = label(mode, otherFlags, coordinates) + " stale snapshot after off";
                    equal(hidden.details(), prefix(mode, "details") + "x=hidden;y=hidden;z=hidden",
                            label + " details honors new privacy");
                    equal(hidden.state(), prefix(mode, "state") + "z=;y=;x=",
                            label + " state honors new privacy");
                    for (int axis = 0; axis < AXES.length; axis++) {
                        equal(cachedContext.values().get(AXES[axis]), coordinates[axis],
                                label + " test snapshot still stores " + AXES[axis]);
                        source.put(AXES[axis], "new-private-" + AXES[axis]);
                    }
                    var stillHidden = DiscordPresenceRenderer.render(templates, cachedContext, disabled);
                    equal(stillHidden.details(), hidden.details(), label + " source changes cannot leak into details");
                    equal(stillHidden.state(), hidden.state(), label + " source changes cannot leak into state");
                    boolean visible = mode != Mode.MENU;
                    equal(previouslyRendered.details(), prefix(mode, "details") + coordinateText(coordinates, visible, "hidden"),
                            label + " prior result remains an independent value");
                    var enabledAgain = DiscordPresenceRenderer.render(templates, cachedContext, enabled);
                    equal(enabledAgain.details(), previouslyRendered.details(),
                            label + " gating does not destructively rewrite the snapshot");
                    equal(enabledAgain.state(), prefix(mode, "state") + reversedCoordinateText(coordinates, visible, ""),
                            label + " explicit re-enable restores only available coordinates");
                }
            }
        }
    }

    private static void explicitFallbacksOnBothLines() {
        var templates = templates("{x|hidden}/{y|hidden}/{z|hidden}",
                "{z|private z}/{x|private x}/{y|private y}");
        for (Mode mode : Mode.values()) {
            for (int otherFlags = 0; otherFlags < 4; otherFlags++) {
                var privacy = privacy(otherFlags);
                var context = new DiscordPresenceRenderer.Context(mode, values(COORDINATES[1]));
                var lines = DiscordPresenceRenderer.render(templates, context, privacy);
                equal(lines.details(), prefix(mode, "details") + "hidden/hidden/hidden",
                        mode + " explicit hidden fallback is allowed in details, flags=" + otherFlags);
                equal(lines.state(), prefix(mode, "state") + "private z/private x/private y",
                        mode + " user-selected fallbacks are allowed in state, flags=" + otherFlags);
                equal(render("a{x|}b{y|}c{z|}d", context, privacy), "abcd",
                        mode + " empty fallbacks never reveal stored coordinates, flags=" + otherFlags);
                equal(render("{x|$1\\hidden}|{y|hidden|literal}|{z|hidden}", context, privacy),
                        "$1\\hidden|hidden|literal|hidden",
                        mode + " fallbacks stay literal without stored values, flags=" + otherFlags);
            }
        }
    }

    private static void missingAndBlankCoordinates() {
        for (Mode mode : Mode.values()) {
            for (int mask = 0; mask < 8; mask++) {
                var privacy = privacy(mask);
                for (Map<String, String> values : List.<Map<String, String>>of(
                        Map.of(), Map.of("x", "", "y", " ", "z", "\t"))) {
                    var context = new DiscordPresenceRenderer.Context(mode, values);
                    equal(render("x={x};y={y};z={z}", context, privacy), "x=;y=;z=",
                            mode + " absent or blank coordinates have no implicit replacement, privacy=" + mask);
                    equal(render("{x|hidden}/{y|hidden}/{z|hidden}", context, privacy), "hidden/hidden/hidden",
                            mode + " absent or blank coordinates use only explicit fallbacks, privacy=" + mask);
                }
            }
        }
    }

    private static void unrelatedFieldsUnchanged() {
        for (Mode mode : Mode.values()) {
            for (int otherFlags = 0; otherFlags < 4; otherFlags++) {
                var enabled = privacy(otherFlags | 4);
                var disabled = privacy(otherFlags);
                Map<String, String> values = values(COORDINATES[1]);
                var context = new DiscordPresenceRenderer.Context(mode, values);
                for (String token : DiscordPresenceRenderer.TOKENS) {
                    String name = token.substring(1, token.length() - 1);
                    if (name.equals("x") || name.equals("y") || name.equals("z")) continue;
                    equal(render(token, context, disabled), render(token, context, enabled),
                            mode + " coordinate setting leaves " + token + " unchanged, flags=" + otherFlags);
                    String fallbackToken = "{" + name + "|unavailable}";
                    equal(render(fallbackToken, context, disabled), render(fallbackToken, context, enabled),
                            mode + " coordinate setting leaves fallback for " + token + " unchanged, flags=" + otherFlags);
                    // Server/world policies are independent and may be changed by their own privacy fixes.
                    if (name.equals("server") || name.equals("server_name") || name.equals("world_name")) continue;
                    String expected = name.equals("activity") ? activity(mode)
                            : mode == Mode.MENU && !GLOBAL.contains(name) ? "" : values.get(name);
                    equal(render(token, context, disabled), expected,
                            mode + " unrelated field retains its value: " + token + ", flags=" + otherFlags);
                }
                var templates = templates("{player|menu}/{x}/{fps}", "{dimension|menu}/{z|hidden}/{session_time}");
                var lines = DiscordPresenceRenderer.render(templates, context, disabled);
                equal(lines.details(), prefix(mode, "details") + (mode == Mode.MENU ? "menu" : "Alex") + "//144",
                        mode + " details preserves fields around a hidden coordinate, flags=" + otherFlags);
                equal(lines.state(), prefix(mode, "state") + (mode == Mode.MENU ? "menu" : "overworld") + "/hidden/02:30",
                        mode + " state preserves fields around a hidden coordinate, flags=" + otherFlags);
                equal(render("literal x/y/z {future} {future|fallback}", context, disabled),
                        "literal x/y/z {future} {future|fallback}",
                        mode + " coordinate privacy preserves literals and unknown tokens, flags=" + otherFlags);
            }
        }
    }

    private static DiscordPresenceRenderer.Privacy privacy(int mask) {
        return new DiscordPresenceRenderer.Privacy((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0);
    }

    private static DiscordPresenceRenderer.Templates templates(String details, String state) {
        return new DiscordPresenceRenderer.Templates(
                prefix(Mode.MENU, "details") + details, prefix(Mode.MENU, "state") + state,
                prefix(Mode.SINGLEPLAYER, "details") + details, prefix(Mode.SINGLEPLAYER, "state") + state,
                prefix(Mode.MULTIPLAYER, "details") + details, prefix(Mode.MULTIPLAYER, "state") + state);
    }

    private static String prefix(Mode mode, String line) {
        return mode.name() + " " + line + "|";
    }

    private static String activity(Mode mode) {
        return switch (mode) {
            case MENU -> "In menus";
            case SINGLEPLAYER -> "Singleplayer";
            case MULTIPLAYER -> "Multiplayer";
        };
    }

    private static String coordinateText(String[] coordinates, boolean visible, String fallback) {
        return "x=" + (visible ? coordinates[0] : fallback)
                + ";y=" + (visible ? coordinates[1] : fallback)
                + ";z=" + (visible ? coordinates[2] : fallback);
    }

    private static String reversedCoordinateText(String[] coordinates, boolean visible, String fallback) {
        return "z=" + (visible ? coordinates[2] : fallback)
                + ";y=" + (visible ? coordinates[1] : fallback)
                + ";x=" + (visible ? coordinates[0] : fallback);
    }

    private static String bracketed(String[] coordinates, boolean visible) {
        return "[" + (visible ? coordinates[0] : "") + "][" + (visible ? coordinates[1] : "")
                + "][" + (visible ? coordinates[2] : "") + "]";
    }

    private static Map<String, String> values(String[] coordinates) {
        Map<String, String> values = new HashMap<>(Map.ofEntries(
                Map.entry("server", "play.example.test"), Map.entry("server_name", "Friends server"),
                Map.entry("world_name", "Private world"), Map.entry("dimension", "overworld"),
                Map.entry("player", "Alex"), Map.entry("gamemode", "survival"), Map.entry("health", "19"),
                Map.entry("fps", "144"), Map.entry("ping", "35"), Map.entry("biome", "plains"),
                Map.entry("players", "7"), Map.entry("mc_version", "1.21.4"), Map.entry("client_version", "1.2"),
                Map.entry("session_time", "02:30"), Map.entry("world_time", "01:15")));
        for (int axis = 0; axis < AXES.length; axis++) values.put(AXES[axis], coordinates[axis]);
        return values;
    }

    private static String label(Mode mode, int mask, String[] coordinates) {
        return mode + " privacy=" + mask + " coordinates=" + String.join(",", coordinates);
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
