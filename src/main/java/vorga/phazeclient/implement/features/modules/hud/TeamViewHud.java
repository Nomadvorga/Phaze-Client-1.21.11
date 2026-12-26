package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.scoreboard.Team;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.world.GameMode;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.implement.features.modules.other.NickHider;
import vorga.phazeclient.mixins.TeamViewTabAccessor;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** Lists visible tab names in their original order, using the scoreboard's actual team membership. */
public final class TeamViewHud extends RectHudModule implements HudContent {
    private static final TeamViewHud INSTANCE = new TeamViewHud();
    public static TeamViewHud getInstance() { return INSTANCE; }

    public final BooleanSetting showHeader = new BooleanSetting("Show Header", "Show the number of team members listed").setValue(true);
    public final BooleanSetting teamColor = new BooleanSetting("Use Team Color", "Use your scoreboard team color for the header")
            .setValue(true).visible(showHeader::isValue);
    public final BooleanSetting showSelf = new BooleanSetting("Include Yourself", "Include your own tab entry").setValue(false);
    public final BooleanSetting spectators = new BooleanSetting("Include Spectators", "Include teammates in spectator mode").setValue(false);
    public final BooleanSetting showPing = new BooleanSetting("Show Ping", "Show latency unless hidden by Tab Editor").setValue(true);
    public final ValueSetting limit = new ValueSetting("Player Limit", "Maximum names shown before the remaining count")
            .range(1, 12).step(1).setValue(5);
    public final ColorSetting headerColor = new ColorSetting("Header Color", "Heading when no scoreboard color is used")
            .value(0xFF8DE7FF).noAlpha().visible(showHeader::isValue);
    public final ColorSetting pingColor = new ColorSetting("Ping Color", "Latency numbers").value(0xFFB8CAD8).noAlpha().visible(showPing::isValue);

    record Member(String name, String ping) {}
    private static final List<Member> EXAMPLE = List.of(new Member("AshGrove", "28 ms"), new Member("NoriSky", "42 ms"));
    private static final Member SELF = new Member("You", "19 ms");
    private final List<Member> online = new ArrayList<>();
    private final List<Member> rows = new ArrayList<>();
    private WeakReference<Team> team = new WeakReference<>(null);
    private int ticks, inset, width, firstY, headingInk;
    private String header;

    private TeamViewHud() {
        super("team_view_hud", "Team View", 0, 0, 1);
        settings().remove(showBrackets);
        settings().remove(bracketColor);
        setup(new SectionSetting("Roster"), showSelf, spectators, limit,
                new SectionSetting("Header"), showHeader, teamColor, headerColor,
                new SectionSetting("Ping Options"), showPing, pingColor);
        pair(showHeader, teamColor);
        pair(showPing, pingColor);
    }
    @Override public String getIcon() { return "team_view_hud.png"; }
    @Override public String getDescription() { return "Lists teammates visible on your player list and their ping"; }

    @Override public void deactivate() {
        online.clear();
        rows.clear();
        team.clear();
        ticks = 0;
    }

    @Override public void tickHud(MinecraftClient client) {
        Team current = client.player == null || client.world == null ? null : client.player.getScoreboardTeam();
        if (current == null) {
            if (!online.isEmpty() || team.get() != null) deactivate();
            return;
        }
        if (team.refersTo(current) && --ticks > 0) return;
        if (!team.refersTo(current)) team = new WeakReference<>(current);
        ticks = 5;
        online.clear();
        var tab = client.inGameHud.getPlayerListHud();
        var editor = TabEditor.getInstance();
        // Use the same capped and filtered list as Tab. Keep server aliases and Nick Hider applied.
        for (PlayerListEntry entry : ((TeamViewTabAccessor) tab).phaze$visibleTeamEntries()) {
            if (entry.getScoreboardTeam() != current) continue;
            if (!showSelf.isValue() && client.player.getUuid().equals(entry.getProfile().id())) continue;
            if (!spectators.isValue() && entry.getGameMode() == GameMode.SPECTATOR) continue;
            Text display = entry.getDisplayName();
            if (display == null) display = Text.literal(entry.getProfile().name());
            String name = Formatting.strip(NickHider.getInstance().rewrite(display).getString()).strip();
            if (name.isEmpty()) continue;
            int ping = entry.getLatency();
            boolean hide = ping < 0 || (editor.isEnabled() && editor.hidesPing(ping));
            online.add(new Member(name, hide ? "" : ping + " ms"));
        }
    }

    int count(boolean example) { return example ? EXAMPLE.size() + (showSelf.isValue() ? 1 : 0) : online.size(); }
    Member member(boolean example, int index) {
        if (!example) return online.get(index);
        return index < EXAMPLE.size() ? EXAMPLE.get(index) : SELF;
    }

    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        boolean example = editing && online.isEmpty();
        int total = count(example);
        if (total == 0) return null;
        var font = client.textRenderer;
        Team current = team.get();
        Integer accent = current != null && teamColor.isValue() ? current.getColor().getColorValue() : null;
        headingInk = accent == null ? headerColor.getColor() : 0xFF000000 | accent;
        header = showHeader.isValue() ? "Team (" + total + ")" : "";
        int longest = font.getWidth(header);
        int shown = Math.min(limit.getInt(), total);
        rows.clear();
        for (int i = 0; i < shown; i++) {
            Member entry = member(example, i);
            String name = font.trimToWidth(entry.name, 112);
            String latency = showPing.isValue() ? entry.ping : "";
            rows.add(name.equals(entry.name) && latency.equals(entry.ping) ? entry : new Member(name, latency));
            longest = Math.max(longest, font.getWidth(name) + (latency.isEmpty() ? 0 : 8 + font.getWidth(latency)));
        }
        if (shown < total) {
            String more = "+" + (total - shown) + " more";
            rows.add(new Member(more, ""));
            longest = Math.max(longest, font.getWidth(more));
        }
        inset = background.isValue() ? 4 : 0;
        firstY = inset + (inset == 0 ? 0 : 1);
        width = Math.max(longest + inset * 2, inset > 0 ? 56 : 0);
        int lines = rows.size() + (header.isEmpty() ? 0 : 1);
        return new Bounds(width, lines * 10 + inset * 2);
    }

    @Override public void paint(DrawContext context, MinecraftClient client, boolean editing) {
        int y = firstY;
        boolean shadow = textShadow.isValue();
        var font = client.textRenderer;
        if (!header.isEmpty()) {
            context.drawText(font, header, inset, y, headingInk, shadow);
            y += 10;
        }
        for (Member row : rows) {
            context.drawText(font, row.name, inset, y, textColor.getColor(), shadow);
            if (!row.ping.isEmpty()) {
                context.drawText(font, row.ping, width - inset - font.getWidth(row.ping), y, pingColor.getColor(), shadow);
            }
            y += 10;
        }
    }
}
