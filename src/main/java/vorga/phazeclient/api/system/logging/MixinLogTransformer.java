package vorga.phazeclient.api.system.logging;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Stack-neutral numeric probes, only in methods actually merged by this mixin. */
public final class MixinLogTransformer {
    private static final String LOG = "vorga/phazeclient/api/system/logging/FullLog";
    private static final String MODULES = "vorga/phazeclient/implement/features/modules/";
    private static final String MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    private MixinLogTransformer() {}

    public static int instrument(ClassNode target, String mixinClassName) {
        if (mixinClassName.contains(".FullLogging")) return 0;
        Set<String> mixinOwners = new LinkedHashSet<>();
        for (MethodNode method : target.methods) if (mergedBy(method, mixinClassName)) collectOwners(method, mixinOwners);
        int count = 0;
        Map<String, Integer> expectedHandlers = new LinkedHashMap<>();
        for (MethodNode method : target.methods) {
            if (method.name.startsWith("<") || !mergedBy(method, mixinClassName)
                    || (method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0 || alreadyInstrumented(method)) continue;
            Set<String> owners = new LinkedHashSet<>();
            collectOwners(method, owners);
            if (owners.isEmpty()) owners.addAll(mixinOwners);
            String features = String.join(";", owners);
            String name = method.name + method.desc;
            int id = FullLog.registerProbe(mixinClassName, name, features);
            expectedHandlers.put(name, id);
            AbstractInsnNode[] original = method.instructions.toArray();
            method.instructions.insert(probe(id, FullLogCounters.ENTER));
            for (AbstractInsnNode instruction : original) {
                int opcode = instruction.getOpcode();
                if (instruction instanceof MethodInsnNode call && call.owner.startsWith(MODULES)
                        && !"getInstance".equals(call.name) && !"isEnabled".equals(call.name) && !call.name.startsWith("<")) {
                    int featureId = FullLog.registerFeatureProbe(call.owner, call.name + call.desc, mixinClassName + "#" + name);
                    method.instructions.insertBefore(instruction, probe(featureId, FullLogCounters.ENTER));
                    method.instructions.insert(instruction, probe(featureId, FullLogCounters.RETURN_OK));
                }
                if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) method.instructions.insertBefore(instruction, probe(id, FullLogCounters.RETURN_OK));
                else if (opcode == Opcodes.ATHROW) method.instructions.insertBefore(instruction, errorProbe(id));
            }
            Set<LabelNode> handlers = new HashSet<>();
            if (method.tryCatchBlocks != null) {
                for (TryCatchBlockNode block : method.tryCatchBlocks) {
                    if (!handlers.add(block.handler)) continue;
                    AbstractInsnNode first = block.handler.getNext();
                    while (first != null && first.getOpcode() < 0) first = first.getNext();
                    if (first != null) method.instructions.insertBefore(first, errorProbe(id));
                }
            }
            // No new locals, branches, or handlers. Existing 1.21.11 stack maps remain valid.
            method.maxStack += 4;
            count++;
        }
        if (!expectedHandlers.isEmpty()) {
            for (MethodNode caller : target.methods) {
                boolean changed = false;
                for (AbstractInsnNode instruction : caller.instructions.toArray()) {
                    if (!(instruction instanceof MethodInsnNode call) || !target.name.equals(call.owner)) continue;
                    Integer id = expectedHandlers.get(call.name + call.desc);
                    if (id == null) continue;
                    caller.instructions.insertBefore(instruction, probe(id, FullLogCounters.EXPECTED));
                    changed = true;
                }
                if (changed) caller.maxStack += 3;
            }
        }
        return count;
    }

    private static void collectOwners(MethodNode method, Set<String> owners) {
        for (AbstractInsnNode instruction : method.instructions) {
            String owner = instruction instanceof MethodInsnNode call ? call.owner : instruction instanceof FieldInsnNode field ? field.owner : "";
            if (owner.startsWith(MODULES)) owners.add(owner);
        }
    }

    private static boolean mergedBy(MethodNode method, String source) {
        return hasSource(method.visibleAnnotations, source) || hasSource(method.invisibleAnnotations, source);
    }

    private static boolean hasSource(List<AnnotationNode> annotations, String source) {
        if (annotations == null) return false;
        for (AnnotationNode annotation : annotations) {
            if (!MERGED.equals(annotation.desc) || annotation.values == null) continue;
            for (int index = 0; index + 1 < annotation.values.size(); index += 2)
                if ("mixin".equals(annotation.values.get(index)) && source.equals(annotation.values.get(index + 1))) return true;
        }
        return false;
    }

    private static boolean alreadyInstrumented(MethodNode method) {
        for (AbstractInsnNode instruction : method.instructions)
            if (instruction instanceof MethodInsnNode call && LOG.equals(call.owner) && ("mixin".equals(call.name) || "probe".equals(call.name))) return true;
        return false;
    }

    private static InsnList probe(int id, int phase) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(id));
        code.add(new LdcInsnNode(phase));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, LOG, "probe", "(II)V", false));
        return code;
    }

    private static InsnList errorProbe(int id) {
        InsnList code = new InsnList();
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new LdcInsnNode(id));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, LOG, "probeError", "(Ljava/lang/Throwable;I)V", false));
        return code;
    }
}
