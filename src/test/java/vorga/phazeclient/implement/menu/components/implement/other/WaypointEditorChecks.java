package vorga.phazeclient.implement.menu.components.implement.other;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class WaypointEditorChecks {
    private static final String ICON = "vorga/phazeclient/implement/menu/components/implement/other/WaypointDimensionIcon";
    private static final String EDITOR = "vorga/phazeclient/implement/menu/components/implement/other/WaypointEditorModal";
    private static int checks;

    public static void main(String[] args) throws Exception {
        ClassNode editor = read(EDITOR);
        fadePresentation(editor);
        coordinates();
        dimensionSelector(editor);
        resources();
        System.out.println("Waypoint editor checks passed: " + checks);
    }

    private static void coordinates() {
        check(Double.valueOf(-10.0).equals(WaypointEditorModal.parseCoordinate(" -10,0 ", 10)),
                "localized decimal input includes the boundary");
        for (String raw : List.of("", "-", "1,2,3", "NaN", "Infinity", "-10.01", "10.1")) {
            check(WaypointEditorModal.parseCoordinate(raw, 10) == null, "malformed or out-of-range coordinate rejected");
        }
    }

    private static void fadePresentation(ClassNode editor) {
        check(fields(method(editor, "chatCard")).equals(List.of("editingCard")),
                "chat-card presentation does not depend on callbacks cleared at close");
        check(fields(method(editor, "deletable")).equals(List.of("id", "cardDeletable")),
                "Delete remains visible through a card's closing fade");
        List<String> closed = writes(method(editor, "close"));
        check(closed.containsAll(List.of("onSubmit", "onDelete")), "close releases callbacks");
        check(!closed.contains("editingCard") && !closed.contains("cardDeletable") && !closed.contains("sending"),
                "close retains edit/send presentation until the next open");
        check(writes(method(editor, "open")).containsAll(List.of("editingCard", "cardDeletable", "sending")),
                "opening a local draft resets the prior card presentation");
        check(writes(method(editor, "openForCardEdit")).containsAll(List.of("editingCard", "cardDeletable")),
                "card edit snapshots presentation separately from callbacks");
        check(calls(method(editor, "render")).stream().anyMatch(c -> c.name.equals("shouldRender")),
                "modal remains renderable throughout its closing fade");
    }

    private static void dimensionSelector(ClassNode editor) throws Exception {
        List<MethodInsnNode> input = calls(method(editor, "mouseClicked"));
        check(input.stream().filter(c -> c.name.equals("previousArrow")).count() == 1
                        && input.stream().filter(c -> c.name.equals("nextArrow")).count() == 1,
                "dimension changes are tied to the two arrow hitboxes");
        check(input.stream().filter(c -> c.name.equals("dimensionBox")).count() == 2,
                "the dimension label has no whole-selector click handler");
        List<MethodInsnNode> label = calls(method(editor, "dimensionLabelAt"));
        check(label.stream().anyMatch(c -> c.name.equals("getInkWidth"))
                        && label.stream().anyMatch(c -> c.name.equals("getInkLeft"))
                        && label.stream().anyMatch(c -> c.owner.equals(ICON) && c.name.equals("draw")),
                "dimension block icon and visible label ink are centered as one sliding group");
        MethodNode drawIcon = method(read(ICON), "draw");
        List<MethodInsnNode> icon = calls(drawIcon);
        check(icon.stream().anyMatch(c -> c.name.equals("getAtlasTexture"))
                        && icon.stream().anyMatch(c -> c.name.equals("getColor")),
                "dimension blocks use the native atlas and the vanilla grass tint");
        check(readsField(drawIcon, "net/minecraft/util/Atlases", "BLOCKS"),
                "dimension icons look up the block atlas by its 1.21.11 atlas ID");
        ClassNode sprite = read(ICON + "$DimensionSpriteState");
        check(sprite.interfaces.contains("net/minecraft/client/gui/render/state/SimpleGuiElementRenderState"),
                "rounded dimension icons submit deferred native GUI geometry");
        List<MethodInsnNode> vertices = calls(method(sprite, "setupVertices"));
        check(vertices.stream().anyMatch(c -> c.name.equals("innerX"))
                        && vertices.stream().anyMatch(c -> c.name.equals("outerX")),
                "rounded block sprites preserve the cached one-pixel AA fringe");
    }

    private static void resources() throws Exception {
        Path assets = Path.of("src/main/resources/assets/phaze/vector/menu");
        for (String name : List.of("location_filled", "globe_filled")) {
            String svg = Files.readString(assets.resolve(name + ".svg"));
            check(svg.contains("<svg") && svg.contains("<path"), "filled icon is packaged: " + name);
        }
    }

    private static List<String> fields(MethodNode method) {
        List<String> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.owner.equals(EDITOR)
                    && field.getOpcode() == Opcodes.GETFIELD) result.add(field.name);
        }
        return result;
    }

    private static List<String> writes(MethodNode method) {
        List<String> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.owner.equals(EDITOR)
                    && field.getOpcode() == Opcodes.PUTFIELD) result.add(field.name);
        }
        return result;
    }

    private static ClassNode read(String name) throws Exception {
        try (InputStream input = WaypointEditorChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new AssertionError("Missing class " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) if (instruction instanceof MethodInsnNode call) result.add(call);
        return result;
    }

    private static boolean readsField(MethodNode method, String owner, String name) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC
                    && field.owner.equals(owner) && field.name.equals(name)) return true;
        }
        return false;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
