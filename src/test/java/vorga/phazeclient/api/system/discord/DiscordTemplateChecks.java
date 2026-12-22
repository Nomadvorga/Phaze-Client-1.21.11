package vorga.phazeclient.api.system.discord;

import vorga.phazeclient.api.feature.module.setting.BraceCompletion;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static vorga.phazeclient.api.system.discord.DiscordPresenceRenderer.Mode;

public final class DiscordTemplateChecks {
    private static final DiscordPresenceRenderer.Privacy PUBLIC =
            new DiscordPresenceRenderer.Privacy(true, false, false);
    private static final DiscordPresenceRenderer.Privacy PRIVATE =
            new DiscordPresenceRenderer.Privacy(false, false, false);
    private static final DiscordPresenceRenderer.Privacy OPTED_IN =
            new DiscordPresenceRenderer.Privacy(true, true, true);
    private static int checks;

    public static void main(String[] args) {
        knownTokens();
        fallbackAndUnknownTokens();
        privacy();
        menusAndModeChanges();
        separateTemplates();
        immutableContext();
        safeLines();
        elapsedTime();
        publishRateAndLatestText();
        immediateClearAndReconnect();
        publishKeepAlive();
        tabCompletion();
        privacyCompletion();
        singleplayerPing();
        System.out.println("Discord template checks passed: " + checks);
    }

