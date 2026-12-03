package vorga.phazeclient.implement.features.modules.hud;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.world.Difficulty;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.hud.PaperDollRenderer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Actual native icons and worn equipment, before any fixture-triggered resource reload. */
public final class DiamondArmorClientTest implements FabricClientGameTest {
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Item[] ITEMS = {Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};

    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        Map<Module, Boolean> states = new LinkedHashMap<>();
        context.runOnClient(client -> {
            for (Module module : Main.getInstance().getModuleProvider().getModules()) {
                states.put(module, module.state);
                module.setStateSilent(false);
            }
            client.options.pauseOnLostFocus = false;
            client.options.getGuiScale().setValue(2);
            client.options.getViewDistance().setValue(2);
        });
        context.getInput().resizeWindow(1600, 900);
        TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(creator -> {
            creator.setWorldName("Diamond armor first-load regression");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setDifficulty(Difficulty.PEACEFUL);
        }).create();
        try {
            world.getClientWorld().waitForChunksRender();
            equip(context, world, -2);
            context.runOnClient(client -> client.setScreen(new ArmorScreen()));
            context.waitTicks(3);
            BufferedImage full = screenshot(context, "diamond-armor-first-load-full");
            for (int i = 0; i < ITEMS.length; i++) {
                int cyan = cyanPixels(full, (24 + i * 58) * 2, 24 * 2, 96, 96);
                check(cyan > 100, "Initial native icon lacks diamond pixels: " + ITEMS[i] + ", pixels=" + cyan);
            }
            equip(context, world, -1);
            context.waitTicks(2);
            BufferedImage naked = screenshot(context, "diamond-armor-first-load-unarmored-control");
            check(newArmorPixels(full, naked) > 100, "Initial full equipment lacks diamond pixels");
            for (int i = 0; i < ITEMS.length; i++) {
                equip(context, world, i);
                context.waitTicks(2);
                BufferedImage piece = screenshot(context, "diamond-armor-first-load-" + SLOTS[i].getName());
                int visible = newArmorPixels(piece, naked);
                check(visible > 30, "Native worn equipment lacks diamond pixels: " + ITEMS[i] + ", newPixels=" + visible);
                System.out.println("Diamond armor native first-load proof: " + SLOTS[i] + ", new cyan pixels=" + visible);
            }
            System.out.println("Diamond armor first-load client regression passed: four icons and four native worn pieces; no resource reload requested");
        } finally {
            context.runOnClient(client -> {
                client.setScreen(null);
                states.forEach(Module::setStateSilent);
            });
            world.close();
        }
    }

    private static void equip(ClientGameTestContext context, TestSingleplayerContext world, int selected) {
        world.getServer().runOnServer(server -> {
            var player = server.getPlayerManager().getPlayerList().getFirst();
            for (int i = 0; i < SLOTS.length; i++)
                player.equipStack(SLOTS[i], selected == -2 || selected == i ? new ItemStack(ITEMS[i]) : ItemStack.EMPTY);
        });
        context.waitFor(client -> {
            if (client.player == null) return false;
            for (int i = 0; i < SLOTS.length; i++) {
                var stack = client.player.getEquippedStack(SLOTS[i]);
                if (selected == -2 || selected == i) { if (!stack.isOf(ITEMS[i])) return false; }
                else if (!stack.isEmpty()) return false;
            }
            return true;
        });
    }

    private static BufferedImage screenshot(ClientGameTestContext context, String name) {
        Path path = context.takeScreenshot(name);
        try {
            BufferedImage image = ImageIO.read(path.toFile());
            check(image != null && image.getWidth() == 1600 && image.getHeight() == 900, "Unexpected screenshot dimensions");
            return image;
        } catch (IOException failure) { throw new AssertionError("Cannot read armor proof screenshot", failure); }
    }

    private static int newArmorPixels(BufferedImage armored, BufferedImage naked) {
        int count = 0;
        for (int y = 32; y < armored.getHeight(); y++)
            for (int x = armored.getWidth() / 2; x < armored.getWidth() * 15 / 16; x++)
                if (cyan(armored.getRGB(x, y)) && !cyan(naked.getRGB(x, y))) count++;
        return count;
    }

    private static int cyanPixels(BufferedImage image, int x, int y, int width, int height) {
        int count = 0;
        for (int py = y; py < y + height; py++) for (int px = x; px < x + width; px++)
            if (cyan(image.getRGB(px, py))) count++;
        return count;
    }

    private static boolean cyan(int argb) {
        int red = argb >>> 16 & 255, green = argb >>> 8 & 255, blue = argb & 255;
        return green > 75 && blue > 75 && green > red + 35 && blue > red + 35 && Math.abs(green - blue) < 70;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("Diamond armor: " + message);
    }

    private static final class ArmorScreen extends Screen {
        ArmorScreen() { super(Text.literal("Diamond armor native first-load proof")); }
        @Override public boolean shouldPause() { return false; }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            context.fill(0, 0, width, height, 0xFF202020);
            for (int i = 0; i < ITEMS.length; i++) {
                context.getMatrices().pushMatrix();
                context.getMatrices().translate(24 + i * 58, 24);
                context.getMatrices().scale(3, 3);
                context.drawItem(new ItemStack(ITEMS[i]), 0, 0);
                context.getMatrices().popMatrix();
            }
            PaperDollRenderer.draw(context, PaperDoll.getInstance(), client.player,
                    width * 0.72F, height - 24, height * 0.38F, 0);
        }
    }
}
