package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.system.hud.HudScaleLimits;
import vorga.phazeclient.implement.features.modules.overlay.Saturation;

import java.util.IdentityHashMap;
import java.util.Map;

/** Margins use the same units as a widget at its default scale. */
record HudPlacement(float anchorX, float anchorY, int offsetX, int offsetY) {
    private static final int SECOND_COLUMN = 70;
    private static final float GAP = 2 * HudScaleLimits.RENDER_MULTIPLIER;

    static HudPlacement forModule(String id) {
        return switch (id) {
            case "armor_hud" -> new HudPlacement(1, 1, -10, -10);
            case "keystrokes_hud" -> new HudPlacement(0, 0, 10, 46);
            case "cps_hud" -> new HudPlacement(0, 0, 10, 103);
            case "fps_hud" -> new HudPlacement(0, 0, SECOND_COLUMN, 46);
            case "server_address_hud" -> new HudPlacement(0, 0, SECOND_COLUMN, 66);
            case "ping_hud" -> new HudPlacement(0, 0, SECOND_COLUMN, 86);
            case "reach_hud" -> new HudPlacement(0, 0, SECOND_COLUMN, 106);
            case "tps_hud" -> new HudPlacement(0, 0, SECOND_COLUMN, 126);
            case "coordinates_hud" -> new HudPlacement(0, 0, 10, 148);
            case "sprint_hud" -> new HudPlacement(0, 0, 10, 6);
            case "movement_speed_hud" -> new HudPlacement(0, 0, SECOND_COLUMN, 46);
            case "potion_hud" -> new HudPlacement(0, .5f, 10, 46);
            case "time_hud" -> new HudPlacement(1, 0, -10, 10);
            case "session_time_hud" -> new HudPlacement(0, 0, 90, 46);
            case "memory_hud" -> new HudPlacement(1, 0, -10, 50);
            case "combo_counter_hud" -> new HudPlacement(1, 0, -10, 90);
            case "direction_hud" -> new HudPlacement(.5f, 0, 0, 17);
            case "day_counter_hud" -> new HudPlacement(.5f, 0, 0, 0);
            case "waila_hud" -> new HudPlacement(.5f, 0, 0, 56);
            case "health_indicator" -> new HudPlacement(.5f, 1, 0, -66);
            case "consumable" -> new HudPlacement(0, 1, 10, -10);
            case "inventory_hud" -> new HudPlacement(0, 1, 10, -34);
            case "saturation" -> new HudPlacement(1, 0, -10, 70);
            case "cooldowns" -> new HudPlacement(.5f, 1, -140, -86);
            case "totem_counter_hud" -> new HudPlacement(1, 1, -10, -10);
            case "minimap_hud" -> new HudPlacement(1, 0, 0, 0);
            case "item_tracker_hud" -> new HudPlacement(0, .5f, 10, 75);
            case "audio_subtitles_hud" -> new HudPlacement(1, 1, 0, -25);
            case "markers_hud" -> new HudPlacement(.5f, 1, 130, -52);
            case "pvp_health_hud" -> new HudPlacement(1, 0, -86, 50);
            case "pvp_melee_hud" -> new HudPlacement(1, 0, -86, 70);
            case "pvp_projectile_hud" -> new HudPlacement(1, 0, -86, 90);
            case "team_view_hud" -> new HudPlacement(1, 0, -10, 138);
            case "titles_hud" -> new HudPlacement(.5f, .5f, 0, 0);
            case "better_f3_hud" -> new HudPlacement(0, 0, 0, 0);
            case "pack_display_hud" -> new HudPlacement(1, 0, -10, 112);
            default -> null; // Vanilla overlays and models have their own positioning rules.
        };
    }

    float x(float screen, float size) { return position(screen - size, anchorX, offsetX); }
    float y(float screen, float size) { return position(screen - size, anchorY, offsetY); }

    float rowY(RectHudModule owner, float screen, float height) {
        Column column = Columns.BY_WIDGET.get(owner);
        if (column == null) return y(screen, height);
        return column.top(owner, screen);
    }

