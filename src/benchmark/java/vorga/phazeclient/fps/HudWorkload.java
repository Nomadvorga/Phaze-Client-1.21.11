package vorga.phazeclient.fps;

import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.rule.GameRules;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.TitlesHud;

import java.util.List;
import java.util.Set;

/** Shared exclusively by the isolated GameTest suite and the optional tester distribution. */
public record HudWorkload(boolean off, boolean chat, float scale, boolean background, int radius,
                          int rounding, boolean border, HudSelection selection, String only) {
    public static final long SEED = 47450620261202L;

    public static boolean isHud(Module module) {
        return module instanceof RectHudModule || module.getCategory() == ModuleCategory.HUD
                || module.getSecondaryCategory() == ModuleCategory.HUD;
    }

    public List<String> configure(MinecraftClient client) {
        client.setScreen(chat() ? new ChatScreen("", false) : null);
        var modules = Main.getInstance().getModuleProvider().getModules();
        for (Module module : modules) {
            if (module instanceof RectHudModule panel) {
                panel.resetHudTransform();
                panel.setHudScale(scale());
                check(panel.getHudScale() == scale(), "Scale mismatch " + panel.getName());
                panel.showWhileTyping.setValue(false);
                panel.background.setValue(background());
                panel.backgroundBlurRadius.setValue(radius());
                panel.cornerRounding.setValue(rounding());
                panel.border.setValue(border());
                check(panel.drawsBackground() == background() && panel.backgroundBlurRadius.getValue() == radius()
                        && panel.cornerRounding.getValue() == rounding(), "Effects mismatch " + panel.getName());
                panel.borderThickness.setValue(1);
                panel.textColor.setColor(0xFFFFFFFF);
                boolean enabled = !off && selection.includes(module.getIdentifier())
                        && (only == null || only.equals(module.getIdentifier()));
                panel.setStateSilent(enabled);
                check(panel.isEnabled() == enabled, "Widget enable mismatch " + panel.getName());
            } else {
                boolean hud = isHud(module);
                boolean enabled = !off && only == null && selection == HudSelection.ALL && hud;
                module.setStateSilent(enabled);
                check(!hud || enabled == module.isEnabled(), "HUD module state mismatch " + module.getName());
            }
        }
        TitlesHud.getInstance().preview.setValue(true);
        PaperDoll.getInstance().autoHide.setValue(false);
        PaperDoll.getInstance().hideDuringScreens.setValue(false);
        client.getToastManager().clear();
        client.getInactivityFpsLimiter().onInput();
        BatchedHudBuffer.INSTANCE.invalidate();
        var panels = modules.stream().filter(m -> m instanceof RectHudModule && m.isEnabled()).map(Module::getName).toList();
        if (only != null) check(panels.size() == 1, "Missing widget " + only);
        else if (selection == HudSelection.COMPLEX) check(panels.size() == HudSelection.SPECIALIZED.size(), "Incomplete complex HUD group");
        return panels;
    }

    private static void check(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    public static void prepareWorld(MinecraftServer server) {
        var level = server.getOverworld();
        level.getGameRules().setValue(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().setValue(GameRules.ADVANCE_WEATHER, false, server);
        level.getGameRules().setValue(GameRules.DO_MOB_SPAWNING, false, server);
        level.setTimeOfDay(6000);
        level.setWeather(0, 0, false, false);
        for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++)
            level.setBlockState(new BlockPos(x, 80, z), ((x + z) % 2 == 0 ? Blocks.STONE : Blocks.STONE_BRICKS).getDefaultState());
        for (int x = -6; x <= 6; x++) for (int y = 81; y <= 85; y++)
            level.setBlockState(new BlockPos(x, y, 4), (x % 2 == 0 ? Blocks.OAK_PLANKS : Blocks.STONE_BRICKS).getDefaultState());
        var player = server.getPlayerManager().getPlayerList().getFirst();
        player.teleport(level, 0.5, 81, 0.5, Set.of(), 0, 0, false);
        player.clearStatusEffects();
        player.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, -1, 1, false, false, true));
        player.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, -1, 0, false, false, true));
        player.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        player.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
        player.equipStack(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
        player.equipStack(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        Item[] items = {Items.DIAMOND, Items.GOLD_INGOT, Items.IRON_INGOT, Items.GRASS_BLOCK, Items.OAK_LOG,
                Items.STONE, Items.APPLE, Items.EMERALD, Items.REDSTONE};
        for (int slot = 0; slot < 36; slot++) player.getInventory().setStack(slot, new ItemStack(items[slot % items.length], 64));
        player.getInventory().setSelectedSlot(0);
        player.setExperienceLevel(30);
        player.setHealth(20);
        player.getHungerManager().setFoodLevel(20);
        player.currentScreenHandler.sendContentUpdates();
    }
}
