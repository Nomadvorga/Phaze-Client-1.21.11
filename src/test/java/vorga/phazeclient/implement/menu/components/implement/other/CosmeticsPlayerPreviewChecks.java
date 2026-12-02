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

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Exercises real native GUI states and the entity renderer's matrix order without a GPU. */
public final class CosmeticsPlayerPreviewChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        transformedPlayerStaysInItsPanel();
        parentClipDoesNotMoveOrResizeThePlayer();
        compactFooterAndInputUseTheSameLayout();
        System.out.println("Cosmetics player preview checks passed: " + checks);
    }

    private static void transformedPlayerStaysInItsPanel() {
        // Overlay scale, user GUI scale, opening animation, dragged panel position and panel height.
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
                EntityGuiElementRenderState preview = CosmeticsViewComponent.playerPreviewState(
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
        EntityGuiElementRenderState tall = CosmeticsViewComponent.playerPreviewState(
                new Matrix3x2f(), null, player(4.0F), rotation(18.0F), 317.0F, 41.0F, 198.0F);
        check(tall != null && project(tall, 4.0F).y > tall.y1() && project(tall, 0).y < tall.y2(),
                "a scaled player also fits the short panel");
    }

    private static void parentClipDoesNotMoveOrResizeThePlayer() {
        Matrix3x2f matrix = new Matrix3x2f().translate(17.0F, -9.0F).scale(0.88F);
        EntityRenderState entity = player(1.8F);
        EntityGuiElementRenderState full = CosmeticsViewComponent.playerPreviewState(
                matrix, null, entity, rotation(18.0F), 317.0F, 41.0F, 198.0F);
        ScreenRect parent = new ScreenRect(full.x1() + 19, full.y1() + 7,
                full.x2() - full.x1() - 24, full.y2() - full.y1() - 12);
        EntityGuiElementRenderState clipped = CosmeticsViewComponent.playerPreviewState(
                matrix, parent, entity, rotation(18.0F), 317.0F, 41.0F, 198.0F);
        check(clipped != null && clipped.scissorArea().equals(parent) && clipped.bounds().equals(parent),
                "an existing screen-space parent clip intersects the preview");
        check(clipped.x1() == full.x1() && clipped.y1() == full.y1()
                        && clipped.x2() == full.x2() && clipped.y2() == full.y2()
                        && clipped.translation().equals(full.translation()) && clipped.scale() == full.scale(),
                "partial parent clipping never recentres or rescales the player");
        check(CosmeticsViewComponent.playerPreviewState(matrix, new ScreenRect(0, 0, 2, 2),
                entity, rotation(18.0F), 317.0F, 41.0F, 198.0F) == null,
                "fully clipped previews submit no native element");
        GuiRenderState queue = new GuiRenderState();
        queue.addSpecialElement(clipped);
        List<SpecialGuiElementRenderState> submitted = new ArrayList<>();
        queue.forEachSpecialElement(submitted::add);
        check(submitted.equals(List.of(clipped)), "the corrected state uses the native special-element queue");
    }

    private static void compactFooterAndInputUseTheSameLayout() throws Exception {
        Method details = CosmeticsViewComponent.class.getDeclaredMethod("previewDetailsY", float.class, float.class);
        details.setAccessible(true);
        Method button = CosmeticsViewComponent.class.getDeclaredMethod("previewButtonY", float.class, float.class);
        button.setAccessible(true);
        for (float panelHeight : new float[]{198.0F, 212.0F, 228.0F}) {
            float panelY = 41.0F;
            float detailsY = (float) details.invoke(null, panelY, panelHeight);
            check(detailsY + 179.5F < (float) button.invoke(null, panelY, panelHeight),
                    "the wing slider value ends above the equip/remove button at height " + panelHeight);
        }
        ClassNode view = new ClassNode();
        try (InputStream input = CosmeticsViewComponent.class.getResourceAsStream("CosmeticsViewComponent.class")) {
            if (input == null) throw new AssertionError("Missing CosmeticsViewComponent bytecode");
            new ClassReader(input).accept(view, 0);
        }
        List<String> submit = calls(view, "renderPlayerPreviewEntity");
        check(submit.contains("playerPreviewState") && submit.contains("addSpecialElement")
                        && !submit.contains("disableScissor") && !submit.contains("enableScissor"),
                "the live path submits the corrected native state without changing the parent's scissor stack");
        check(calls(view, "renderPlayerPreview").contains("flushIfBatching"),
                "the panel background flushes before the native player is submitted");
        check(calls(view, "renderPreview").contains("previewDetailsY")
                        && calls(view, "mouseClicked").contains("previewDetailsY")
                        && calls(view, "mouseClicked").contains("playerPreviewArea"),
                "dragging and slider hits use the same compact geometry as the visible preview");
    }

    private static EntityRenderState player(float height) {
        EntityRenderState state = new EntityRenderState();
        state.height = height;
        return state;
    }

    private static Quaternionf rotation(float yaw) {
        return new Quaternionf().rotateZ((float) Math.PI).rotateY((float) Math.toRadians(yaw));
    }

    private static Vector3f project(EntityGuiElementRenderState state, float modelY) {
        // Exact order in 1.21.11 SpecialGuiElementRenderer + EntityGuiElementRenderer.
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
