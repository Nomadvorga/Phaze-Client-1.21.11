package vorga.phazeclient.fps;

import java.util.List;
import java.util.ArrayList;

/** Shared test-only classification by stable module ID. Describes drawing work, not measured cost. */
public enum HudSelection {
    ALL, SIMPLE, COMPLEX;

    public record Widget(String id, String label) {}

    public static final List<Widget> SPECIALIZED = List.of(
            new Widget("minimap_hud", "Minimap"), new Widget("paper_doll", "PaperDoll"),
            new Widget("cooldowns", "Cooldowns"), new Widget("inventory_hud", "Inventory"),
            new Widget("armor_hud", "Armor"), new Widget("keystrokes_hud", "Keystrokes"),
            new Widget("potion_hud", "Potions"), new Widget("scoreboard_hud", "Scoreboard"),
            new Widget("team_view_hud", "Team View"));

    public boolean includes(String id) {
        if (this == ALL) return true;
        if (id.equals("nametag_hud")) return false; // Rendered in the 3D world pass.
        return (this == COMPLEX) == SPECIALIZED.stream().anyMatch(widget -> widget.id.equals(id));
    }

    /** Same sequence in the desktop Markdown report and in the development runner. */
    public static List<String> breakdown() {
        var names = new ArrayList<String>();
        for (String prefix : List.of("", "chat-")) {
            names.add(prefix + "off");
            for (String effect : List.of("text", "both")) {
                names.add(prefix + "simple-" + effect);
                names.add(prefix + "complex-" + effect);
            }
            names.add(prefix + "off");
        }
        int count = 0;
        for (Widget widget : SPECIALIZED) {
            names.add("widget-" + widget.id);
            if (++count % 3 == 0) names.add("chat-off");
        }
        if (count % 3 != 0) names.add("chat-off");
        return List.copyOf(names);
    }
}
