package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.text.Text;
import net.minecraft.util.math.Direction;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.SprintHud;
import vorga.phazeclient.implement.features.modules.input.AutoSprint;
import java.util.Locale;

final class HudInfoText {
    private HudInfoText() { }
    static String getSprintHudText(MinecraftClient client) {
        SprintHud hud = SprintHud.getInstance();
        boolean icons = hud.iconMode.isValue();
        if (client.player == null || client.options == null) return icons ? "Idle" : "Not Sprinting";
        boolean sneak = client.options.sneakKey.isPressed() || client.player.isSneaking();
        if (client.player.hasVehicle() && hud.showRidingText.isValue()) {
            boolean dismount = sneak && hud.descendingText.isValue();
            if (icons) return dismount ? "Dismount" : "Riding";
            return dismount ? "Riding (Dismounting)" : "Riding";
        }
        if (client.player.getAbilities().flying) {
            boolean descend = sneak && hud.descendingText.isValue();
            if (icons) return descend ? "Down" : "Flying";
            return hud.displayLabel(hud.flyingText) + (descend ? " (Descending)" : "");
        }
        if (sneak) return icons ? "Sneak" : hud.displayLabel(hud.sneakingText) + " (Key Held)";
        boolean held = client.options.sprintKey.isPressed();
        if (!held && !client.player.isSprinting()) return icons ? "Idle" : "Not Sprinting";
        AutoSprint module = AutoSprint.getInstance();
        boolean auto = module.isEnabled() && module.showInSprintHud.isValue();
        if (icons) return auto ? "Auto" : held ? "Held" : "Sprint";
        return hud.displayLabel(hud.sprintingText) + (auto ? " (AutoSprint)" : held ? " (Key Held)" : " (Vanilla)");
    }
    static String wrapTextWithBrackets(String text, RectHudModule module) {
        return module != null && !module.background.isValue() && module.showBrackets.isValue() ? "[" + text + "]" : text;
    }
    static int getBiomeColor(String biome) {
        return switch (biome) {
            case "river", "frozen_river" -> 0x55AAFF;
            case "ocean", "deep_ocean", "cold_ocean", "deep_cold_ocean", "lukewarm_ocean", "deep_lukewarm_ocean" -> 0x3388DD;
            case "warm_ocean" -> 0x55CCEE;
            case "frozen_ocean", "deep_frozen_ocean" -> 0xAADDFF;
            case "desert" -> 0xFFDD55;
            case "beach" -> 0xFFEE88;
            case "snowy_beach" -> 0xDDEEFF;
            case "plains", "sunflower_plains" -> 0x88DD44;
            case "meadow" -> 0x77DD66;
            case "forest", "flower_forest" -> 0x44BB33;
            case "birch_forest", "old_growth_birch_forest" -> 0x88CC55;
            case "dark_forest" -> 0x336622;
            case "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga" -> 0x559944;
            case "snowy_taiga" -> 0xDDEEFF;
            case "snowy_plains", "ice_spikes", "snowy_slopes", "frozen_peaks" -> 0xFFFFFF;
            case "jungle", "bamboo_jungle", "sparse_jungle" -> 0x33BB22;
            case "savanna", "savanna_plateau", "windswept_savanna" -> 0xBBAA44;
            case "badlands", "eroded_badlands", "wooded_badlands" -> 0xDD7733;
            case "swamp", "mangrove_swamp" -> 0x668855;
            case "mushroom_fields" -> 0xCC77CC;
            case "stony_shore", "windswept_hills", "windswept_gravelly_hills", "windswept_forest", "stony_peaks" -> 0xAAAAAA;
            case "grove" -> 0xBBDDAA;
            case "jagged_peaks" -> 0xCCDDEE;
            case "cherry_grove" -> 0xFFAACC;
            case "the_nether", "nether_wastes" -> 0xFF5533;
            case "soul_sand_valley" -> 0x774433;
            case "crimson_forest" -> 0xDD3344;
            case "warped_forest" -> 0x22BBAA;
            case "basalt_deltas" -> 0x888888;
            case "the_end", "end_highlands", "end_midlands", "end_barrens", "small_end_islands" -> 0xDDDD88;
            case "the_void" -> 0x555555;
            case "deep_dark" -> 0x224455;
            case "lush_caves", "dripstone_caves" -> 0x66BB55;
            default -> 0xFFFF55;
        };
    }
    static String toTitleCase(String value) {
        StringBuilder result = new StringBuilder();
        for (String part : value.replace('_', ' ').split(" ")) {
            if (part.isEmpty()) continue;
            if (!result.isEmpty()) result.append(' ');
            result.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return result.isEmpty() ? value : result.toString();
    }
    static String getFacingShort(Direction direction) {
        return switch (direction) { case NORTH -> "N"; case SOUTH -> "S"; case EAST -> "E"; case WEST -> "W"; default -> ""; };
    }
    static String getFacing8Point(float yaw) {
        float normalized = (yaw % 360 + 360) % 360;
        if (normalized >= 337.5F || normalized < 22.5F) return "S";
        if (normalized < 67.5F) return "SW";
        if (normalized < 112.5F) return "W";
        if (normalized < 157.5F) return "NW";
        if (normalized < 202.5F) return "N";
        if (normalized < 247.5F) return "NE";
        return normalized < 292.5F ? "E" : "SE";
    }
    static String getDirectionXSign(String facing) {
        return switch (facing) { case "E", "NE", "SE" -> "+"; case "W", "NW", "SW" -> "-"; default -> ""; };
    }
    static String getDirectionZSign(String facing) {
        return switch (facing) { case "S", "SE", "SW" -> "+"; case "N", "NE", "NW" -> "-"; default -> ""; };
    }
    static int getServerPing(MinecraftClient client) {
        if (client.getNetworkHandler() == null || client.player == null) return 0;
        PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
        return entry == null ? 0 : Math.max(0, entry.getLatency());
    }
    static String getKeyLabel(Text text) {
        String value = text == null ? "" : text.getString();
        if (value.isBlank()) return "?";
        return (value.length() > 3 ? value.substring(0, 3) : value).toUpperCase(Locale.ROOT);
    }
    static String getEffectName(StatusEffectInstance effect) {
        String name = effect.getEffectType().value().getName().getString();
        return effect.getAmplifier() >= 1 ? name + " " + toRoman(effect.getAmplifier() + 1) : name;
    }
    static String toRoman(int number) {
        return switch (number) { case 2 -> "II"; case 3 -> "III"; case 4 -> "IV"; case 5 -> "V";
            case 6 -> "VI"; case 7 -> "VII"; case 8 -> "VIII"; case 9 -> "IX"; case 10 -> "X"; default -> String.valueOf(number); };
    }
    static String formatEffectDuration(StatusEffectInstance effect) {
        if (effect.isInfinite()) return "\u221E";
        int seconds = Math.max(0, effect.getDuration() / 20);
        int minutes = seconds / 60, rest = seconds % 60;
        return (minutes < 10 ? "0" : "") + minutes + (rest < 10 ? ":0" : ":") + rest;
    }
}
