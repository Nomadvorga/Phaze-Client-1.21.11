package vorga.phazeclient.implement.messenger;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.Team;
import net.minecraft.util.Formatting;
import vorga.phazeclient.base.util.ServerUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class AnarchyDetector {
    private static final int SCAN_TICKS = 10;
    public static final Pattern LABEL = MessengerWorldKeys.LABEL;

    private static volatile String current;
    private static ClientWorld world;
    private static int ticks;

    private AnarchyDetector() {
    }

    public static String current() {
        return current;
    }

    public static void tick(MinecraftClient client) {
        if (client.world != world) {
            world = client.world;
            current = null;
            ticks = 0;
        }
        if (world == null || ticks++ % SCAN_TICKS != 0) return;
        MessengerRealm network = MessengerRealm.forHost(ServerUtil.getCurrentServerHost());
        if (network == null) {
            current = null;
            return;
        }
        String found = scan(world.getScoreboard(), network);
        if (found != null) current = found;
    }

    private static String scan(Scoreboard scoreboard, MessengerRealm network) {
        ScoreboardObjective objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null) return null;
        List<ScoreboardEntry> entries = new ArrayList<>();
        for (ScoreboardEntry entry : scoreboard.getScoreboardEntries(objective)) {
            if (!entry.hidden()) entries.add(entry);
        }
        entries.sort((a, b) -> {
            int byValue = Integer.compare(a.value(), b.value());
            return byValue != 0 ? byValue : String.CASE_INSENSITIVE_ORDER.compare(b.owner(), a.owner());
        });
        for (ScoreboardEntry entry : entries) {
            Team team = scoreboard.getScoreHolderTeam(entry.owner());
            String line = Formatting.strip(Team.decorateName(team, entry.name()).getString());
            String label = network.parse(line);
            if (label != null) return label;
        }
        return network == MessengerRealm.FUNTIME ? network.parse(Formatting.strip(objective.getDisplayName().getString())) : null;
    }

    public static String normalize(String label) {
        return MessengerWorldKeys.normalize(label);
    }

    public static String parseFunTime(String line) {
        return MessengerRealm.FUNTIME.parse(line);
    }

    public static String parseHolyWorld(String line) {
        return MessengerRealm.HOLYWORLD.parse(line);
    }

    public static boolean isValidLabel(String label) {
        return MessengerWorldKeys.isValidLabel(label);
    }
}
