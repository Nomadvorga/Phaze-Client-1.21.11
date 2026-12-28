package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.special.EntityGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;
import net.minecraft.client.render.entity.state.EntityRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class CosmeticsPlayerPreviewChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        transformedPlayerStaysInItsPanel();
        parentClipDoesNotMoveOrResizeThePlayer();
        fittingRoomControlsStayClear();
        previewItemsDoNotShareMutableStacks();
        visibleRowsMatchFullCatalog();
        catalogQueriesReuseImmutableSnapshots();

        System.out.println("Cosmetics player preview checks passed: " + checks);
    }

    private static void previewItemsDoNotShareMutableStacks() {
        var items = new CosmeticPreviewItems();
        var unique = new java.util.HashSet<net.minecraft.item.Item>();
        for (int type = 0; type < CosmeticPreviewItems.TYPES; type++) {
            for (int material = 0; material < CosmeticPreviewItems.MATERIALS; material++) {
                var icon = items.icon(type, material);
                var selection = CosmeticPreviewItems.selection(type, material);
                check(items.icon(type, material) == icon && unique.add(icon.getItem()), "each slot reuses its own icon");
                check(selection != icon && selection.isOf(icon.getItem()), "preview matches its slot");
                selection.setCount(0);
                check(!icon.isEmpty() && !CosmeticPreviewItems.selection(type, material).isEmpty(),
                        "mutating the player's stack leaves icons and later selections intact");
            }
        }
        check(unique.size() == 30 && items.icon(0, 4).isOf(net.minecraft.item.Items.DIAMOND_SWORD),
                "the five tool rows and six materials retain the default diamond sword");
    }

    private static void catalogQueriesReuseImmutableSnapshots() {
        var index = new CosmeticCatalogIndex();
        var yellow = new CosmeticsState.CosmeticEntry("yellow_wing", null, "");
        var blue = new CosmeticsState.CosmeticEntry("blue_wing", null, "");
        var catalog = List.of(yellow, blue);
        String previous = Lang.getActive();
        try {
            Lang.setActive(Lang.EN);
            index.refresh(catalog, Lang.getActive());
            var all = index.items("ALL", "", false);
            check(all.getFirst().id().equals(blue.name()) && index.count("ALL") == 2
                    && index.count("WINGS") == 2 && index.count("HATS") == 0, "catalog order and counts");
            index.refresh(catalog, Lang.getActive());
            check(index.items("ALL", "", false) == all, "unmodified render and input reuse the same list");
            check(index.items("WINGS", " BLUE_W ", false).size() == 1
                    && index.items("WINGS", "BLUE W", false).size() == 1
                    && index.items("HATS", "", false).isEmpty(), "search matches ID, label and category");
            check(index.items("ALL", "", true).equals(all.reversed()), "descending order reverses ties too");
            Lang.setActive(Lang.RU);
            index.refresh(catalog, Lang.getActive());
            check(index.items("ALL", "", false) != all, "language changes invalidate localized items");
            index.refresh(List.of(yellow), Lang.getActive());
            check(index.count("WINGS") == 1 && index.items("ALL", "", false).size() == 1,
                    "catalog replacement invalidates visible items and counts");
        } finally {
            Lang.setActive(previous);
        }
    }

    private static void transformedPlayerStaysInItsPanel() {
        float[][] cases = {
                {1.0F, 1.0F, 1.0F, 317.0F, 41.0F, 228.0F},
                {0.88F, 1.0F, 1.0F, 317.0F, 41.0F, 198.0F},
                {0.65F, 1.25F, 0.92F, 374.0F, 67.0F, 212.0F},
                {1.5F, 0.75F, 0.8F, 263.0F, 29.0F, 228.0F}
        };
        for (float[] sample : cases) {
            float overlay = sample[0], gui = sample[1], animation = sample[2];
            float panelX = sample[3], panelY = sample[4], panelHeight = sample[5];
            float pivotX = 213.0F, pivotY = 120.0F;
            Matrix3x2f matrix = new Matrix3x2f().scale(overlay)
                    .translate(pivotX, pivotY).scale(gui * animation).translate(-pivotX, -pivotY);
            float scale = overlay * gui * animation;
            float offsetX = overlay * pivotX * (1.0F - gui * animation);
            float offsetY = overlay * pivotY * (1.0F - gui * animation);
            float areaHeight = 100.0F - (228.0F - panelHeight);
            float expectedX = (panelX + 71.0F) * scale + offsetX;
            float expectedY = (panelY + 20.0F + areaHeight * 0.5F) * scale + offsetY;
            for (float yaw : new float[]{-180.0F, -90.0F, 18.0F, 90.0F, 180.0F}) {
                EntityRenderState entity = player(1.8F);
                EntityGuiElementRenderState preview = layout(
                        matrix, null, entity, rotation(yaw), panelX, panelY, panelHeight);
                check(preview != null && preview.renderState() == entity, "submit the real player state");
                check(preview.pose().equals(new Matrix3x2f()), "native entity quads have an identity pose");
                Vector3f bodyCenter = project(preview, entity.height * 0.5F);
                check(near(bodyCenter.x, expectedX) && near(bodyCenter.y, expectedY),
                        "body centre follows menu position, GUI scale and opening animation at yaw " + yaw);
                check(near(preview.scale(), Math.min(43.0F, (areaHeight - 8.0F) / entity.height) * scale),
                        "model size includes the GUI transform exactly once and fits the available height");
                Vector3f head = project(preview, entity.height);
                Vector3f feet = project(preview, 0.0F);
                check(head.y > preview.y1() && feet.y < preview.y2(), "head and feet stay inside the model window");
                check(near(preview.x2() - preview.x1(), 132.0F * scale, 2.0F)
                                && near(preview.y2() - preview.y1(), areaHeight * scale, 2.0F),
                        "native viewport covers only the panel's model area");
                ScreenRect viewport = new ScreenRect(preview.x1(), preview.y1(),
                        preview.x2() - preview.x1(), preview.y2() - preview.y1());
                check(viewport.equals(preview.scissorArea()) && viewport.equals(preview.bounds()),
                        "wide cosmetics are clipped and layered within that same viewport");
                float hintY = (panelY + panelHeight - 104.0F) * scale + offsetY;
                check(preview.scissorArea().getBottom() < hintY,
                        "the avatar cannot cover the rotate hint, item name or controls");
            }
        }
        EntityGuiElementRenderState tall = layout(
                new Matrix3x2f(), null, player(4.0F), rotation(18.0F), 317.0F, 41.0F, 198.0F);
        check(tall != null && project(tall, 4.0F).y > tall.y1() && project(tall, 0).y < tall.y2(),
                "a scaled player also fits the short panel");
    }

    private static void parentClipDoesNotMoveOrResizeThePlayer() {
        Matrix3x2f matrix = new Matrix3x2f().translate(17.0F, -9.0F).scale(0.88F);
        EntityRenderState entity = player(1.8F);
        EntityGuiElementRenderState full = layout(
                matrix, null, entity, rotation(18.0F), 317.0F, 41.0F, 198.0F);
        ScreenRect parent = new ScreenRect(full.x1() + 19, full.y1() + 7,
                full.x2() - full.x1() - 24, full.y2() - full.y1() - 12);
        EntityGuiElementRenderState clipped = layout(
                matrix, parent, entity, rotation(18.0F), 317.0F, 41.0F, 198.0F);
        check(clipped != null && clipped.scissorArea().equals(parent) && clipped.bounds().equals(parent),
                "an existing screen-space parent clip intersects the preview");
        check(clipped.x1() == full.x1() && clipped.y1() == full.y1()
                        && clipped.x2() == full.x2() && clipped.y2() == full.y2()
                        && clipped.translation().equals(full.translation()) && clipped.scale() == full.scale(),
                "partial parent clipping never recentres or rescales the player");
        check(layout(matrix, new ScreenRect(0, 0, 2, 2),
                entity, rotation(18.0F), 317.0F, 41.0F, 198.0F) == null,
                "fully clipped previews submit no native element");
        GuiRenderState queue = new GuiRenderState();
        queue.addSpecialElement(clipped);
        List<SpecialGuiElementRenderState> submitted = new ArrayList<>();
        queue.forEachSpecialElement(submitted::add);
        check(submitted.equals(List.of(clipped)), "the corrected state uses the native special-element queue");
    }

    private static EntityGuiElementRenderState layout(Matrix3x2f matrix, ScreenRect clip, EntityRenderState entity,
            Quaternionf rotation, float x, float y, float height) {
        float h = 100 + Math.min(0, height - 228);
        float scale = Math.min(43, (h - 8) / entity.height);
        return CosmeticsViewComponent.playerPreviewState(matrix, clip, entity, rotation, x + 5, y + 20,
                132, h, x + 71, y + 20 + (h + scale * entity.height) / 2, scale);
    }

    private static EntityRenderState player(float height) {
        EntityRenderState state = new EntityRenderState();
        state.height = height;
        return state;
    }

    private static void visibleRowsMatchFullCatalog() {
        var layout = CosmeticLayout.compute(41, 29, 460, 228, 14);
        var viewport = layout.catalog();
        for (int count : new int[]{0, 1, 2, 15, 239}) {
            double max = layout.catalogMaxScroll(count);
            for (int step = 0; step <= 100; step++) {
                double scroll = -max * step / 100;
                int first = layout.firstCard(scroll), limit = layout.cardLimit(scroll, count);
                check(first >= 0 && first <= limit && limit <= count && limit - first <= 6,
                        "the catalog visits at most three rows at standard menu height");
                for (int i = 0; i < count; i++) {
                    var card = layout.cardRect(i, scroll);
                    if (card.bottom() >= viewport.y() && card.y() <= viewport.bottom()) {
                        check(i >= first && i < limit, "include partially visible rows and the final unpaired card");
                    }
                }
            }
        }
    }

    private static void fittingRoomControlsStayClear() throws Exception {
        var view = new CosmeticsViewComponent();
        Method layout = CosmeticsViewComponent.class.getDeclaredMethod("layout");
        layout.setAccessible(true);
        for (float height : new float[]{198, 212, 228, 320}) {
            view.position(41, 29).size(460, height);
            Object geometry = layout.invoke(view);
            check(geometry == layout.invoke(view), "stable menu bounds reuse immutable geometry");
            var bounds = (CosmeticLayout.Layout) geometry;
            var item = bounds.itemRail();
            check(item.revealed(item.centerX(), item.centerY(), 1, 1)
                            && !item.revealed(item.centerX(), item.centerY(), .25F, 1),
                    "hidden item cells do not receive clicks while opening horizontally");
            var material = bounds.materialRail();
            check(material.revealed(material.centerX(), material.centerY(), 1, 1)
                            && !material.revealed(material.centerX(), material.centerY(), 1, .25F),
                    "hidden materials do not receive clicks while opening vertically");
            Object panel = property(geometry, "previewPanel"), player = property(geometry, "playerViewport");
            Object name = property(geometry, "name"), action = property(geometry, "action");
            check(number(player, "height") > 0 && number(geometry, "previewScale") > 0,
                    "the player retains a usable viewport at height " + height);
            check(number(player, "bottom") < number(name, "y") && number(name, "bottom") <= number(panel, "bottom"),
                    "the player does not cover the cosmetic name at height " + height);
            check(number(action, "y") > number(panel, "bottom") && number(action, "bottom") <= view.y + height,
                    "the action button stays clear of the model panel and inside the page");
        }
    }

    private static Object property(Object owner, String name) throws Exception {
        Method accessor = owner.getClass().getDeclaredMethod(name);
        accessor.setAccessible(true);
        return accessor.invoke(owner);
    }

    private static double number(Object owner, String name) throws Exception {
        return ((Number) property(owner, name)).doubleValue();
    }

    private static Quaternionf rotation(float yaw) {
        return new Quaternionf().rotateZ((float) Math.PI).rotateY((float) Math.toRadians(yaw));
    }

    private static Vector3f project(EntityGuiElementRenderState state, float modelY) {
        return new Matrix4f().translate((state.x2() - state.x1()) * 0.5F, (state.y2() - state.y1()) * 0.5F, 0)
                .scale(state.scale(), state.scale(), -state.scale())
                .translate(state.translation()).rotate(state.rotation())
                .transformPosition(new Vector3f(0, modelY, 0)).add(state.x1(), state.y1(), 0);
    }

    private static List<String> calls(ClassNode view, String name) {
        MethodNode method = view.methods.stream().filter(candidate -> candidate.name.equals(name)).findFirst().orElseThrow();
        List<String> names = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) names.add(call.name);
        }
        return names;
    }

    private static boolean near(float value, float expected) { return near(value, expected, 0.001F); }
    private static boolean near(float value, float expected, float tolerance) { return Math.abs(value - expected) <= tolerance; }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
