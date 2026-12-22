package vorga.phazeclient.implement.features.modules.other;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.TextVisitFactory;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Formatting;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Matches the visible chat line across style boundaries and skips outgoing echoes. */
public final class MentionHighlight extends Module {
    private static final MentionHighlight INSTANCE = new MentionHighlight();
    public final SectionSetting matchSection = new SectionSetting("Match");
    public final BooleanSetting matchUsername = new BooleanSetting(
            "Match Your Username",
            "Require your whole username. Disable to match it inside longer names"
    ).setValue(true);
    public final TextSetting extraTriggers = new TextSetting(
            "Extra Triggers",
            "Comma-separated whole words or phrases (case-insensitive)"
    ).setText("");
    public final SectionSetting visualSection = new SectionSetting("Visual");
    public final BooleanSetting recolor = new BooleanSetting(
            "Recolor Match",
            "Tint the matched word with the highlight color"
    ).setValue(true);
    public final ColorSetting highlightColor = new ColorSetting(
            "Highlight Color",
            "Color applied to matched substrings"
    ).setColor(0xFFFFAA00).noAlpha().popupRow();
    public final BooleanSetting bold = new BooleanSetting(
            "Bold",
            "Render the matched substring in bold"
    ).setValue(true);
    public final BooleanSetting underline = new BooleanSetting(
            "Underline",
            "Underline the matched substring"
    ).setValue(false);
    public final SectionSetting soundSection = new SectionSetting("Sound");
    public final BooleanSetting playSound = new BooleanSetting(
            "Play Sound",
            "Ping sound when a mention is received"
    ).setValue(true);
    public final ValueSetting volume = new ValueSetting(
            "Volume",
            "Sound volume (0.0 = mute, 1.0 = full)"
    ).range(0.0F, 1.0F).step(0.05F).setValue(0.6F);
    public final ValueSetting pitch = new ValueSetting(
            "Pitch",
            "Sound pitch multiplier"
    ).range(0.5F, 2.0F).step(0.05F).setValue(1.4F);
    private static final long SOUND_COOLDOWN_MS = 350L;
    private static final long ECHO_WINDOW_MS = 2000L;
    private volatile String lastOutgoing = null;
    private volatile long lastOutgoingAtMs = 0L;
    private long lastSoundAtMs = 0L;
    private Pattern compiledTriggers;
    private Pattern authorName;
    private String authorNameSource;
    private String compiledTriggersFromText = null;
    private MentionHighlight() {
        super("mention_highlight", "Mention Highlight", ModuleCategory.UTILITIES);
        matchUsername.setFullWidth(true);
        extraTriggers.setFullWidth(true);
        recolor.setFullWidth(true);
        highlightColor.setFullWidth(true);
        bold.setFullWidth(true);
        underline.setFullWidth(true);
        playSound.setFullWidth(true);
        volume.setFullWidth(true);
        pitch.setFullWidth(true);
        setup(
                matchSection, matchUsername, extraTriggers,
                visualSection, recolor, highlightColor, bold, underline,
                soundSection, playSound, volume, pitch
        );
    }
    public static MentionHighlight getInstance() {
        return INSTANCE;
    }
    @Override
    public String getDescription() {
        return "Highlights mentions of your name in chat and plays a ping sound";
    }
    @Override
    public String getIcon() {
        return "mention_highlight.png";
    }
    @Override
    public float getIconSize() {
        return 21.0F;
    }
    public void markOutgoing(String content) {
        if (!isEnabled() || content == null) {
            return;
        }
        lastOutgoing = normalizeForEcho(content);
        lastOutgoingAtMs = System.currentTimeMillis();
    }
    public void markOutgoing() {
        markOutgoing("");
    }
    public Text processIncoming(Text original) {
        if (!isEnabled() || original == null) {
            return original;
        }

        String flat = TextVisitFactory.removeFormattingCodes(original);
        if (flat == null || flat.isEmpty()) {
            return original;
        }

        // Self-author skip: parse the sender name out of the chat
        // header and bail if it equals our own username. Covers the
        // common server formats:
        //   <Vorga> hi
        //   [VIP] Vorga: hi
        //   [Lobby] [Owner] Vorga » hi
        // Done before the trigger search because our own username is
        // also a valid trigger - matching it on our own messages was
        // pinging the user every time they typed.
        MinecraftClient mcc = MinecraftClient.getInstance();
        String selfName = (mcc != null && mcc.player != null)
                ? mcc.player.getGameProfile().name()
                : null;
        if (selfName != null && !selfName.isEmpty() && isSelfAuthored(flat, selfName)) {
            return original;
        }

        Matcher matches = resolveTriggers(selfName).matcher(flat);
        if (!matches.find()) return original;

        // Self-echo skip: only swallow the row if it actually
        // contains our recently-sent content. The earlier "consume
        // first incoming mention" approach mis-fired whenever a
        // teammate pinged you within seconds of your own send -
        // their message got silently muted because the latch was
        // still armed. Match by substring (server prefixes the line
        // with "<Vorga>" / "[VIP] Vorga ›" etc.) and decay the
        // window so a missed echo can't permanently mute future
        // pings.
        long now = System.currentTimeMillis();
        String pending = lastOutgoing;
        if (pending != null && !pending.isEmpty()) {
            long age = now - lastOutgoingAtMs;
            if (age > ECHO_WINDOW_MS) {
                lastOutgoing = null;
            } else if (matchesOutgoingEcho(normalizeForEcho(flat), pending)) {
                lastOutgoing = null;
                return original;
            }
        }
        if (playSound.isValue() && now - lastSoundAtMs >= SOUND_COOLDOWN_MS) {
            playPingSound();
            lastSoundAtMs = now;
        }
        if (!recolor.isValue() && !bold.isValue() && !underline.isValue()) {
            return original;
        }

        return rebuildWithHighlights(original, flat, matches, buildHighlightStyle());
    }

