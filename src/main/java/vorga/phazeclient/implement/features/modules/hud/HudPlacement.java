package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.system.hud.HudScaleLimits;

/** Margins use the same units as a widget at its default scale. */
record HudPlacement(float anchorX, float anchorY, int offsetX, int offsetY) {
    private static final int SECOND_COLUMN = 70;
    static final HudPlacement ARMOR = new HudPlacement(1, 1, -10, -10);

    static HudPlacement forModule(String id) {
        return switch (id) {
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

    // Automatic neighbours may grow with their text, key size or extra rows.
    // Only look up the preceding row so dragged widgets stay independent.
    float rowY(RectHudModule owner, float screen, float height) {
        float top = y(screen, height);
        if (anchorX == 1 && anchorY == 1) {
            ArmorHud armor = ArmorHud.getInstance();
            if (armor.isEnabled() && armor.followsHudAnchor()) {
                top = Math.min(top, armor.getHudY() - height - 2 * HudScaleLimits.RENDER_MULTIPLIER);
            }
        }
        if (owner instanceof AudioSubtitlesHud) {
            var counter = TotemCounterHud.getInstance();
            if (counter.isEnabled() && counter.followsHudAnchor() && counter.getHudLayoutHeight() > 0) {
                top = Math.min(top, counter.getHudY() - height - 2 * HudScaleLimits.RENDER_MULTIPLIER);
            }
        }
        if (owner instanceof DirectionHud direction) {
            float inset = direction.topInset() * direction.getRenderHudScale();
            top = Math.max(top, below(0, DayCounterHud.getInstance()) + inset);
        }
        if (owner instanceof WailaHud) {
            DirectionHud direction = DirectionHud.getInstance();
            float edge = below(0, direction);
            if (edge > 0) top = Math.max(top, edge + direction.bottomInset() * direction.getRenderHudScale());
        }
        if (owner instanceof KeystrokesHud) top = below(top, SprintHud.getInstance());
        if (owner instanceof CpsHud) top = below(top, KeystrokesHud.getInstance());
        if (inSecondColumn() || owner instanceof CoordinatesHud) {
            RectHudModule previous = null;
            for (RectHudModule row : SecondColumn.WIDGETS) {
                if (row == owner) break;
                if (row.followsHudAnchor() && row.isEnabled() && row.getHudLayoutHeight() > 0) {
                    previous = row;
                }
            }
            if (previous != null) top = below(top, previous);
        }
        if (owner instanceof CoordinatesHud) top = below(below(top, KeystrokesHud.getInstance()), CpsHud.getInstance());
        if (owner instanceof PotionHud) top = below(top, CoordinatesHud.getInstance());
        if (owner instanceof MemoryHud) top = below(top, TimeHud.getInstance());
        if (owner instanceof vorga.phazeclient.implement.features.modules.other.Saturation) top = below(top, MemoryHud.getInstance());
        if (owner instanceof ComboCounterHud) top = below(below(top, MemoryHud.getInstance()),
                vorga.phazeclient.implement.features.modules.other.Saturation.getInstance());
        if (owner instanceof PvpMeleeHud) top = below(top, PvpHealthHud.getInstance());
        if (owner instanceof PvpProjectileHud) top = below(below(top, PvpHealthHud.getInstance()), PvpMeleeHud.getInstance());
        if (owner instanceof TeamViewHud) {
            top = below(top, PackDisplayHud.getInstance());
            top = below(below(below(top, PvpHealthHud.getInstance()), PvpMeleeHud.getInstance()), PvpProjectileHud.getInstance());
        }
        if (owner instanceof PackDisplayHud) top = below(top, ComboCounterHud.getInstance());
        return Math.max(0, Math.min(screen - height, top));
    }

    private static float below(float top, RectHudModule above) {
        if (!above.followsHudAnchor() || !above.isEnabled() || above.getHudLayoutHeight() <= 0) return top;
        return Math.max(top, above.anchoredBottom() + 2 * HudScaleLimits.RENDER_MULTIPLIER);
    }

    float columnX(RectHudModule owner, float screen, float width) {
        float left = x(screen, width);
        if (anchorX == 1 && anchorY == 0 && offsetX < 0) {
            MinimapHud map = MinimapHud.getInstance();
            if (map.isEnabled() && map.followsHudAnchor()) left = Math.max(0, left - map.getHudLayoutWidth());
        }
        if (owner instanceof PvpStatsHud || owner instanceof TeamViewHud) {
            float sidebar = ScoreboardHud.getInstance().sidebarWidth();
            if (sidebar > 0) left = Math.max(0, Math.min(left, screen - width - sidebar - 4 * HudScaleLimits.RENDER_MULTIPLIER));
        }
        if (!inSecondColumn()) return left;
        for (RectHudModule neighbour : LeftColumn.WIDGETS) {
            if (neighbour.isEnabled() && neighbour.followsHudAnchor()) {
                left = Math.max(left, neighbour.anchoredRight() + 4 * HudScaleLimits.RENDER_MULTIPLIER);
            }
        }
        return Math.max(0, Math.min(screen - width, left));
    }

    private boolean inSecondColumn() {
        return anchorX == 0 && anchorY == 0 && offsetX >= SECOND_COLUMN;
    }

    private static final class SecondColumn {
        static final RectHudModule[] WIDGETS = {FpsHud.getInstance(), MovementSpeedHud.getInstance(),
                SessionTimeHud.getInstance(), ServerAddressHud.getInstance(), PingHud.getInstance(),
                ReachHud.getInstance(), TpsHud.getInstance()};
    }

    private static final class LeftColumn {
        static final RectHudModule[] WIDGETS = {KeystrokesHud.getInstance(), CpsHud.getInstance()};
    }

    private static float position(float space, float anchor, int offset) {
        return Math.max(0, Math.min(space, anchor * space + offset * HudScaleLimits.RENDER_MULTIPLIER));
    }
}
