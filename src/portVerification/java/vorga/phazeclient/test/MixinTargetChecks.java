package vorga.phazeclient.test;

import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import vorga.phazeclient.mixins.PhazeMixinPlugin.ExordiumLayout;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class MixinTargetChecks {
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/";
    private static final String MODIFY_ARG = MIXIN + "injection/ModifyArg;";
    private static final String OPERATION_PACKAGE = "Lcom/llamalad7/mixinextras/injector/wrapoperation/";
    private static final String WRAP_OPERATION = OPERATION_PACKAGE + "WrapOperation;";
    // Sodium and Iris are always on the pinned compile classpath. The optional classpath
    // must contain Sodium Extra and exactly one complete Exordium layout.
    private static final ExordiumLayout EXORDIUM = ExordiumLayout.detect(name ->
            MixinTargetChecks.class.getClassLoader().getResource(name + ".class") != null);
    private static final Map<String, String> OPTIONAL_TARGETS = Map.of(
            "exordium/ExordiumBufferInstanceMixin", "dev/tr7zw/exordium/components/BufferInstance",
            "exordium/ExordiumMainBufferMixin", "dev/tr7zw/exordium/components/BufferInstance",
            "exordium/ExordiumHudBufferMixin", "dev/tr7zw/exordium/components/HudBuffer",
            "exordium/ExordiumBufferedComponentMixin", "dev/tr7zw/exordium/render/BufferedComponent",
            "exordium/ExordiumDelayedRenderCallManagerMixin", "dev/tr7zw/exordium/util/DelayedRenderCallManager",
            "sodiumextra/SodiumExtraFrameCounterMixin", "me/flashyreese/mods/sodiumextra/client/FrameCounter");

    private static final InjectionPoints POINTS = new InjectionPoints();
    private static final Set<String> ABSENT = new HashSet<>();
    private static final List<String> INJECTORS = new ArrayList<>();
    private static int defaultRequire, explicitOptional, implicitOptional;
    // FullLoggingGuiMixin deliberately targets components with different sets of input overrides.
    private static final Map<String, Integer> GUI_OVERRIDES = Map.of(
            "mouseClicked(DDI)Z", 42, "mouseReleased(DDI)Z", 20, "mouseDragged(DDIDD)Z", 13,
            "mouseScrolled(DDD)Z", 13, "keyPressed(III)Z", 18, "keyReleased(III)Z", 3);
    private static final Map<String, ClassNode> CLASSES = new HashMap<>();
    private static final Map<String, String> CLASS_NAMES = new HashMap<>();
    private static final Map<String, String> MEMBER_NAMES = new HashMap<>();
    private static final Remapper MAPPINGS = new Remapper() {
        @Override public String map(String name) { return CLASS_NAMES.getOrDefault(name, name); }
        @Override public String mapMethodName(String owner, String name, String descriptor) {
            return MEMBER_NAMES.getOrDefault(owner + ";" + name + descriptor, name);
        }
        @Override public String mapFieldName(String owner, String name, String descriptor) {
            return MEMBER_NAMES.getOrDefault(owner + ";" + name + ":" + descriptor, name);
        }
    };
    private static final List<String> ERRORS = new ArrayList<>();
    private static final List<String> SKIPPED = new ArrayList<>();
    private static final List<String> INACTIVE = new ArrayList<>();
    private static int checked;
    private static final ArgumentSelectors ARGUMENTS = new ArgumentSelectors();

    public static void main(String[] args) throws Exception {
        ArgumentSelectors.selfTest();
        InjectionPointChecks.main(args);
        loadMappings();
        check(EXORDIUM != ExordiumLayout.UNSUPPORTED, "Exordium", "incomplete or mixed classpath");
        check(EXORDIUM != ExordiumLayout.ABSENT || !Boolean.getBoolean("phaze.port.requireOptional"),
                "Exordium", "missing required optional distribution");
        auditExordium();
        var config = JsonParser.parseString(Files.readString(Path.of("src/main/resources/phaze.mixins.json"))).getAsJsonObject();
        check(config.get("required").getAsBoolean() && config.get("plugin").getAsString()
                .equals("vorga.phazeclient.mixins.PhazeMixinPlugin"), "phaze.mixins.json", "required config and layout plugin");
        String root = config.get("package").getAsString().replace('.', '/') + "/";
        defaultRequire = config.getAsJsonObject("injectors").get("defaultRequire").getAsInt();
        Set<String> registered = new HashSet<>();
        for (String section : List.of("mixins", "client")) {
            for (var entry : config.getAsJsonArray(section)) {
                String name = root + entry.getAsString().replace('.', '/');
                check(registered.add(name), name, "registered only once");
                audit(name, OPTIONAL_TARGETS.get(name.substring(root.length())));
            }
        }
        for (String mixin : OPTIONAL_TARGETS.keySet()) check(registered.contains(root + mixin), mixin, "stale optional target");
        check(registered.size() == 140 && INJECTORS.size() == 332, "1.21.11", "review changes to the 140 mixins / 332 injectors");
        check(defaultRequire == 0 && explicitOptional == 33 && implicitOptional == 177,
                "1.21.11", "review changes to optional injectors and defaultRequire");
        POINTS.finish(ABSENT, ERRORS);
        check(ARGUMENTS.count() == 19 && ARGUMENTS.captures() == 21,
                "1.21.11", "expected 19 argument selectors and 21 local captures");
        auditConsumedMixins(root, registered);
        auditAccessWidener();
        Path report = Path.of("build/reports/port/mixin-targets.txt");
        Files.createDirectories(report.getParent());
        String summary = "Checked " + registered.size() + " mixins, " + INJECTORS.size() + " injectors ("
                + explicitOptional + " explicit require=0, " + implicitOptional + " default require=0), "
                + POINTS.report().size() + " injection point selections, " + checked + " selectors/members/access wideners, "
                + ARGUMENTS.count() + " argument selectors, " + ARGUMENTS.captures() + " local captures, "
                + ERRORS.size() + " mismatches, " + SKIPPED.size() + " optional mixins unavailable, Exordium " + EXORDIUM
                + " (" + INACTIVE.size() + " inactive mixins)";
        Files.writeString(report, summary + "\n" + String.join("\n", ERRORS) + "\n" + String.join("\n", SKIPPED)
                + "\n" + String.join("\n", INACTIVE) + "\n\n" + String.join("\n", INJECTORS)
                + "\n\n" + String.join("\n", POINTS.report()));
        System.out.println(summary);
        SKIPPED.forEach(System.out::println);
        ERRORS.forEach(System.err::println);
        if (!ERRORS.isEmpty()) throw new AssertionError("Mixin target audit failed; see " + report);
    }

    private static void auditConsumedMixins(String root, Set<String> registered) throws Exception {
        Path output = Path.of("build/classes/java/main");
        check(Files.isDirectory(output), output.toString(), "production bytecode is available");
        if (!Files.isDirectory(output)) return;
        Set<String> consumers = new TreeSet<>();
        try (var files = Files.walk(output)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                String name = output.relativize(file).toString().replace('\\', '/').replaceFirst("\\.class$", "");
                ClassNode node = read(name);
                if (node == null) { ERRORS.add("Missing production bytecode " + name); continue; }
                if (annotation(node.visibleAnnotations, node.invisibleAnnotations, MIXIN + "Mixin;") != null) {
                    check(registered.contains(name), name, "compiled @Mixin must be registered");
                }
                for (MethodNode method : node.methods) for (AbstractInsnNode instruction : method.instructions) {
                    String owner = instruction instanceof TypeInsnNode type ? type.desc
                            : instruction instanceof MethodInsnNode call ? call.owner : null;
                    if (owner != null && owner.startsWith(root)) consumers.add(owner);
                }
            }
        }
        for (String name : consumers) {
            ClassNode node = read(name);
            check(node != null, name, "consumed mixin class is available");
            if (node != null && annotation(node.visibleAnnotations, node.invisibleAnnotations, MIXIN + "Mixin;") != null)
                check(registered.contains(name), name, "consumed mixin interface is registered");
        }
    }

    private static void auditExordium() throws Exception {
        if (EXORDIUM == ExordiumLayout.ABSENT || EXORDIUM == ExordiumLayout.UNSUPPORTED) return;
        String root = "dev/tr7zw/exordium/";
        ClassNode instance = read(root + "components/BufferInstance");
        ClassNode tracker = read(root + "util/PacingTracker");
        check(tracker != null && declared(tracker, "isCooldownOver()Z").size() == 1, root, "pacing decision");
        if (EXORDIUM == ExordiumLayout.MAIN_BUFFER) {
            check(declared(instance, "postRender()V").size() == 1
                    && hasField(instance, "buffer", "L" + root + "components/BufferedComponent;"), root, "whole GUI buffer");
            // Both stages must still consume the main buffer. Matching an unused BufferInstance
            // method alone would silently lose the refresh when Exordium reroutes the GUI.
            checkBufferCalls("GuiMixin", "render", List.of("skipGuiRendering()Z"));
            checkBufferCalls("GuiRendererMixin", "drawWrapper", List.of("renderBuffer()Z", "postRender()V"));
            return;
        }
        // Reflection in the component bridge also depends on these exact fields and argument types.
        String args = "(Ljava/lang/Object;Lnet/minecraft/client/gui/DrawContext;)";
        for (String method : List.of("renderBuffer" + args + "Z", "postRender" + args + "V",
                "registerUpdateListener(Ljava/util/function/Supplier;)V")) {
            check(declared(instance, method).size() == 1, instance.name, method);
        }
        check(hasField(instance, "id", "Lnet/minecraft/util/Identifier;")
                && hasField(instance, "buffer", "L" + root + "render/BufferedComponent;")
                && hasField(instance, "isCapturing", "Z")
                && hasField(instance, "pacing", "L" + root + "util/PacingTracker;"), instance.name, "component bridge fields");
        check(tracker != null && declared(tracker, "setCooldown(J)V").size() == 1, root, "component pacing");
        check(hasField(read(root + "components/HudBuffer"), "category", "L" + root + "components/HudCategory;"),
                root, "HUD category");
    }

    private static void checkBufferCalls(String mixin, String method, List<String> expected) throws Exception {
        String root = "dev/tr7zw/exordium/";
        String buffer = root + "components/BufferInstance";
        ClassNode owner = read(root + "mixin/" + mixin);
        var methods = owner == null ? List.<MethodNode>of() : declared(owner, method);
        List<String> calls = new ArrayList<>();
        if (methods.size() == 1) {
            for (var instruction : methods.getFirst().instructions) {
                if (!(instruction instanceof MethodInsnNode call)) continue;
                if (call.owner.equals(root + "ExordiumModBase") && call.name.equals("getMainBuffer")
                        && call.desc.equals("()L" + buffer + ";")) calls.add("getMainBuffer");
                if (call.owner.equals(buffer)) calls.add(call.name + call.desc);
            }
        }
        check(!calls.isEmpty() && calls.getFirst().equals("getMainBuffer") && calls.subList(1, calls.size()).equals(expected),
                mixin + "." + method, "expected main buffer calls " + expected + ", found " + calls);
    }

    private static void auditAccessWidener() throws Exception {
        Path path = Path.of("src/main/resources/phaze.accesswidener");
        List<String> lines = Files.readAllLines(path);
        check(lines.getFirst().strip().equals("accessWidener v2 named"), path.toString(), "named v2 header");
        for (int index = 1; index < lines.size(); index++) {
            String line = lines.get(index).split("#", 2)[0].strip();
            if (line.isEmpty()) continue;
            String[] entry = line.split("\\s+");
            String location = path + ":" + (index + 1);
            if (entry.length < 3) { check(false, location, "invalid entry " + line); continue; }
            ClassNode owner = read(entry[2]);
            check(owner != null, location, "class " + entry[2]);
            if (owner == null) continue;
            switch (entry[1]) {
                case "class" -> check(entry.length == 3, location, "class entry arity");
                case "field" -> check(entry.length == 5 && owner.fields.stream().anyMatch(field ->
                        field.name.equals(entry[3]) && field.desc.equals(entry[4])), location, "declared field " + line);
                case "method" -> check(entry.length == 5 && owner.methods.stream().anyMatch(method ->
                        method.name.equals(entry[3]) && method.desc.equals(entry[4])), location, "declared method " + line);
                default -> check(false, location, "unknown member kind " + entry[1]);
            }
        }
    }

    private static void loadMappings() throws Exception {
        Path path = Path.of(System.getProperty("phaze.port.mappings"));
        List<String> lines = Files.readAllLines(path);
        String[] header = lines.getFirst().split("\t");
        if (!Arrays.asList(header).containsAll(List.of("official", "intermediary", "named"))) {
            throw new IllegalStateException("Expected official/intermediary/named Yarn mappings: " + path);
        }
        Map<String, String> intermediaryNames = new HashMap<>();
        for (String line : lines) if (line.startsWith("c\t")) {
            String[] values = line.split("\t", -1);
            CLASS_NAMES.put(values[1], values[3]);
            CLASS_NAMES.put(values[2], values[3]);
            intermediaryNames.put(values[1], values[2]);
        }
        Remapper intermediary = new Remapper() {
            @Override public String map(String name) { return intermediaryNames.getOrDefault(name, name); }
        };
        String officialOwner = null, intermediaryOwner = null;
        for (String line : lines) {
            if (line.startsWith("c\t")) {
                String[] values = line.split("\t", -1);
                officialOwner = values[1]; intermediaryOwner = values[2];
            } else if (line.startsWith("\tm\t") || line.startsWith("\tf\t")) {
                String[] values = line.split("\t", -1);
                boolean method = values[1].equals("m");
                String separator = method ? "" : ":";
                String descriptor = method ? intermediary.mapMethodDesc(values[2]) : intermediary.mapDesc(values[2]);
                MEMBER_NAMES.put(officialOwner + ";" + values[3] + separator + values[2], values[5]);
                MEMBER_NAMES.put(intermediaryOwner + ";" + values[4] + separator + descriptor, values[5]);
            }
        }
    }

    private static void audit(String name, String optional) throws Exception {
        ClassNode mixin = read(name);
        if (mixin == null) { ERRORS.add("Missing registered mixin " + name); return; }
        AnnotationNode definition = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, MIXIN + "Mixin;");
        if (definition == null) { ERRORS.add("No @Mixin on " + name); return; }
        List<String> targets = new ArrayList<>();
        for (Object value : list(value(definition, "value"))) targets.add(((Type) value).getInternalName());
        for (Object value : list(value(definition, "targets"))) targets.add(value.toString().replace('.', '/'));
        check(!targets.isEmpty(), name, "at least one @Mixin target");
        if (optional != null) check(targets.equals(List.of(optional)), name, "expected optional target " + optional);
        String simple = name.substring(name.lastIndexOf('/') + 1);
        boolean gui = simple.equals("FullLoggingGuiMixin");
        int targetCount = gui ? 42 : simple.equals("ChatHudBackendPoseAccess") ? 2 : 1;
        check(targets.size() == targetCount, name, "expected " + targetCount + " @Mixin targets");
        check(new HashSet<>(targets).size() == targets.size(), name, "duplicate @Mixin target");
        Map<String, Integer> optionalMatches = new LinkedHashMap<>();
        for (MethodNode method : mixin.methods) for (AnnotationNode injector : annotations(method)) {
            if (!isInjector(injector)) continue;
            int require = required(injector);
            if (simple.equals("ExordiumMainBufferMixin")) {
                check(require == 1 && Integer.valueOf(1).equals(value(injector, "allow")),
                        name, method.name + " must apply exactly once");
            }
            if (simple.equals("ExordiumDelayedRenderCallManagerMixin")) {
                check(require == 1, name, "component render hook must stay required");
            }
            if (require == 0) {
                if (Integer.valueOf(0).equals(value(injector, "require"))) explicitOptional++;
                else implicitOptional++;
            }
            INJECTORS.add(simple + "." + method.name + " " + injector.desc + " " + value(injector, "method")
                    + " require=" + require + " allow=" + Objects.toString(value(injector, "allow"), "*"));
        }
        for (String targetName : targets) {
            if (name.contains("/mixins/exordium/") && !EXORDIUM.applies(simple)) {
                check(optional != null, name, "missing optional target contract");
                ABSENT.add(simple);
                if (EXORDIUM == ExordiumLayout.ABSENT) SKIPPED.add(name + ": Exordium absent");
                else INACTIVE.add(name + ": inactive for Exordium " + EXORDIUM);
                continue;
            }
            ClassNode target = read(targetName);
            if (target == null) {
                if (targetName.equals(optional) && !name.contains("/mixins/exordium/") && !Boolean.getBoolean("phaze.port.requireOptional")) {
                    ABSENT.add(simple);
                    SKIPPED.add(name + ": optional target not on verification classpath: " + targetName);
                } else ERRORS.add(name + ": absent required target " + targetName);
                continue;
            }
            for (FieldNode field : mixin.fields) {
                var shadow = annotation(field.visibleAnnotations, field.invisibleAnnotations, MIXIN + "Shadow;");
                if (shadow != null) check(hasField(target, field.name, field.desc) || aliases(shadow).stream().anyMatch(alias -> hasFieldUnchecked(target, alias, field.desc)), name, "@Shadow field " + field.name + field.desc);
            }
            for (MethodNode method : mixin.methods) {
                var shadow = annotation(method.visibleAnnotations, method.invisibleAnnotations, MIXIN + "Shadow;");
                if (shadow != null) {
                    String prefix = Objects.toString(value(shadow, "prefix"), "shadow$");
                    String member = method.name.startsWith(prefix) ? method.name.substring(prefix.length()) : method.name;
                    check(!methods(target, member + method.desc).isEmpty() || aliases(shadow).stream().anyMatch(alias -> !methodsUnchecked(target, alias + method.desc).isEmpty()), name, "@Shadow method " + member + method.desc);
                }
                for (AnnotationNode annotation : annotations(method)) {
                    if (annotation.desc.equals(MIXIN + "gen/Accessor;")) accessor(name, target, method, annotation);
                    if (annotation.desc.equals(MIXIN + "gen/Invoker;")) invoker(name, target, method, annotation);
                    if (isInjector(annotation)) {
                        auditInjector(simple, target, method, annotation, gui, optionalMatches);
                    }
                }
            }
        }
        optionalMatches.forEach((key, count) -> {
            String selector = key.substring(key.lastIndexOf(':') + 1);
            Integer expected = GUI_OVERRIDES.get(selector);
            check(Objects.equals(expected, count), name, key + " declared by " + count + " components, expected " + expected);
        });
    }

    private static boolean isInjector(AnnotationNode annotation) {
        return annotation.desc.startsWith(MIXIN + "injection/")
                || annotation.desc.startsWith("Lcom/llamalad7/mixinextras/injector/");
    }

    private static int required(AnnotationNode injector) {
        return value(injector, "require") instanceof Integer n && n >= 0 ? n : defaultRequire;
    }

    private static void auditInjector(String mixin, ClassNode target, MethodNode handler, AnnotationNode injector,
                                      boolean gui, Map<String, Integer> optionalMatches) {
        String label = mixin + "." + handler.name + " -> " + target.name;
        var selectors = list(value(injector, "method"));
        var points = list(value(injector, "at"));
        boolean wrapMethod = injector.desc.endsWith("/WrapMethod;");
        check(!selectors.isEmpty() && (wrapMethod == points.isEmpty()), label, "expected method and matching @At selectors");
        boolean sparse = gui && injector.desc.equals(MIXIN + "injection/Inject;")
                && Integer.valueOf(0).equals(value(injector, "require"));
        Map<MethodNode, Set<Integer>> matches = new LinkedHashMap<>();
        for (Object item : selectors) {
            String selector = item.toString();
            // Mixin applies injectors only to code declared in the target. Inherited members are
            // valid for shadow resolution but cannot stand in for absent target methods here.
            var selected = declared(target, selector);
            if (sparse) {
                optionalMatches.merge(handler.name + ":" + selector, selected.size(), Integer::sum);
                if (selected.isEmpty()) continue;
            }
            check(selected.size() == 1, label, selector + " matched " + selected.size() + " declarations, pin the descriptor");
            if (selected.size() != 1) continue;
            MethodNode host = selected.getFirst();
            if (matches.containsKey(host)) {
                ERRORS.add(label + " duplicate method selector " + selector);
                continue;
            }
            var positions = new HashSet<Integer>();
            matches.put(host, positions);
            ARGUMENTS.audit(mixin, handler, injector, host, selector, ERRORS);
            check(host.instructions.size() > 0, label, selector + " has no code");
            if (wrapMethod) {
                check(signatureMatches(handler, host, null, injector), label, "invalid @WrapMethod for " + selector);
                positions.add(0);
            }
            for (Object point : points) {
                var at = (AnnotationNode) point;
                if (injector.desc.equals(MODIFY_ARG) || injector.desc.equals(WRAP_OPERATION)
                        || injector.desc.endsWith("/ModifyArgs;") || injector.desc.endsWith("/Redirect;")
                        || injector.desc.endsWith("/WrapWithCondition;")) {
                    check("INVOKE".equals(value(at, "value")) && value(at, "shift") == null,
                            label, "expected unshifted INVOKE for " + injector.desc);
                }
                try {
                    for (int position : POINTS.select(mixin, handler, injector, host, at, target.name)) {
                        positions.add(position);
                        ARGUMENTS.auditCaptures(label, handler, injector, host, position, ERRORS);
                        check(signatureMatches(handler, host, host.instructions.get(position), injector),
                                label, handler.desc + " incompatible with " + host.name + host.desc + " @" + value(at, "value"));
                    }
                } catch (IllegalArgumentException error) {
                    ERRORS.add(label + " " + selector + " " + error.getMessage());
                }
            }
        }
        // Mixin deduplicates overlapping points on the same instruction and counts across
        // all methods of this target, never across different target classes.
        int total = matches.values().stream().mapToInt(Set::size).sum();
        int require = required(injector);
        int allow = value(injector, "allow") instanceof Integer n ? n : Integer.MAX_VALUE;
        if (!sparse || !matches.isEmpty()) {
            check(InjectionPoints.withinBounds(total, require, allow), label,
                    total + " unique sites for " + selectors + " require=" + require + " allow=" + allow);
        }
    }

    private static boolean callbackMatches(MethodNode handler, MethodNode host) {
        Type[] arguments = Type.getArgumentTypes(handler.desc);
        Type[] targetArguments = Type.getArgumentTypes(host.desc);
        List<Integer> capturedArguments = new ArrayList<>();
        int callback = -1;
        for (int index = 0; index < arguments.length; index++) {
            String descriptor = arguments[index].getDescriptor();
            if (descriptor.equals(MIXIN + "injection/callback/CallbackInfo;")
                    || descriptor.equals(MIXIN + "injection/callback/CallbackInfoReturnable;")) {
                callback = index;
                boolean returning = Type.getReturnType(host.desc).getSort() != Type.VOID;
                if (returning != descriptor.endsWith("CallbackInfoReturnable;")) return false;
                break;
            }
            if (!hasSugar(handler, index)) capturedArguments.add(index);
        }
        if (callback < 0 || Type.getReturnType(handler.desc).getSort() != Type.VOID) return false;
        if (capturedArguments.isEmpty()) return true;
        if (capturedArguments.size() != targetArguments.length) return false;
        for (int index = 0; index < targetArguments.length; index++) {
            int parameter = capturedArguments.get(index);
            if (!arguments[parameter].equals(targetArguments[index]) && !hasParameterAnnotation(handler, parameter, MIXIN + "injection/Coerce;")) return false;
        }
        return true;
    }

    static boolean hasSugar(MethodNode method, int index) {
        for (List<AnnotationNode>[] annotations : Arrays.asList(method.visibleParameterAnnotations, method.invisibleParameterAnnotations)) {
            if (annotations != null && index < annotations.length && annotations[index] != null) {
                for (AnnotationNode annotation : annotations[index]) if (annotation.desc.startsWith("Lcom/llamalad7/mixinextras/sugar/")) return true;
            }
        }
        return false;
    }

    private static boolean hasParameterAnnotation(MethodNode method, int index, String descriptor) {
        for (List<AnnotationNode>[] annotations : Arrays.asList(method.visibleParameterAnnotations, method.invisibleParameterAnnotations)) {
            if (annotations != null && index < annotations.length && annotations[index] != null) {
                for (AnnotationNode annotation : annotations[index]) if (annotation.desc.equals(descriptor)) return true;
            }
        }
        return false;
    }

    private static void accessor(String name, ClassNode target, MethodNode method, AnnotationNode annotation) throws Exception {
        String field = Objects.toString(value(annotation, "value"), "");
        if (field.isEmpty()) field = inferredName(method.name, "get", "set", "is");
        Type type = Type.getMethodType(method.desc);
        String descriptor = type.getArgumentTypes().length == 0 ? type.getReturnType().getDescriptor() : type.getArgumentTypes()[0].getDescriptor();
        check(hasField(target, field, descriptor), name, "@Accessor " + field + descriptor);
    }

    private static void invoker(String name, ClassNode target, MethodNode method, AnnotationNode annotation) throws Exception {
        String member = Objects.toString(value(annotation, "value"), "");
        if (member.isEmpty()) member = inferredName(method.name, "call", "invoke");
        String descriptor = method.desc;
        if (member.equals("<init>")) descriptor = descriptor.substring(0, descriptor.indexOf(')') + 1) + "V";
        check(!methods(target, member + descriptor).isEmpty(), name, "@Invoker " + member + descriptor);
    }

    static boolean signatureMatches(MethodNode handler, MethodNode host, AbstractInsnNode insn, AnnotationNode injector) {
        boolean sameStatic = ((host.access ^ handler.access) & Opcodes.ACC_STATIC) == 0;
        if (!sameStatic && (host.access & Opcodes.ACC_STATIC) != 0) return false;
        if (injector.desc.equals(MIXIN + "injection/Inject;")) return sameStatic && callbackMatches(handler, host);
        if (injector.desc.equals(MIXIN + "injection/ModifyVariable;")) return sameStatic; // ArgumentSelectors checks (T)T
        Type[] params = Type.getArgumentTypes(handler.desc);
        Type result = Type.getReturnType(handler.desc);
        // MixinExtras strips trailing @Local and other sugar before checking the underlying injector.
        int arity = params.length;
        while (arity > 0 && hasSugar(handler, arity - 1)) arity--;
        for (int i = 0; i < arity; i++) if (hasSugar(handler, i)) return false;
        Type[] enclosing = Type.getArgumentTypes(host.desc);
        Type hostResult = Type.getReturnType(host.desc);
        if (injector.desc.endsWith("/WrapMethod;")) {
            return sameStatic && result.equals(hostResult) && arity == enclosing.length + 1
                    && params[arity - 1].equals(Type.getType(OPERATION_PACKAGE + "Operation;"))
                    && Arrays.equals(enclosing, Arrays.copyOf(params, arity - 1));
        }
        if (injector.desc.endsWith("/ModifyReturnValue;") || injector.desc.endsWith("/ModifyExpressionValue;")) {
            Type produced;
            if (injector.desc.endsWith("/ModifyReturnValue;")) {
                if (insn.getOpcode() != hostResult.getOpcode(Opcodes.IRETURN)) return false;
                produced = hostResult;
            } else {
                produced = switch (insn) {
                    case MethodInsnNode call -> Type.getReturnType(call.desc);
                    case FieldInsnNode field when field.getOpcode() == Opcodes.GETSTATIC || field.getOpcode() == Opcodes.GETFIELD
                            -> Type.getType(field.desc);
                    case TypeInsnNode type when type.getOpcode() == Opcodes.NEW -> Type.getObjectType(type.desc);
                    default -> "CONSTANT".equals(value((AnnotationNode) list(value(injector, "at")).getFirst(), "value"))
                            ? Type.INT_TYPE : Type.VOID_TYPE;
                };
            }
            return arity >= 1 && produced.getSort() != Type.VOID && produced.equals(result) && params[0].equals(result)
                    && capturedPrefix(params, 1, arity, enclosing);
        }
        if (!(insn instanceof MethodInsnNode call)) return false;
        Type[] args = Type.getArgumentTypes(call.desc);
        if (injector.desc.equals(MIXIN + "injection/ModifyArgs;")) {
            return args.length > 0 && result.equals(Type.VOID_TYPE) && arity >= 1
                    && params[0].equals(Type.getType(MIXIN + "injection/invoke/arg/Args;"))
                    && (arity == 1 || arity == 1 + enclosing.length && capturedPrefix(params, 1, arity, enclosing));
        }
        if (injector.desc.equals(MODIFY_ARG)) {
            int index = value(injector, "index") instanceof Integer n ? n : -1;
            if (index == -1) {
                // The type alone must select exactly one argument if no index was supplied.
                for (int i = 0; i < args.length; i++) if (args[i].equals(result)) {
                    if (index != -1) return false;
                    index = i;
                }
            }
            if (index < 0 || index >= args.length || !args[index].equals(result)) return false;
            return arity == 1 ? params[0].equals(result) : Arrays.equals(args, Arrays.copyOf(params, arity));
        }
        boolean condition = injector.desc.endsWith("/WrapWithCondition;");
        boolean wrap = injector.desc.equals(WRAP_OPERATION);
        if (!condition && !wrap && !injector.desc.equals(MIXIN + "injection/Redirect;")) return false;
        Type calledResult = Type.getReturnType(call.desc);
        if (condition ? !calledResult.equals(Type.VOID_TYPE) || !result.equals(Type.BOOLEAN_TYPE)
                : !result.equals(calledResult)) return false;
        List<Type> expected = new ArrayList<>();
        if (call.getOpcode() != Opcodes.INVOKESTATIC) expected.add(Type.getObjectType(call.owner));
        Collections.addAll(expected, args);
        if (wrap) expected.add(Type.getType(OPERATION_PACKAGE + "Operation;"));
        // Any additional arguments capture the beginning of the enclosing method's argument list.
        if (arity < expected.size()) return false;
        Collections.addAll(expected, Type.getArgumentTypes(host.desc));
        if (arity > expected.size()) return false;
        for (int i = 0; i < arity; i++) {
            if (params[i].equals(expected.get(i))) continue;
            // ChatHud's inaccessible Backend is deliberately received as @Coerce Object.
            if (i == 0 && call.getOpcode() != Opcodes.INVOKESTATIC && params[i].equals(Type.getType(Object.class))
                    && hasParameterAnnotation(handler, i, MIXIN + "injection/Coerce;")) continue;
            return false;
        }
        return true;
    }

    private static boolean capturedPrefix(Type[] params, int first, int end, Type[] enclosing) {
        return end - first <= enclosing.length && Arrays.equals(params, first, end, enclosing, 0, end - first);
    }

    static List<MethodNode> declared(ClassNode type, String selector) {
        int descriptor = selector.indexOf('(');
        String name = descriptor < 0 ? selector : selector.substring(0, descriptor);
        int owner = name.lastIndexOf(';');
        if (owner >= 0) {
            if (!name.substring(0, owner).equals("L" + type.name)) return List.of();
            name = name.substring(owner + 1);
        }
        String desc = descriptor < 0 ? null : selector.substring(descriptor);
        String wanted = name;
        return type.methods.stream().filter(method -> method.name.equals(wanted)
                && (desc == null || method.desc.equals(desc))).toList();
    }

    private static List<MethodNode> methods(ClassNode type, String selector) throws Exception {
        List<MethodNode> found = declared(type, selector);
        if (found.isEmpty() && !selector.startsWith("<init>") && type.superName != null) {
            ClassNode parent = read(type.superName);
            if (parent != null) return methods(parent, selector);
        }
        return found;
    }

    private static boolean hasField(ClassNode type, String name, String desc) throws Exception {
        if (type.fields.stream().anyMatch(field -> field.name.equals(name) && field.desc.equals(desc))) return true;
        ClassNode parent = type.superName == null ? null : read(type.superName);
        return parent != null && hasField(parent, name, desc);
    }

    private static boolean hasFieldUnchecked(ClassNode type, String name, String desc) {
        try { return hasField(type, name, desc); } catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private static List<MethodNode> methodsUnchecked(ClassNode type, String selector) {
        try { return methods(type, selector); } catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private static List<String> aliases(AnnotationNode annotation) { return list(value(annotation, "aliases")).stream().map(Object::toString).toList(); }

    private static String inferredName(String name, String... prefixes) {
        for (String prefix : prefixes) if (name.startsWith(prefix) && name.length() > prefix.length()) {
            String tail = name.substring(prefix.length());
            return Character.toLowerCase(tail.charAt(0)) + tail.substring(1);
        }
        return name;
    }

    private static ClassNode read(String name) throws Exception {
        if (CLASSES.containsKey(name)) return CLASSES.get(name);
        try (InputStream input = MixinTargetChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) { CLASSES.put(name, null); return null; }
            ClassNode node = new ClassNode();
            int flags = ClassReader.SKIP_FRAMES | (name.startsWith("net/minecraft/") ? 0 : ClassReader.SKIP_DEBUG);
            new ClassReader(input).accept(new ClassRemapper(node, MAPPINGS), flags);
            CLASSES.put(name, node);
            return node;
        }
    }

    static Object value(AnnotationNode annotation, String key) {
        if (annotation.values != null) for (int i = 0; i < annotation.values.size(); i += 2) if (annotation.values.get(i).equals(key)) return annotation.values.get(i + 1);
        return null;
    }

    static List<?> list(Object value) { return value == null ? List.of() : value instanceof List<?> values ? values : List.of(value); }
    private static List<AnnotationNode> annotations(MethodNode method) {
        List<AnnotationNode> result = new ArrayList<>();
        if (method.visibleAnnotations != null) result.addAll(method.visibleAnnotations);
        if (method.invisibleAnnotations != null) result.addAll(method.invisibleAnnotations);
        return result;
    }

    private static AnnotationNode annotation(List<AnnotationNode> visible, List<AnnotationNode> invisible, String desc) {
        for (List<AnnotationNode> list : Arrays.asList(visible, invisible)) if (list != null) for (AnnotationNode annotation : list) if (annotation.desc.equals(desc)) return annotation;
        return null;
    }

    private static void check(boolean condition, String name, String message) { checked++; if (!condition) ERRORS.add(name + ": " + message); }
}
