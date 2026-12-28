package vorga.phazeclient.implement.cosmetics;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.MenuUiSettings;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.Map;

final class CosmeticItemIconClientComparison {
    private static final int BACKGROUND = 0xFF202020;
    private static final Item[] ITEMS = {Items.DIAMOND_PICKAXE, Items.GOLDEN_AXE, Items.WOODEN_HOE};

    static void verify(ClientGameTestContext context) {
        context.runOnClient(client -> client.setScreen(new IconScreen()));
        context.waitTicks(3);
        BufferedImage image;
        try { image = ImageIO.read(context.takeScreenshot("cosmetics-item-color-comparison").toFile()); }
        catch (Exception failure) { throw new AssertionError(failure); }
        int scale = context.computeOnClient(client -> client.getWindow().getScaleFactor());
        int colored = 0;
        for (int row = 0; row < ITEMS.length; row++) {
            for (int y = 0; y < 48 * scale; y++) for (int x = 0; x < 48 * scale; x++) {
                int py = (24 + row * 64) * scale + y;
                int gray = image.getRGB(24 * scale + x, py);
                int middle = image.getRGB(88 * scale + x, py);
                int full = image.getRGB(152 * scale + x, py);
                int vanilla = image.getRGB(216 * scale + x, py);
                int faded = image.getRGB(280 * scale + x, py);
                require(Math.abs((gray >>> 16 & 255) - (gray >>> 8 & 255)) <= 1
                                && Math.abs((gray >>> 8 & 255) - (gray & 255)) <= 1,
                        "Idle icon is not gray");
                int min = 255, max = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int g = gray >>> shift & 255, f = full >>> shift & 255, v = vanilla >>> shift & 255;
                    require(Math.abs(f - v) <= 2, "Full hover changed the vanilla item colors");
                    require(Math.abs((middle >>> shift & 255) - (g + f) / 2) <= 2,
                            "Intermediate hover did not blend gray and normal colors");
                    require(Math.abs((faded >>> shift & 255) - (f + (BACKGROUND >>> shift & 255)) / 2) <= 2,
                            "Item fade did not preserve premultiplied alpha");
                    min = Math.min(min, v);
                    max = Math.max(max, v);
                }
                if (max - min > 25) colored++;
            }
        }
        require(colored > 200, "Missing colored item controls");
        context.runOnClient(client -> {
            client.setScreen(MenuScreen.INSTANCE);
            MenuScreen.INSTANCE.openCosmeticsView();
            Object ui = get(get(MenuScreen.INSTANCE, "cosmeticsView"), "ui");
            set(ui, "itemPickerOpen", true);
            set(ui, "materialPickerOpen", true);
            set(ui, "selectedItemType", 1);
            set(ui, "selectedPreviewItem", new ItemStack(Items.DIAMOND_PICKAXE));
        });
        context.getInput().setCursorPos(2, 2);
        context.waitTicks(5);
        context.takeScreenshot("cosmetics-items-gray");
        hover(context, "itemTypeRect", 0);
        context.waitFor(client -> finished("item-type:0", Direction.FORWARDS));
        context.takeScreenshot("cosmetics-items-type-hover");
        hover(context, "materialRect", 4);
        context.waitFor(client -> finished("item-material:4", Direction.FORWARDS)
                && finished("item-type:0", Direction.BACKWARDS));
        context.takeScreenshot("cosmetics-items-material-hover");
        context.getInput().setCursorPos(2, 2);
        context.waitFor(client -> finished("item-material:4", Direction.BACKWARDS));
        System.out.println("Cosmetics item colors passed: gray idle, intermediate blend, vanilla hover, alpha fade, both picker rails");
    }

    private static void hover(ClientGameTestContext context, String accessor, int index) {
        double[] point = context.computeOnClient(client -> {
            MenuScreen menu = MenuScreen.INSTANCE;
            Object layout = call(get(menu, "cosmeticsView"), "layout");
            Object rect;
            try {
                var method = layout.getClass().getDeclaredMethod(accessor, int.class);
                method.setAccessible(true);
                rect = method.invoke(layout, index);
            } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            double zoom = MenuUiSettings.getInstance().getGuiScale();
            double cx = menu.x + menu.width / 2.0, cy = menu.y + menu.height / 2.0;
            return new double[]{(cx + (((Number) call(rect, "centerX")).doubleValue() - cx) * zoom) * menu.getOverlayScaleFactor(),
                    (cy + (((Number) call(rect, "centerY")).doubleValue() - cy) * zoom) * menu.getOverlayScaleFactor()};
        });
        context.getInput().setCursorPos(point[0], point[1]);
    }

    private static Animation animation(String key) {
        return (Animation) ((Map<?, ?>) get(get(get(MenuScreen.INSTANCE, "cosmeticsView"), "paint"), "controlHoverAnimations")).get(key);
    }

    private static boolean finished(String key, Direction direction) {
        Animation animation = animation(key);
        return animation != null && animation.isFinished(direction);
    }

    private static Object get(Object target, String name) {
        try { Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void set(Object target, String name, Object value) {
        try { Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static Object call(Object target, String name) {
        try { var method = target.getClass().getDeclaredMethod(name); method.setAccessible(true); return method.invoke(target); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class IconScreen extends Screen {
        IconScreen() { super(Text.literal("Cosmetics item color comparison")); }
        @Override public boolean shouldPause() { return false; }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            context.fill(0, 0, width, height, BACKGROUND);
            for (int row = 0; row < ITEMS.length; row++) for (int col = 0; col < 5; col++) {
                context.getMatrices().pushMatrix();
                context.getMatrices().translate(24 + col * 64, 24 + row * 64);
                context.getMatrices().scale(3, 3);
                ItemStack stack = new ItemStack(ITEMS[row]);
                if (col == 3) context.drawItem(stack, 0, 0);
                else CosmeticItemIcon.draw(context, stack, 0, 0, Math.min(1, col * 0.5F), col == 4 ? 0.5F : 1);
                context.getMatrices().popMatrix();
            }
        }
    }
}
