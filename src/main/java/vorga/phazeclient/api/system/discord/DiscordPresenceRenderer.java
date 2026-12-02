package vorga.phazeclient.api.system.discord;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure, single-pass formatting shared by the live presence and its settings preview. */
public final class DiscordPresenceRenderer {
    public static final List<String> TOKENS = List.of(
            "{activity}", "{biome}", "{client_version}", "{dimension}", "{fps}",
            "{gamemode}", "{health}", "{mc_version}", "{ping}", "{player}",
            "{players}", "{server}", "{server_name}", "{session_time}", "{world_name}",
            "{world_time}", "{x}", "{y}", "{z}");
    private static final Pattern TOKEN = Pattern.compile("\\{([a-z_]+)(?:\\|([^{}]*))?}");
    private static final Set<String> GLOBAL = Set.of("fps", "mc_version", "client_version", "session_time");

    private DiscordPresenceRenderer() { }

    public enum Mode { MENU, SINGLEPLAYER, MULTIPLAYER }

    /** Values are copied, so an already-published snapshot cannot change during rendering. */
    public record Context(Mode mode, Map<String, String> values) {
        public Context {
            mode = mode == null ? Mode.MENU : mode;
            values = values == null ? Map.of() : Map.copyOf(values);
        }
    }

    public record Privacy(boolean showServerName, boolean showWorldName, boolean showCoordinates) { }

    public record Templates(String menuDetails, String menuState,
                            String singleplayerDetails, String singleplayerState,
                            String detailsTemplate, String stateTemplate) { }

    public record Lines(String details, String state) { }

    public static Lines render(Templates templates, Context context, Privacy privacy) {
        String details = switch (context.mode()) {
            case MENU -> templates.menuDetails();
            case SINGLEPLAYER -> templates.singleplayerDetails();
            case MULTIPLAYER -> templates.detailsTemplate();
        };
        String state = switch (context.mode()) {
            case MENU -> templates.menuState();
            case SINGLEPLAYER -> templates.singleplayerState();
            case MULTIPLAYER -> templates.stateTemplate();
        };
        return new Lines(render(details, context, privacy), render(state, context, privacy));
    }

    /** Unknown tokens remain literal; fallback and substituted values are never parsed again. */
    public static String render(String template, Context context, Privacy privacy) {
        if (template == null || template.isEmpty()) return "";
        Matcher matcher = TOKEN.matcher(template);
        StringBuilder result = new StringBuilder(template.length());
        while (matcher.find()) {
            String token = matcher.group(1);
            if (!TOKENS.contains("{" + token + "}")) continue;
            String value = value(token, context, privacy);
            if (value.isBlank()) value = matcher.group(2) == null ? "" : matcher.group(2);
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        String line = result.toString().replaceAll("[\\r\\n\\t\\p{Cntrl}]", " ").strip();
        int end = Math.min(line.length(), 128);
        if (end < line.length() && end > 0 && Character.isHighSurrogate(line.charAt(end - 1))) end--;
        return line.substring(0, end);
    }

    private static String value(String token, Context context, Privacy privacy) {
        Mode mode = context.mode();
        if (token.equals("activity")) {
            return switch (mode) {
                case MENU -> "In menus";
                case SINGLEPLAYER -> "Singleplayer";
                case MULTIPLAYER -> "Multiplayer";
            };
        }
        if (mode == Mode.MENU && !GLOBAL.contains(token)) return "";
        if (token.equals("server")) {
            if (!privacy.showServerName()) return "";
            if (mode == Mode.SINGLEPLAYER) return "Singleplayer";
        }
        if (token.equals("server_name") && (mode != Mode.MULTIPLAYER || !privacy.showServerName())) return "";
        if (token.equals("world_name") && (mode != Mode.SINGLEPLAYER || !privacy.showWorldName())) return "";
        if ((token.equals("x") || token.equals("y") || token.equals("z")) && !privacy.showCoordinates()) return "";
        return context.values().getOrDefault(token, "");
    }

    /** Elapsed connection/session time, deliberately independent of the operating system locale. */
    public static String formatDuration(long seconds) {
        seconds = Math.max(0, seconds);
        return seconds < 3600
                ? String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    /** Worker-owned timing policy; the caller supplies monotonic time and the latest snapshot. */
    static final class PublishPolicy {
        private static final long MIN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);
        private static final long KEEP_ALIVE_NANOS = TimeUnit.SECONDS.toNanos(60);
        private String lastPayload;
        private boolean hasPublished;
        private boolean hasNonEmptyPublish;
        private long lastPublishNanos;
        private long lastNonEmptyPublishNanos;

        /** -1 skips a duplicate, 0 publishes now, a positive result schedules a fresh snapshot. */
        long delayNanos(String payload, long nowNanos) {
            if (hasPublished && Objects.equals(lastPayload, payload)
                    && nowNanos - lastPublishNanos < KEEP_ALIVE_NANOS) return -1;
            // Null is a clear operation, which must always bypass the nonempty publish limit.
            if (payload == null || !hasNonEmptyPublish) return 0;
            return Math.max(0, MIN_INTERVAL_NANOS - (nowNanos - lastNonEmptyPublishNanos));
        }

        /** Call only after IPC has successfully acknowledged the activity. */
        void published(String payload, long nowNanos) {
            hasPublished = true;
            lastPayload = payload;
            lastPublishNanos = nowNanos;
            if (payload != null) {
                hasNonEmptyPublish = true;
                lastNonEmptyPublishNanos = nowNanos;
            }
        }

        void reset() {
            hasPublished = false;
            hasNonEmptyPublish = false;
            lastPayload = null;
        }
    }
}
