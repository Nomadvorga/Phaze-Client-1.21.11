package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.item.Items;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class CosmeticInputChecks {
    private static int checks;

    public static void main(String[] args) {
        search();
        scrollAndHitTesting();
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        session();
        System.out.println("Cosmetic input checks passed: " + checks);
    }

    private static void search() {
        var changes = new AtomicInteger();
        var search = new CosmeticSearch(changes::incrementAndGet);
        var clipboard = new AtomicReference<>("");
        check(!search.type('x') && !search.key(GLFW.GLFW_KEY_A, true, clipboard::get, clipboard::set),
                "unfocused filter leaves input to the menu");
        search.focus(true);
        "Крылья🐉".codePoints().forEach(search::type);
        search.type(0xd800);
        search.type(-1);
        search.type('\n');
        check(changes.get() == 7 && search.query().equals("Крылья🐉"), "only printable code points edit the query");
        search.key(GLFW.GLFW_KEY_BACKSPACE, false, clipboard::get, clipboard::set);
        check(search.query().equals("Крылья"), "backspace removes the complete supplementary character");
        search.key(GLFW.GLFW_KEY_A, true, clipboard::get, clipboard::set);
        search.key(GLFW.GLFW_KEY_C, true, clipboard::get, clipboard::set);
        check(search.selected() && clipboard.get().equals("Крылья"), "copy preserves the selected query");
        clipboard.set("\n" + "🦋".repeat(130) + "\t");
        search.key(GLFW.GLFW_KEY_V, true, clipboard::get, clipboard::set);
        search.type('x');
        check(search.query().equals("🦋".repeat(128)) && !search.selected(), "paste replaces selection and respects limit");
        search.key(GLFW.GLFW_KEY_A, true, clipboard::get, clipboard::set);
        search.type('Я');
        search.key(GLFW.GLFW_KEY_A, true, clipboard::get, clipboard::set);
        search.key(GLFW.GLFW_KEY_X, true, clipboard::get, clipboard::set);
        check(search.query().isEmpty() && !search.selected() && clipboard.get().equals("Я"), "cut and replace at limit");
        search.key(GLFW.GLFW_KEY_ENTER, false, clipboard::get, clipboard::set);
        check(!search.focused(), "Enter releases focus");
    }

    private static void scrollAndHitTesting() {
        var layout = CosmeticLayout.compute(41, 29, 460, 228, CosmeticViewState.CATEGORIES.size());
        var scroll = new CosmeticCatalogScroll();
        var track = layout.catalogScrollTrack();
        double max = layout.catalogMaxScroll(17);
        check(!scroll.wheel(-1, 0) && scroll.wheel(-1, max), "only scrollable catalogs consume the wheel");
        scroll.advance(max);
        check(scroll.offset() == -32, "wheel moves four gaps per notch");
        check(scroll.grab(layout, track.centerX(), track.centerY(), max), "grab on the track");
        scroll.drag(layout, track.bottom() + 100, max);
        check(scroll.offset() == -max, "drag clamps at the last row");
        Rect last = layout.cardVisualRect(16, scroll.offset());
        check(layout.cardAt(last.centerX(), last.centerY(), scroll.offset(), 17) == 16,
                "hit testing follows scrolled last unpaired card");
        check(layout.cardAt(last.centerX(), last.bottom() + 1, scroll.offset(), 17) == -1
                        && layout.cardAt(last.right() + 2, last.centerY(), scroll.offset(), 17) == -1
                        && layout.cardAt(last.centerX(), layout.catalog().y() - 1, scroll.offset(), 17) == -1,
                "captions, gaps and clipped content cannot select a model");
        scroll.release();
        scroll.drag(layout, track.y(), max);
        check(scroll.offset() == -max, "drag stops on release");
        scroll.advance(0);
        check(scroll.offset() == 0, "shrinking the catalog clamps both offsets");
    }

    private static void session() {
        var ui = new CosmeticViewState();
        var sounds = new AtomicInteger();
        var input = new CosmeticInput(ui, sounds::incrementAndGet);
        var layout = CosmeticLayout.compute(41, 29, 460, 228, CosmeticViewState.CATEGORIES.size());
        java.util.function.Predicate<Rect> click = rect -> input.click(layout, rect.centerX(), rect.centerY());
        ui.begin();
        check(click.test(layout.sort()) && input.scroll(layout, layout.catalog().centerX(), layout.catalog().centerY(), -1),
                "sort overlay captures wheel above the catalog");
        check(click.test(layout.categoryRect(1)) && !ui.sortOpen && ui.category.equals("ALL") && sounds.get() == 0,
                "outside click dismisses the popup without selecting a category");
        check(click.test(layout.sort()) && click.test(layout.sortOption(1)) && ui.sortDescending, "descending sort");
        check(click.test(layout.categoryRect(1)) && ui.category.equals("WINGS") && sounds.get() == 1, "category click");
        check(input.key(GLFW.GLFW_KEY_F, GLFW.GLFW_MOD_CONTROL) && ui.search.focused(), "focus shortcut");
        ui.scroll.grab(layout, layout.catalogScrollTrack().centerX(), layout.catalog().bottom(), 200);
        ui.search.type('W');
        check(ui.scroll.offset() == 0 && !ui.scroll.dragging(), "editing resets scroll and drag");
        check(input.key(GLFW.GLFW_KEY_ESCAPE, 0) && !input.key(GLFW.GLFW_KEY_ESCAPE, 0), "only first Escape consumed");
        check(click.test(layout.itemPicker()) && click.test(layout.itemTypeRect(1)) && ui.selectedPreviewItem.isEmpty(),
                "unrevealed slot consumes clicks without selecting an item");
        ui.itemPickerAnimation.setDirectionAndFinish(Direction.FORWARDS);
        check(click.test(layout.itemTypeRect(1)) && ui.selectedPreviewItem.isOf(Items.DIAMOND_PICKAXE), "choose tool");
        check(click.test(layout.materialRect(2)) && ui.selectedMaterial == 4, "unrevealed material cannot change held item");
        ui.materialPickerAnimation.setDirectionAndFinish(Direction.FORWARDS);
        check(click.test(layout.materialRect(2)) && ui.selectedPreviewItem.isOf(Items.IRON_PICKAXE), "choose material");
        var player = layout.playerViewport();
        check(click.test(player) && input.drag(layout, player.centerX() + 10, player.centerY() - 5)
                        && ui.previewYaw == -57 && ui.previewPitch == 29 && input.release() && !input.release(),
                "rotation speed, direction and capture lifetime");
        ui.previewSelection = "angel_wings";
        ui.close();
        ui.begin();
        check(ui.previewSelection.equals(CosmeticsState.NONE) && ui.previewYaw == -35 && ui.previewPitch == 18
                        && ui.selectedPreviewItem.isOf(Items.IRON_PICKAXE) && ui.category.equals("WINGS")
                        && ui.search.query().equals("W") && ui.sortDescending && !ui.search.focused()
                        && !ui.itemPickerOpen && !ui.materialPickerOpen, "reopen resets transient interaction only");
        var closed = new CosmeticsViewComponent();
        check(!closed.mouseClicked(1, 2, 0) && !closed.mouseScrolled(1, 2, -1)
                        && !closed.keyPressed(GLFW.GLFW_KEY_F, 0, GLFW.GLFW_MOD_CONTROL) && !closed.charTyped('a', 0),
                "closed page ignores input");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