    private static void singleplayerPing() {
        var context = new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, Map.of("ping", "0", "biome", "plains"));
        var ping = new DiscordPresenceRenderer.Templates("", "", "{ping}", "{ping} ms", "", "");
        var lines = DiscordPresenceRenderer.render(ping, context, PUBLIC);
        equal(lines.details(), "0 ms", "standalone local ping meets Discord's minimum length");
        equal(lines.state(), "0 ms", "explicit units are not repeated");
        var biome = new DiscordPresenceRenderer.Templates("", "", "{biome}", "x", "", "");
        lines = DiscordPresenceRenderer.render(biome, context, PUBLIC);
        equal(lines.details(), "plains", "subsequent biome update");
        equal(lines.state(), "", "one-character edit omitted without hiding details");
        var numbers = new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER,
                Map.of("ping", "7", "fps", "9", "players", "1", "health", "0", "x", "3"));
        lines = DiscordPresenceRenderer.render(new DiscordPresenceRenderer.Templates("", "", "{ping|--}", "{fps}", "", ""), numbers, PUBLIC);
        equal(lines.details(), "7 ms", "ping with fallback");
        equal(lines.state(), "9 FPS", "single digit FPS");
        lines = DiscordPresenceRenderer.render(new DiscordPresenceRenderer.Templates("", "", "{players}", "{health}", "", ""), numbers, PUBLIC);
        equal(lines.details(), "1 player", "one player");
        equal(lines.state(), "0 HP", "zero health");
        var coordinate = new DiscordPresenceRenderer.Templates("", "", "{x}", "{x|--}", "", "");
        equal(DiscordPresenceRenderer.render(coordinate, numbers, OPTED_IN).details(), "x=3", "single digit coordinate");
        equal(DiscordPresenceRenderer.render(coordinate, numbers, PRIVATE).state(), "--", "hidden coordinate fallback");
    }

    private static void privacyCompletion() {
        for (int bits = 0; bits < 8; bits++) {
            var privacy = new DiscordPresenceRenderer.Privacy((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0);
            var tokens = privacy.availableTokens();
            for (String token : DiscordPresenceRenderer.TOKENS) {
                boolean expected = switch (token) {
                    case "{server}", "{server_name}" -> privacy.showServerName();
                    case "{world_name}" -> privacy.showWorldName();
                    case "{x}", "{y}", "{z}" -> privacy.showCoordinates();
                    default -> true;
                };
                check(tokens.contains(token) == expected, "privacy " + bits + " completion " + token);
            }
        }
        var cycle = new BraceCompletion();
        var first = cycle.complete("{}", 1, false, OPTED_IN.availableTokens(), 96);
        var next = cycle.complete(first.text(), first.cursor(), true, PRIVATE.availableTokens(), 96);
        check(next != null && !next.text().equals("{z}"), "Shift+Tab drops cached private matches");
    }

    private static void knownTokens() {
        Map<String, String> values = values();
        var context = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, values);
        check(DiscordPresenceRenderer.TOKENS.size() == 19, "all advertised tokens registered");
        var names = DiscordPresenceRenderer.TOKENS.stream()
                .map(token -> token.substring(1, token.length() - 1)).toList();
        check(names.equals(names.stream().sorted().toList()), "variable names are in alphabetical order");
        for (String token : DiscordPresenceRenderer.TOKENS) {
            String name = token.substring(1, token.length() - 1);
            if (name.equals("activity") || name.equals("world_name")) continue;
            equal(render(token, context, OPTED_IN), values.get(name), "known token " + token);
        }
        equal(render("{activity}", context, PUBLIC), "Multiplayer", "multiplayer activity");
        equal(render("{server} / {dimension} / {player} / {gamemode} / {health}", context, PUBLIC),
                "play.example.test / overworld / Alex / survival / 19", "legacy tokens unchanged");
    }

    private static void fallbackAndUnknownTokens() {
        var context = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, Map.of("health", "0", "biome", " "));
        equal(render("{ping|N/A} {biome|unknown}", context, PUBLIC), "N/A unknown", "missing and blank fallback");
        equal(render("{health|alive}", context, PUBLIC), "0", "zero is available");
        equal(render("a{ping|}b{ping}c", context, PUBLIC), "abc", "empty fallback and empty missing value");
        equal(render("{future} {future|fallback} {health}", context, PUBLIC),
                "{future} {future|fallback} 0", "unknown tokens survive around known tokens");
        equal(render("{player {health", context, PUBLIC), "{player {health", "incomplete tokens remain literal");
        var literal = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, Map.of("player", "$1\\path {health}"));
        equal(render("{player}", literal, PUBLIC), "$1\\path {health}", "substitutions are literal and single pass");
        equal(render("{ping|$1\\path|literal}", context, PUBLIC), "$1\\path|literal", "fallback is literal");
        equal(render("{player|No player}", literal, PUBLIC), "$1\\path {health}", "available value wins over fallback");
    }

    private static void privacy() {
        var multiplayer = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, values());
        var singleplayer = new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, values());
        equal(render("{server}|{server_name|hidden}|{world_name|hidden}|{x|?}|{y|?}|{z|?}", multiplayer, PRIVATE),
                "|hidden|hidden|?|?|?", "privacy applied even to a previously public snapshot");
        equal(render("{server_name}", multiplayer, PUBLIC), "Friends server", "server display name with permission");
        equal(render("{world_name|hidden}", multiplayer, OPTED_IN), "hidden", "world name never taken from a server");
        equal(render("{world_name|hidden}", singleplayer, PUBLIC), "hidden", "world name requires separate opt-in");
        equal(render("{world_name} {x} {y} {z}", singleplayer, OPTED_IN),
                "Private world -123 64 456", "world name and block coordinates after explicit opt-in");
        var worldOnly = new DiscordPresenceRenderer.Privacy(true, true, false);
        var coordinatesOnly = new DiscordPresenceRenderer.Privacy(true, false, true);
        equal(render("{world_name}|{x|hidden}", singleplayer, worldOnly), "Private world|hidden", "world flag independent");
        equal(render("{world_name|hidden}|{x}", singleplayer, coordinatesOnly), "hidden|-123", "coordinates flag independent");
    }

    private static void menusAndModeChanges() {
        var menu = new DiscordPresenceRenderer.Context(Mode.MENU, values());
        equal(render("{activity}", menu, OPTED_IN), "In menus", "menu activity");
        for (String token : DiscordPresenceRenderer.TOKENS) {
            if (token.equals("{activity}") || token.equals("{fps}") || token.equals("{mc_version}")
                    || token.equals("{client_version}") || token.equals("{session_time}")) continue;
            equal(render(token, menu, OPTED_IN), "", "menu suppresses stale world value " + token);
        }
        equal(render("{fps} {mc_version} {client_version} {session_time}", menu, PUBLIC),
                "144 1.21.11 1.3 02:30", "global values safe in menus");
        var singleplayer = new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, values());
        equal(render("{activity} / {server} / {server_name|no server}", singleplayer, OPTED_IN),
                "Singleplayer / Singleplayer / no server", "singleplayer ignores stale multiplayer identity");
        equal(render("{player|Menu}", new DiscordPresenceRenderer.Context(null, null), PUBLIC),
                "Menu", "empty context defaults to menus");
    }

    private static void separateTemplates() {
        var templates = new DiscordPresenceRenderer.Templates("Menu {activity}", "menu state",
                "Solo {server}", "solo {world_name|hidden}", "Server {server}", "server {players}");
        var menu = DiscordPresenceRenderer.render(templates,
                new DiscordPresenceRenderer.Context(Mode.MENU, values()), PUBLIC);
        equal(menu.details(), "Menu In menus", "menu details template");
        equal(menu.state(), "menu state", "menu state template");
        var solo = DiscordPresenceRenderer.render(templates,
                new DiscordPresenceRenderer.Context(Mode.SINGLEPLAYER, values()), PUBLIC);
        equal(solo.details(), "Solo Singleplayer", "singleplayer details template");
        equal(solo.state(), "solo hidden", "singleplayer state and privacy");
        var server = DiscordPresenceRenderer.render(templates,
                new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, values()), PUBLIC);
        equal(server.details(), "Server play.example.test", "legacy multiplayer details template");
        equal(server.state(), "server 7", "multiplayer state template");
    }

    private static void immutableContext() {
        Map<String, String> values = new HashMap<>();
        values.put("player", "Before");
        var context = new DiscordPresenceRenderer.Context(Mode.MULTIPLAYER, values);
        values.put("player", "After");
        equal(render("{player}", context, PUBLIC), "Before", "published snapshot is independent of mutable source");
        try {
            context.values().put("player", "Changed");
            throw new AssertionError("Context values must be immutable");
        } catch (UnsupportedOperationException expected) {
            checks++;
        }
    }

    private static void safeLines() {
        var context = new DiscordPresenceRenderer.Context(Mode.MENU, Map.of());
        equal(render(null, context, PUBLIC), "", "null template");
        equal(render("", context, PUBLIC), "", "empty template");
        equal(render("  \nOne\tline\r\n  ", context, PUBLIC), "One line", "single line output");
        equal(render("a".repeat(150), context, PUBLIC), "a".repeat(128), "Discord line length");
        equal(render("a".repeat(127) + "😀tail", context, PUBLIC), "a".repeat(127), "truncation preserves surrogate pairs");
        equal(render("a".repeat(126) + "😀tail", context, PUBLIC), "a".repeat(126) + "😀", "complete emoji fits at boundary");
    }

    private static void elapsedTime() {
        equal(DiscordPresenceRenderer.formatDuration(-1), "00:00", "clock rollback safe");
        equal(DiscordPresenceRenderer.formatDuration(0), "00:00", "zero elapsed");
        equal(DiscordPresenceRenderer.formatDuration(65), "01:05", "minutes and seconds");
        equal(DiscordPresenceRenderer.formatDuration(3599), "59:59", "under one hour");
        equal(DiscordPresenceRenderer.formatDuration(3600), "1:00:00", "one hour");
        equal(DiscordPresenceRenderer.formatDuration(90061), "25:01:01", "multiple days do not wrap");
    }

    private static void publishRateAndLatestText() {
        var policy = new DiscordPresenceRenderer.PublishPolicy();
        long start = -TimeUnit.SECONDS.toNanos(100);
        check(policy.delayNanos("initial", start) == 0, "first activity publishes immediately");
        policy.published("initial", start);
        check(policy.delayNanos("initial", start + 1) == -1, "identical activity is deduplicated");
        check(policy.delayNanos("typing A", start + TimeUnit.SECONDS.toNanos(1)) == TimeUnit.SECONDS.toNanos(4),
                "first edit waits until five seconds after previous publish");
        check(policy.delayNanos("typing AB", start + TimeUnit.SECONDS.toNanos(2)) == TimeUnit.SECONDS.toNanos(3),
                "later edits do not extend the publish deadline");
        check(policy.delayNanos("final text", start + TimeUnit.SECONDS.toNanos(5) - 1) == 1,
                "nonempty publish never slips through before the exact boundary");
        long deadline = start + TimeUnit.SECONDS.toNanos(5);
        check(policy.delayNanos("final text", deadline) == 0,
                "last edit becomes publishable without another keystroke or periodic refresh");
        policy.published("final text", deadline);
        check(policy.delayNanos("final text", deadline + 1) == -1, "acknowledged latest text is deduplicated");
        check(policy.delayNanos("next edit", deadline + 1) == TimeUnit.SECONDS.toNanos(5) - 1,
                "next batch gets its own five-second interval");
        check(policy.delayNanos("next edit", deadline + TimeUnit.SECONDS.toNanos(5)) == 0,
                "continuous input still permits an update every five seconds");
        check(policy.delayNanos("final text", deadline + TimeUnit.SECONDS.toNanos(10)) == -1,
                "undoing pending edits to the published text needs no deferred update");
    }

    private static void immediateClearAndReconnect() {
        var policy = new DiscordPresenceRenderer.PublishPolicy();
        check(policy.delayNanos(null, 0) == 0, "initial disabled/menu presence clears immediately");
        policy.published(null, 0);
        check(policy.delayNanos("enabled", 1) == 0, "initial clear does not delay the first activity");
        policy.published("enabled", 1);
        check(policy.delayNanos("pending edit", 2) > 0, "edit is deferred during cooldown");
        check(policy.delayNanos(null, 3) == 0, "disabling RPC bypasses deferred nonempty publish");
        policy.published(null, 3);
        check(policy.delayNanos(null, 4) == -1, "already cleared presence stays deduplicated");
        check(policy.delayNanos("enabled again", 4) == TimeUnit.SECONDS.toNanos(5) - 3,
                "clear cannot bypass minimum time between nonempty activities");
        check(policy.delayNanos("enabled again", TimeUnit.SECONDS.toNanos(5) + 1) == 0,
                "re-enabled latest activity eventually flushes");
        policy.reset();
        check(policy.delayNanos("enabled", 5) == 0, "reconnect resets deduplication and the cooldown");
        policy.published("enabled", 5);
        check(policy.delayNanos("new edit", 6) == TimeUnit.SECONDS.toNanos(5) - 1,
                "reconnected activity establishes a new cooldown");
        policy.reset();
        check(policy.delayNanos("private values removed", 7) == 0,
                "a privacy restriction can remove old values without waiting for the ordinary cooldown");
    }

    private static void publishKeepAlive() {
        var policy = new DiscordPresenceRenderer.PublishPolicy();
        policy.published("same status", 0);
        check(policy.delayNanos("same status", TimeUnit.SECONDS.toNanos(15)) == -1,
                "unchanged periodic update does not publish");
        check(policy.delayNanos("same status", TimeUnit.SECONDS.toNanos(60) - 1) == -1,
                "unchanged status stays deduplicated before keepalive");
        check(policy.delayNanos("same status", TimeUnit.SECONDS.toNanos(60)) == 0,
                "one-minute keepalive still detects restarted Discord");
        policy.published("same status", TimeUnit.SECONDS.toNanos(60));
        check(policy.delayNanos("same status", TimeUnit.SECONDS.toNanos(61)) == -1,
                "keepalive is deduplicated after acknowledgement");
    }

    private static Map<String, String> values() {
        return Map.ofEntries(Map.entry("server", "play.example.test"), Map.entry("server_name", "Friends server"),
                Map.entry("dimension", "overworld"), Map.entry("player", "Alex"), Map.entry("gamemode", "survival"),
                Map.entry("health", "19"), Map.entry("fps", "144"), Map.entry("ping", "35"), Map.entry("biome", "plains"),
                Map.entry("players", "7"), Map.entry("mc_version", "1.21.11"), Map.entry("client_version", "1.3"),
                Map.entry("session_time", "02:30"), Map.entry("world_time", "01:15"), Map.entry("world_name", "Private world"),
                Map.entry("x", "-123"), Map.entry("y", "64"), Map.entry("z", "456"));
    }

    private static void tabCompletion() {
        var completion = new BraceCompletion();
        var tokens = DiscordPresenceRenderer.TOKENS;
        var result = completion.complete("{pi}", 4, false, tokens, 96);
        check(result != null, "Tab immediately after a typed closing brace is supported");
        equal(result.text(), "{ping}", "prefix completion");
        check(result.cursor() == 5, "caret remains inside braces for the next Tab");
        completion.reset();
        result = completion.complete("{pi}", 3, false, tokens, 96);
        equal(result.text(), "{ping}", "completion before the closing brace");

        completion.reset();
        String text = "{}";
        int cursor = 1;
        for (String token : tokens) {
            result = completion.complete(text, cursor, false, tokens, 96);
            equal(result.text(), token, "empty braces cycle forwards through every token");
            text = result.text();
            cursor = result.cursor();
        }
        result = completion.complete(text, cursor, false, tokens, 96);
        equal(result.text(), tokens.getFirst(), "forward cycle wraps");
        result = completion.complete(result.text(), result.cursor(), true, tokens, 96);
        equal(result.text(), tokens.getLast(), "Shift+Tab reverses the existing cycle");

        completion.reset();
        text = "{}";
        cursor = 1;
        for (int i = tokens.size() - 1; i >= 0; i--) {
            result = completion.complete(text, cursor, true, tokens, 96);
            equal(result.text(), tokens.get(i), "empty braces cycle backwards through every token");
            text = result.text();
            cursor = result.cursor();
        }
        completion.reset();
        result = completion.complete("{p}", 2, false, tokens, 96);
        equal(result.text(), "{ping}", "ambiguous prefix starts at its first alphabetical match");
        result = completion.complete(result.text(), result.cursor(), false, tokens, 96);
        equal(result.text(), "{player}", "prefix match set survives insertion in alphabetical order");
        result = completion.complete(result.text(), result.cursor(), false, tokens, 96);
        equal(result.text(), "{players}", "third matching prefix");
        completion.reset();
        String withFallback = "😀 {pi|—} tail";
        result = completion.complete(withFallback, withFallback.indexOf('}') + 1, false, tokens, 96);
        equal(result.text(), "😀 {ping|—} tail", "completion preserves Unicode, fallback and surrounding text");
        completion.reset();
        check(completion.complete("{ping|fallback}", 10, false, tokens, 96) == null, "fallback text is not a variable name");
        check(completion.complete("{pi} outside", 12, false, tokens, 96) == null, "Tab outside braces is not consumed");
        check(completion.complete("plain", 5, false, tokens, 96) == null, "ordinary text has no completion");
        check(completion.complete("{unknown}", 8, false, tokens, 96) == null, "unknown prefix remains literal");
        result = completion.complete("{pi", 3, false, tokens, 96);
        equal(result.text(), "{ping}", "unfinished braces are closed on completion");
        completion.reset();
        String full = "a".repeat(92) + "{p}";
        result = completion.complete(full, full.length(), false, tokens, 96);
        equal(result.text(), full, "length limit never produces a partial variable");
        check(completion.complete("{}", 1, false, java.util.List.of(), 96) == null, "normal text fields opt out");
    }

    private static String render(String template, DiscordPresenceRenderer.Context context,
                                 DiscordPresenceRenderer.Privacy privacy) {
        return DiscordPresenceRenderer.render(template, context, privacy);
    }

    private static void equal(String actual, String expected, String message) {
        check(expected.equals(actual), message + ": expected <" + expected + ">, got <" + actual + ">");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
