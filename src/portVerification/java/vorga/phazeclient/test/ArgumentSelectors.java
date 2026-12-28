package vorga.phazeclient.test;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

/** Method arguments have stable JVM slots even in jars without debug local-variable tables. */
final class ArgumentSelectors {
    private static final String MODIFY = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    private static final String LOCAL = "Lcom/llamalad7/mixinextras/sugar/Local;";
    private int count;

    int count() { return count; }

    void audit(String mixin, MethodNode handler, AnnotationNode injector, MethodNode host, String methodSelector, List<String> errors) {
        boolean pinned = methodSelector.endsWith(host.desc);
        Type[] params = Type.getArgumentTypes(handler.desc);
        if (injector.desc.equals(MODIFY) && argsOnly(injector)) {
            if (params.length != 1 || !params[0].equals(Type.getReturnType(handler.desc))
                    || ((handler.access ^ host.access) & Opcodes.ACC_STATIC) != 0) {
                errors.add(mixin + "." + handler.name + handler.desc + " expected a matching argument transformer (T)T");
            } else {
                verify(mixin, handler, host, injector, params[0], pinned, errors);
            }
        }
        locals(mixin, handler, host, handler.visibleParameterAnnotations, params, pinned, errors);
        locals(mixin, handler, host, handler.invisibleParameterAnnotations, params, pinned, errors);
    }

    private void locals(String mixin, MethodNode handler, MethodNode host, List<AnnotationNode>[] annotations,
                        Type[] params, boolean pinned, List<String> errors) {
        if (annotations == null) return;
        for (int i = 0; i < annotations.length; i++) {
            if (annotations[i] == null) continue;
            for (var annotation : annotations[i]) {
                if (annotation.desc.equals(LOCAL) && argsOnly(annotation)) {
                    verify(mixin, handler, host, annotation, params[i], pinned, errors);
                }
            }
        }
    }

    private void verify(String mixin, MethodNode handler, MethodNode host, AnnotationNode selector,
                        Type type, boolean pinned, List<String> errors) {
        count++;
        int ordinal = number(selector, "ordinal"), index = number(selector, "index");
        List<Integer> slots = matchingSlots(host, type);
        // Repeated parameters need a pinned signature. Otherwise ordinal 0 may silently change meaning.
        if (slots.size() > 1 && !pinned) {
            errors.add(mixin + "." + handler.name + " selects repeated argument type " + type
                    + ", pin the descriptor with " + host.name + host.desc);
        }
        Object names = MixinTargetChecks.value(selector, "name");
        if ((names instanceof List<?> list && !list.isEmpty()) || !matches(slots, ordinal, index)) {
            errors.add(mixin + "." + handler.name + " -> " + host.name + host.desc + " cannot select " + type
                    + " ordinal=" + ordinal + " index=" + index + " matching argument slots=" + slots);
        }
    }

    private static boolean argsOnly(AnnotationNode selector) {
        return Boolean.TRUE.equals(MixinTargetChecks.value(selector, "argsOnly"));
    }

    private static int number(AnnotationNode selector, String key) {
        return MixinTargetChecks.value(selector, key) instanceof Integer number ? number : -1;
    }

    private static List<Integer> matchingSlots(MethodNode host, Type type) {
        int slot = (host.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        List<Integer> slots = new ArrayList<>();
        for (Type argument : Type.getArgumentTypes(host.desc)) {
            if (argument.equals(type)) slots.add(slot);
            slot += argument.getSize();
        }
        return slots;
    }

    private static boolean matches(List<Integer> slots, int ordinal, int index) {
        if (ordinal < -1 || index < -1 || (ordinal >= 0 && index >= 0)) return false;
        if (ordinal >= 0) return ordinal < slots.size();
        if (index >= 0) return slots.contains(index);
        return slots.size() == 1;
    }

    static void selfTest() {
        var host = new MethodNode(0, "probe", "(JIDI)V", null, null);
        var slots = matchingSlots(host, Type.INT_TYPE);
        if (!slots.equals(List.of(3, 6)) || matches(slots, -1, -1) || matches(slots, 2, -1)
                || matches(slots, -1, 5) || matches(slots, 0, 3) || !matches(slots, 1, -1)
                || !matches(slots, -1, 6) || matches(matchingSlots(host, Type.FLOAT_TYPE), -1, -1)) {
            throw new AssertionError("Broken argsOnly ordinal or wide argument slots");
        }
        host.access = Opcodes.ACC_STATIC;
        if (!matches(matchingSlots(host, Type.LONG_TYPE), -1, 0)) throw new AssertionError("Missing static slot zero");
        var handler = new MethodNode(Opcodes.ACC_STATIC, "change", "(I)Z", null, null);
        var selector = new AnnotationNode(MODIFY);
        selector.visit("argsOnly", true);
        var errors = new ArrayList<String>();
        new ArgumentSelectors().audit("Probe", handler, selector, host, host.name, errors);
        if (errors.size() != 1 || !errors.getFirst().contains("(T)T")) throw new AssertionError("Invalid transform accepted");
        errors.clear();
        handler.desc = "(I)I";
        selector.visit("ordinal", 0);
        var audit = new ArgumentSelectors();
        audit.audit("Probe", handler, selector, host, host.name, errors);
        if (errors.size() != 1 || !errors.getFirst().contains("pin the descriptor")) {
            throw new AssertionError("Unpinned repeated argument accepted");
        }
        errors.clear();
        audit.audit("Probe", handler, selector, host, host.name + host.desc, errors);
        if (!errors.isEmpty()) throw new AssertionError(errors);
    }
}