    // The holder is lazy because each singleton constructs its placement before registration.
    // Branches of a column can join at the same row without querying another widget's position.
    private static final class Columns {
        static final Map<RectHudModule, Column> BY_WIDGET = new IdentityHashMap<>();
        static final RectHudModule[] KEYS = {KeystrokesHud.getInstance(), CpsHud.getInstance()};
        static final Column PVP = new Column(false, PvpHealthHud.getInstance(), PvpMeleeHud.getInstance(),
                PvpProjectileHud.getInstance());
        static {
            Column keys = new Column(false, SprintHud.getInstance(), KeystrokesHud.getInstance(), CpsHud.getInstance());
            Column metrics = new Column(false, FpsHud.getInstance(), MovementSpeedHud.getInstance(),
                    SessionTimeHud.getInstance(), ServerAddressHud.getInstance(), PingHud.getInstance(),
                    ReachHud.getInstance(), TpsHud.getInstance());
            new Column(false, CoordinatesHud.getInstance(), PotionHud.getInstance()).after(keys, metrics);
            Column status = new Column(false, TimeHud.getInstance(), MemoryHud.getInstance(),
                    Saturation.getInstance(), ComboCounterHud.getInstance(), PackDisplayHud.getInstance());
            new Column(false, TeamViewHud.getInstance()).after(status, PVP);
            new Column(true, ArmorHud.getInstance(), TotemCounterHud.getInstance(), AudioSubtitlesHud.getInstance());
            new Column(false, DayCounterHud.getInstance(), DirectionHud.getInstance(), WailaHud.getInstance());
        }
    }

    private static final class Column {
        private final boolean upwards;
        private final RectHudModule[] rows;
        private Column[] above = {};

        Column(boolean upwards, RectHudModule... rows) {
            this.upwards = upwards;
            this.rows = rows;
            for (RectHudModule row : rows) Columns.BY_WIDGET.put(row, this);
        }

        void after(Column... above) { this.above = above; }

        float top(RectHudModule owner, float screen) {
            float edge = upwards ? screen : 0;
            for (Column branch : above) edge = Math.max(edge, branch.scan(null, screen, 0));
            return scan(owner, screen, edge);
        }

        private float scan(RectHudModule owner, float screen, float edge) {
            for (RectHudModule row : rows) {
                float height = row.getHudLayoutHeight();
                if (row != owner && (!row.followsHudAnchor() || !row.isEnabled() || height <= 0)) continue;
                float origin = row.placement().y(screen, height);
                float top = upwards ? Math.min(origin, edge - height) : Math.max(origin, edge + row.topOverhang());
                top = Math.max(0, Math.min(screen - height, top));
                if (row == owner) return top;
                edge = upwards ? top - GAP : top + height + row.bottomOverhang() + GAP;
            }
            return edge;
        }
    }

    float columnX(RectHudModule owner, float screen, float width) {
        float left = x(screen, width);
        if (anchorX == 1 && anchorY == 0 && offsetX < 0) {
            MinimapHud map = MinimapHud.getInstance();
            if (map.isEnabled() && map.followsHudAnchor()) left = Math.max(0, left - map.getHudLayoutWidth());
        }
        if (Columns.BY_WIDGET.get(owner) == Columns.PVP || owner == TeamViewHud.getInstance()) {
            float sidebar = ScoreboardHud.getInstance().sidebarWidth();
            if (sidebar > 0) left = Math.max(0, Math.min(left, screen - width - sidebar - 4 * HudScaleLimits.RENDER_MULTIPLIER));
        }
        if (!inSecondColumn()) return left;
        for (RectHudModule neighbour : Columns.KEYS) {
            if (neighbour.isEnabled() && neighbour.followsHudAnchor()) {
                float size = neighbour.getHudLayoutWidth();
                float right = neighbour.placement().x(screen, size) + size;
                left = Math.max(left, right + 4 * HudScaleLimits.RENDER_MULTIPLIER);
            }
        }
        return Math.max(0, Math.min(screen - width, left));
    }

    private boolean inSecondColumn() {
        return anchorX == 0 && anchorY == 0 && offsetX >= SECOND_COLUMN;
    }

    private static float position(float space, float anchor, int offset) {
        return Math.max(0, Math.min(space, anchor * space + offset * HudScaleLimits.RENDER_MULTIPLIER));
    }
}
