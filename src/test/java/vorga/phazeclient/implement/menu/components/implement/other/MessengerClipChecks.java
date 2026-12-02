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

/** Checks the compiled viewport integration without initializing Minecraft, a window or a GPU. */
public final class MessengerClipChecks {
    private static final String VIEW = "vorga/phazeclient/implement/menu/components/implement/other/MessengerViewComponent";
    private static final String BATCH = "vorga/phazeclient/api/system/shape/batched/GuiBatch";
    private static final String SCISSOR = "vorga/phazeclient/base/util/render/ScissorManager";
    private static int checks;

    public static void main(String[] args) throws Exception {
        Map<String, MethodCalls> methods = new HashMap<>();
        try (InputStream input = MessengerClipChecks.class.getClassLoader().getResourceAsStream(VIEW + ".class")) {
            if (input == null) throw new AssertionError("MessengerViewComponent bytecode is missing");
            new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                            String signature, String[] exceptions) {
                    MethodCalls calls = new MethodCalls();
                    methods.put(name, calls);
                    return calls;
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }

        scope(methods, "renderFriendPreview", "renderCompactFriend");
        scope(methods, "renderCenter", "renderGlobalMessages", "renderConversationMessages", "renderSectionRows");
        scope(methods, "renderSectionRows", "renderFriendRequestCard", "renderOutgoingRequestCard");
        scope(methods, "renderPickList", "renderPickRow");
        scope(methods, "renderGroupPanel", "renderAvatar", "drawMarqueeLabel");

        MethodCalls push = methods.get("pushViewportClip");
        check(push.index(BATCH, "use") < push.index(BATCH, "flush")
                        && push.index(BATCH, "flush") < push.index(SCISSOR, "push"),
                "both queues drain before entering the new native/vanilla clip");
        check(push.index("vorga/phazeclient/base/util/render/GuiMatrix", "mat4") < push.index(SCISSOR, "push")
                        && !push.roundsBounds,
                "the current menu transform and fractional bounds reach ScissorManager");
        MethodCalls pop = methods.get("popViewportClip");
        check(pop.index(BATCH, "flush") < pop.index(SCISSOR, "pop") && pop.finallyHandler,
                "both queues drain before pop, with exception-safe clip restoration");

        MethodCalls center = methods.get("renderCenter");
        check(center.index(VIEW, "popViewportClip") < center.index(VIEW, "renderInput"),
                "the compose field and send button render after the message clip closes");
        check(methods.values().stream().allMatch(calls ->
                        calls.index("net/minecraft/client/gui/DrawContext", "enableScissor") == Integer.MAX_VALUE
                                && calls.index("net/minecraft/client/gui/DrawContext", "disableScissor") == Integer.MAX_VALUE),
                "no viewport bypasses the shared native/vanilla clip with a vanilla-only scissor");
        System.out.println("Messenger clip checks passed: " + checks);
    }

    private static void scope(Map<String, MethodCalls> methods, String name, String... draws) {
        MethodCalls calls = methods.get(name);
        check(calls != null && calls.count(VIEW, "pushViewportClip") == 1,
                name + " enters one viewport scope");
        check(calls.count(VIEW, "popViewportClip") >= 2 && calls.finallyHandler,
                name + " restores clipping on success and failure");
        int push = calls.index(VIEW, "pushViewportClip"), pop = calls.index(VIEW, "popViewportClip");
        for (String draw : draws) {
            int index = calls.index(VIEW, draw);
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
            int index = calls.indexOf(owner + "." + name);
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
