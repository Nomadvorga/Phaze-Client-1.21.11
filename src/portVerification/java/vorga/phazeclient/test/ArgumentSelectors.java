package vorga.phazeclient.test;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Method arguments have stable JVM slots even in jars without debug local-variable tables. */
final class ArgumentSelectors {
    private static final String MODIFY = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    private static final String LOCAL = "Lcom/llamalad7/mixinextras/sugar/Local;";
    private static final Map<String, Integer> ORDINALS = Map.of(
            "BossBarHudMixin.phaze$tintProgress:[Lnet/minecraft/util/Identifier;", 0,
            "CameraMixin.phaze$forceThirdPersonDuringSlide:Z", 0,
            "DrawContextBossBarMixin.phaze$bossBarVertexTint:I", 4,
            "HeldItemRendererMixin.phaze$oldDefaultPose:F", 2);
    private int count;
    private int captures;

    int count() { return count; }
    int captures() { return captures; }

    void audit(String mixin, MethodNode handler, AnnotationNode injector, MethodNode host, String methodSelector, List<String> errors) {
        boolean pinned = methodSelector.endsWith(host.desc);
        Type[] params = Type.getArgumentTypes(handler.desc);
        if (injector.desc.equals(MODIFY)) {
            if (!argsOnly(injector)) {
                errors.add(mixin + "." + handler.name + " unsupported non-argument @ModifyVariable");
            } else if (params.length != 1 || !params[0].equals(Type.getReturnType(handler.desc))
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
        Integer reviewed = ORDINALS.get(mixin + "." + handler.name + ":" + type.getDescriptor());
        if (reviewed != null && ordinal != reviewed) {
            errors.add(mixin + "." + handler.name + " changed argument ordinal " + ordinal + ", expected " + reviewed);
        }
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

    // For non-argument captures, use the live ranges of the named 1.21.11 jar at the selected
    // instruction. Counting all entries in the method would include expired/reused slots.
    void auditCaptures(String label, MethodNode handler, AnnotationNode injector, MethodNode host,
                       int position, List<String> errors) {
        Type[] parameters = Type.getArgumentTypes(handler.desc);
        List<Type> tail = new ArrayList<>();
        boolean callback = false;
        for (int i = 0; i < parameters.length; i++) {
            Type parameter = parameters[i];
            if (parameter.getDescriptor().startsWith("Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo")) {
                callback = true;
                continue;
            }
            if (callback && !MixinTargetChecks.hasSugar(handler, i)) tail.add(parameter);
            for (var annotations : Arrays.asList(handler.visibleParameterAnnotations, handler.invisibleParameterAnnotations)) {
                if (annotations == null || i >= annotations.length || annotations[i] == null) continue;
                for (var annotation : annotations[i]) {
                    if (!LOCAL.equals(annotation.desc) || argsOnly(annotation)) continue;
                    captures++;
                    var slots = live(host, position).stream().filter(local -> local.desc.equals(parameter.getDescriptor()))
                            .map(local -> local.index).distinct().toList();
                    if (MixinTargetChecks.value(annotation, "name") != null
                            || !matches(slots, number(annotation, "ordinal"), number(annotation, "index"))) {
                        errors.add(label + " @" + position + " cannot capture " + parameter + " live slots=" + slots);
                    }
                }
            }
        }
        Object mode = MixinTargetChecks.value(injector, "locals");
        if (tail.isEmpty() && mode == null) return;
        int first = (host.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (Type arg : Type.getArgumentTypes(host.desc)) first += arg.getSize();
        List<Type> actual = new ArrayList<>();
        for (var local : live(host, position)) {
            if (local.index >= first && actual.size() < tail.size()) actual.add(Type.getType(local.desc));
        }
        captures += tail.size();
        if (!(mode instanceof String[] pair && "CAPTURE_FAILHARD".equals(pair[1])) || tail.isEmpty() || !tail.equals(actual)) {
            errors.add(label + " @" + position + " CAPTURE_FAILHARD parameters " + tail + " live locals " + actual);
        }
    }

    private static List<LocalVariableNode> live(MethodNode host, int position) {
        if (host.localVariables == null) return List.of();
        return host.localVariables.stream()
                .filter(local -> host.instructions.indexOf(local.start) <= position && position < host.instructions.indexOf(local.end))
                .sorted(Comparator.comparingInt(local -> local.index)).toList();
    }

    private static boolean argsOnly(AnnotationNode selector) {
        return Boolean.TRUE.equals(MixinTargetChecks.value(selector, "argsOnly"));
    }

    static int selectedSlot(MethodNode host, AnnotationNode selector, Type type) {
        if (!argsOnly(selector)) return -1;
        var slots = matchingSlots(host, type);
        int ordinal = number(selector, "ordinal"), index = number(selector, "index");
        if (!matches(slots, ordinal, index)) return -1;
        return index >= 0 ? index : slots.get(Math.max(0, ordinal));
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
        handler.name = "phaze$bossBarVertexTint";
        audit.audit("DrawContextBossBarMixin", handler, selector, host, host.name + host.desc, errors);
        if (errors.size() != 1 || !errors.getFirst().contains("expected 4")) throw new AssertionError("Changed ordinal accepted");
    }
}