    private Pattern resolveTriggers(String username) {
        String extras = extraTriggers.getText();
        boolean exact = matchUsername.isValue();
        String key = exact + "\0" + username + "\0" + extras;
        if (!key.equals(compiledTriggersFromText)) {
            compiledTriggers = compileTriggers(username, exact, extras);
            compiledTriggersFromText = key;
        }
        return compiledTriggers;
    }

    private static Pattern compileTriggers(String username, boolean exact, String extras) {
        var words = new ArrayList<String>();
        if (extras != null) {
            for (String raw : extras.split(",")) {
                String word = raw.strip();
                if (!word.isEmpty()) words.add(word);
            }
        }
        boolean hasName = username != null && !username.isEmpty();
        if (hasName && exact) words.add(username);
        words.sort((a, b) -> Integer.compare(b.length(), a.length()));
        words.replaceAll(Pattern::quote);
        String pattern = words.isEmpty() ? "(?!)" : "(?<!\\w)(?:" + String.join("|", words) + ")(?!\\w)";
        if (hasName && !exact) pattern += "|" + Pattern.quote(username);
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    }

    // Both passes use Minecraft's formatting iterator. Its callback index restarts for each
    // component, so track UTF-16 offsets in the entire visible line for regex ranges.
    private static Text rebuildWithHighlights(Text original, String flat, Matcher matches, Style highlight) {
        MutableText result = Text.empty();
        class Runs implements net.minecraft.text.CharacterVisitor {
            int offset, start;
            boolean hasMatch = true;
            Style base, applied;
            boolean highlighted;

            public boolean accept(int ignored, Style style, int codePoint) {
                if (hasMatch && offset >= matches.end()) hasMatch = matches.find();
                boolean active = hasMatch && offset >= matches.start();
                if (style != base || active != highlighted) {
                    flush();
                    base = style;
                    highlighted = active;
                    applied = active ? highlight.withParent(style) : style;
                }
                offset += Character.charCount(codePoint);
                return true;
            }

            void flush() {
                if (start < offset) result.append(Text.literal(flat.substring(start, offset)).setStyle(applied));
                start = offset;
            }
        }
        Runs runs = new Runs();
        TextVisitFactory.visitFormatted(original, Style.EMPTY, runs);
        runs.flush();
        return result;
    }
    private Style mergeStyles(Style base, Style highlight) {
        Style s = base;
        TextColor color = highlight.getColor();
        if (color != null) {
            s = s.withColor(color);
        }
        if (highlight.isBold()) {
            s = s.withBold(true);
        }
        if (highlight.isUnderlined()) {
            s = s.withUnderline(true);
        }
        return s;
    }
    private Style buildHighlightStyle() {
        Style s = Style.EMPTY;
        if (recolor.isValue()) {
            int rgb = highlightColor.getColor() & 0x00FFFFFF;
            s = s.withColor(TextColor.fromRgb(rgb));
        }
        if (bold.isValue()) {
            s = s.withBold(true);
        }
        if (underline.isValue()) {
            s = s.withUnderline(true);
        }
        return s;
    }
    private void playPingSound() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        SoundEvent event = SoundEvents.BLOCK_NOTE_BLOCK_PLING.value();
        float v = clamp(volume.getValue(), 0.0F, 1.0F);
        float p = clamp(pitch.getValue(), 0.5F, 2.0F);
        mc.getSoundManager().play(PositionedSoundInstance.ui(event, p, v));
    }
    private static float clamp(float v, float lo, float hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }
    private static String normalizeForEcho(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder out = new StringBuilder(s.length());
        boolean prevSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                out.append(c);
                prevSpace = false;
                continue;
            }
            if (Character.isWhitespace(c)) {
                if (!prevSpace) {
                    out.append(' ');
                    prevSpace = true;
                }
            }
        }
        int start = 0;
        int end = out.length();
        while (start < end && out.charAt(start) == ' ') start++;
        while (end > start && out.charAt(end - 1) == ' ') end--;
        return out.substring(start, end);
    }
    private static boolean matchesOutgoingEcho(String incoming, String pendingOutgoing) {
        if (incoming == null || pendingOutgoing == null
                || incoming.isEmpty() || pendingOutgoing.isEmpty()) {
            return false;
        }
        if (incoming.contains(pendingOutgoing) || pendingOutgoing.contains(incoming)) {
            return true;
        }
        if (pendingOutgoing.length() < 6) {
            return false;
        }
        String[] tokens = pendingOutgoing.split(" ");
        int matched = 0;
        for (String t : tokens) {
            if (t.length() < 3) continue;
            if (incoming.contains(t)) matched++;
        }
        return matched >= 2;
    }

    /**
     * Heuristic: does the message header identify <em>us</em> as
     * the author? Walks the leading portion of the row up to the
     * first {@code :} / {@code »} / {@code &gt;} (the typical chat
     * separators) and checks whether our username appears there.
     *
     * <p>The detector is intentionally simple - it does not try to
     * parse rank tags, prefixes, etc. The rule is "if the player's
     * name shows up before the first separator, treat the row as
     * self-authored". This matches every server format we've seen
     * in testing:
     * <ul>
     *   <li>{@code <Vorga> hi}</li>
     *   <li>{@code [VIP] Vorga: hi}</li>
     *   <li>{@code [Lobby] [Owner] Vorga » hi}</li>
     * </ul>
     * Edge case: if our username happens to appear inside a rank
     * tag (e.g. a player nicknamed "Vorga" with a custom title
     * "Vorga the Magnificent" said by someone else), we'd still
     * skip - but in practice usernames don't repeat in tag text on
     * MC servers.
     */
    private boolean isSelfAuthored(String flat, String selfName) {
        // Cap the header window so a long body containing our name
        // doesn't trip the heuristic. 80 chars covers any realistic
        // rank prefix + name combination on the servers we target.
        int max = Math.min(flat.length(), 80);
        int sep = -1;
        for (int i = 0; i < max; i++) {
            char c = flat.charAt(i);
            if (c == ':' || c == '»' || c == '>' || c == '\u203A') {
                sep = i;
                break;
            }
        }
        if (sep < 0) {
            return false;
        }
        if (!selfName.equals(authorNameSource)) {
            authorName = compileTriggers(selfName, true, null);
            authorNameSource = selfName;
        }
        return authorName.matcher(flat).region(0, sep).find();
    }
}
