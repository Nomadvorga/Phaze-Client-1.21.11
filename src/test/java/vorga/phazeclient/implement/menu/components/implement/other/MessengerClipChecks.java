package vorga.phazeclient.implement.menu.components.implement.other;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MessengerClipChecks {
    private static final String ROOT = "vorga/phazeclient/implement/menu/components/implement/other/Messenger";
    private static final String PAINTER = ROOT + "Painter";
    private static final String BATCH = "vorga/phazeclient/api/system/shape/batched/GuiBatch";
    private static final String SCISSOR = "vorga/phazeclient/base/util/render/ScissorManager";
    private static int checks;

    public static void main(String[] args) throws Exception {
        Map<String, MethodCalls> methods = new HashMap<>();
        List<MethodCalls> all = new ArrayList<>();
        for (String panel : List.of("ViewComponent", "Sidebar", "Directory", "FormPanel", "DetailsPanel",
                "Painter", "MessageList", "ComposerPanel", "TextField", "Attachments")) {
            read(panel, methods, all);
        }
        scope(methods, "Sidebar.renderFriendPreview", "Sidebar.renderCompactFriend");
        scope(methods, "ViewComponent.renderCenter", "MessageList.renderGlobalMessages",
                "MessageList.renderConversationMessages", "Directory.renderSectionRows");
        scope(methods, "Directory.renderSectionRows", "Directory.renderFriendRequestCard", "Directory.renderOutgoingRequestCard");
        scope(methods, "FormPanel.renderPickList", "FormPanel.renderPickRow");
        scope(methods, "DetailsPanel.renderGroupPanel", "Painter.renderAvatar", "Painter.drawMarqueeLabel");

        MethodCalls push = methods.get("Painter.pushViewportClip");
        check(push.index(BATCH, "use") < push.index(BATCH, "flush")
                        && push.index(BATCH, "flush") < push.index(SCISSOR, "push")
                        && push.index(SCISSOR, "push") < Integer.MAX_VALUE,
                "both queues drain before entering the new native/vanilla clip");
        check(push.index("vorga/phazeclient/base/util/render/GuiMatrix", "mat4") < push.index(SCISSOR, "push")
                        && !push.roundsBounds,
                "the current menu transform and fractional bounds reach ScissorManager");
        MethodCalls pop = methods.get("Painter.popViewportClip");
        check(pop.index(BATCH, "flush") < pop.index(SCISSOR, "pop") && pop.index(SCISSOR, "pop") < Integer.MAX_VALUE
                        && pop.finallyHandler,
                "both queues drain before pop, with exception-safe clip restoration");

        MethodCalls center = methods.get("ViewComponent.renderCenter");
        check(center.index(PAINTER, "popViewportClip") < center.index(ROOT + "ComposerPanel", "renderInput")
                        && center.index(ROOT + "ComposerPanel", "renderInput") < Integer.MAX_VALUE,
                "the compose field and send button render after the message clip closes");
        check(all.stream().allMatch(calls ->
                        calls.index("net/minecraft/client/gui/DrawContext", "enableScissor") == Integer.MAX_VALUE
                                && calls.index("net/minecraft/client/gui/DrawContext", "disableScissor") == Integer.MAX_VALUE),
                "no viewport bypasses the shared native/vanilla clip with a vanilla-only scissor");
        System.out.println("Messenger clip checks passed: " + checks);
    }

    private static void read(String panel, Map<String, MethodCalls> methods, List<MethodCalls> all) throws Exception {
        String resource = ROOT + panel + ".class";
        try (InputStream input = MessengerClipChecks.class.getClassLoader().getResourceAsStream(resource)) {
            if (input == null) throw new AssertionError("Missing bytecode for " + resource);
            new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                          String signature, String[] exceptions) {
                    MethodCalls calls = new MethodCalls();
                    all.add(calls);
                    methods.put(panel + "." + name, calls);
                    return calls;
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
    }

    private static void scope(Map<String, MethodCalls> methods, String name, String... draws) {
        MethodCalls calls = methods.get(name);
        check(calls != null && calls.count(PAINTER, "pushViewportClip") == 1,
                name + " enters one viewport scope");
        check(calls.count(PAINTER, "popViewportClip") >= 2 && calls.finallyHandler,
                name + " restores clipping on success and failure");
        int push = calls.index(PAINTER, "pushViewportClip"), pop = calls.index(PAINTER, "popViewportClip");
        for (String draw : draws) {
            int index = calls.index(ROOT + draw);
            check(push < index && index < pop, name + " keeps " + draw + " inside both clip boundaries");
        }
    }

    private static final class MethodCalls extends MethodVisitor {
        private final List<String> calls = new ArrayList<>();
        private boolean finallyHandler, roundsBounds;

        private MethodCalls() { super(Opcodes.ASM9); }

        @Override public void visitMethodInsn(int opcode, String owner, String name, String descriptor,
                                              boolean isInterface) {
            calls.add(owner + "." + name);
        }

        @Override public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            if (type == null) finallyHandler = true;
        }

        @Override public void visitInsn(int opcode) {
            if (opcode == Opcodes.F2I || opcode == Opcodes.D2I) roundsBounds = true;
        }

        private int index(String owner, String name) {
            return index(owner + "." + name);
        }

        private int index(String qualifiedName) {
            int index = calls.indexOf(qualifiedName);
            return index < 0 ? Integer.MAX_VALUE : index;
        }

        private long count(String owner, String name) {
            return calls.stream().filter(call -> call.equals(owner + "." + name)).count();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
