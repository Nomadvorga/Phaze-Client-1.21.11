package vorga.phazeclient.benchmark.world;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/** Checks named-jar selectors/callback descriptors without initializing Minecraft or applying mixins. */
public final class WorldRenderBenchmarkMixinChecks {
    private static final String BASE = "vorga/phazeclient/mixins/test/WorldRenderBenchmarkTestMixins$";
    private WorldRenderBenchmarkMixinChecks() { }

    public static void main(String[] args) throws Exception {
        int checked = 0;
        for (String nested : List.of("ClientLoop", "Predictions", "PredictionGeometry", "GpuSubmissions", "PredictionOutputs", "Circles",
                "Hitboxes", "VisibleEntities", "VanillaInventory", "Inventory", "InventoryDisplay", "Shulker", "GuiSubmissions")) {
            ClassNode mixin = read(BASE + nested);
            AnnotationNode declaration = mixin.invisibleAnnotations == null ? null : mixin.invisibleAnnotations.stream()
                    .filter(a -> a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")).findFirst().orElse(null);
            if (declaration == null && mixin.visibleAnnotations != null) declaration = mixin.visibleAnnotations.stream()
                    .filter(a -> a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")).findFirst().orElse(null);
            if (declaration == null) throw new AssertionError("missing mixin annotation " + nested);
            Map<String, Object> settings = values(declaration);
            List<?> targets = (List<?>) settings.getOrDefault("value", settings.get("targets"));
            if (targets == null || targets.size() != 1) throw new AssertionError("expected one mixin target");
            Object targetValue = targets.getFirst();
            ClassNode target = read(targetValue instanceof Type type ? type.getInternalName() : targetValue.toString().replace('.', '/'));
            for (var field : mixin.fields) if (field.visibleAnnotations != null && field.visibleAnnotations.stream()
                    .anyMatch(a -> a.desc.equals("Lorg/spongepowered/asm/mixin/Shadow;"))) {
                if (target.fields.stream().noneMatch(f -> f.name.equals(field.name) && f.desc.equals(field.desc))) {
                    throw new AssertionError("missing shadow field " + target.name + '.' + field.name);
                }
            }
            for (MethodNode handler : mixin.methods) {
                if (handler.visibleAnnotations == null) continue;
                for (AnnotationNode annotation : handler.visibleAnnotations) {
                    boolean inject = annotation.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;");
                    if (!inject && !annotation.desc.endsWith("/ModifyExpressionValue;")) continue;
                    Map<String, Object> injection = values(annotation);
                    for (Object selectorValue : (List<?>) injection.get("method")) {
                        String selector = selectorValue.toString();
                        String name = selector.contains("(") ? selector.substring(0, selector.indexOf('(')) : selector;
                        String descriptor = selector.contains("(") ? selector.substring(selector.indexOf('(')) : null;
                        List<MethodNode> matches = target.methods.stream().filter(m -> m.name.equals(name)
                                && (descriptor == null || descriptor.equals(m.desc))).toList();
                        if (matches.isEmpty() && Integer.valueOf(0).equals(injection.get("require"))) continue;
                        if (matches.size() != 1) throw new AssertionError(target.name + " selector " + selector + " matches=" + matches.size());
                        MethodNode method = matches.getFirst();
                        if (inject) {
                            if ((handler.access & Opcodes.ACC_STATIC) != (method.access & Opcodes.ACC_STATIC)) throw new AssertionError("static callback mismatch " + handler.name);
                            Type[] callbackArgs = Type.getArgumentTypes(handler.desc);
                            String expected = Type.getReturnType(method.desc).getSort() == Type.VOID ? "CallbackInfo" : "CallbackInfoReturnable";
                            int callbackIndex = -1;
                            for (int i = 0; i < callbackArgs.length; i++) if (callbackArgs[i].getClassName().equals("org.spongepowered.asm.mixin.injection.callback." + expected)) callbackIndex = i;
                            if (callbackIndex < 0) throw new AssertionError("callback kind " + handler.name);
                            Type[] targetArgs = Type.getArgumentTypes(method.desc);
                            if (callbackIndex != 0 && callbackIndex != targetArgs.length) throw new AssertionError("callback arity " + handler.name);
                            for (int i = 0; i < callbackIndex; i++) if (!callbackArgs[i].equals(targetArgs[i])) throw new AssertionError("callback parameter " + handler.name + " #" + i);
                            for (int i = callbackIndex + 1; i < callbackArgs.length; i++) {
                                var parameters = handler.invisibleParameterAnnotations;
                                AnnotationNode local = parameters == null || parameters[i] == null ? null : parameters[i].stream()
                                        .filter(a -> a.desc.equals("Lcom/llamalad7/mixinextras/sugar/Local;")).findFirst().orElse(null);
                                if (local == null || !Boolean.TRUE.equals(values(local).get("argsOnly"))) throw new AssertionError("unsupported local capture " + handler.name);
                                Type capture = callbackArgs[i];
                                if (Arrays.stream(targetArgs).filter(capture::equals).count() != 1) throw new AssertionError("ambiguous captured argument " + handler.name);
                            }
                        }
                        Object atValue = injection.get("at");
                        List<?> ats = atValue instanceof List<?> list ? list : List.of(atValue);
                        for (Object value : ats) {
                            Map<String, Object> at = values((AnnotationNode) value);
                            if (!"INVOKE".equals(at.get("value"))) continue;
                            String instruction = at.get("target").toString();
                            int semicolon = instruction.indexOf(';');
                            String owner = instruction.substring(1, semicolon), call = instruction.substring(semicolon + 1);
                            int paren = call.indexOf('(');
                            int count = 0;
                            for (AbstractInsnNode node : method.instructions) if (node instanceof MethodInsnNode invoke
                                    && invoke.owner.equals(owner) && invoke.name.equals(call.substring(0, paren)) && invoke.desc.equals(call.substring(paren))) count++;
                            int ordinal = (Integer) at.getOrDefault("ordinal", 0);
                            if (count <= ordinal) throw new AssertionError("missing invocation " + instruction + " ordinal=" + ordinal);
                        }
                        checked++;
                    }
                }
            }
        }
        System.out.println("WORLD_RENDER_MIXIN_CHECKS=PASS selectors=" + checked + " (static named-bytecode validation; runtime weaving still required)");
    }

    private static Map<String, Object> values(AnnotationNode annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (annotation.values != null) for (int i = 0; i < annotation.values.size(); i += 2) values.put(annotation.values.get(i).toString(), annotation.values.get(i + 1));
        return values;
    }
    private static ClassNode read(String name) throws Exception {
        try (InputStream in = WorldRenderBenchmarkMixinChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (in == null) throw new AssertionError("missing named class " + name);
            ClassNode result = new ClassNode(); new ClassReader(in).accept(result, 0); return result;
        }
    }
}
