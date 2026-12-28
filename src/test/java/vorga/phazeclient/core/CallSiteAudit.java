package vorga.phazeclient.core;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;
import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.Set;

/** Checks individual API calls that a class dependency graph cannot distinguish. */
final class CallSiteAudit {
    private static final String LANG = "vorga/phazeclient/base/util/Lang";
    private static final String CONFIG = "vorga/phazeclient/implement/config/ConfigManager";
    private static final String MENU = "vorga/phazeclient/implement/menu/";
    private static final String STRING = "(Ljava/lang/String;)Ljava/lang/String;";
    private static final String FUTURE = "Ljava/util/concurrent/CompletableFuture;";
    // Newly added methods and overloads must be reviewed before being called on the UI thread.
    private static final Set<String> UI_PROFILE_API = Set.of(
            "getInstance()L" + CONFIG + ";", "catalog()Lvorga/phazeclient/implement/config/ProfileCatalog$Snapshot;",
            "getCurrentConfigName()Ljava/lang/String;", "getFailedProfile()Ljava/lang/String;",
            "getUnsupportedProfile()Ljava/lang/String;", "getRecoveryProfile()Ljava/lang/String;",
            "isConfigNameCached(Ljava/lang/String;)Z", "isProfileBusy()Z", "markDirty()V", "requestAutoSave()V",
            "createNewConfigAsync()" + FUTURE, "deleteConfigAsync(Ljava/lang/String;)" + FUTURE,
            "loadConfigAsync(Ljava/lang/String;)" + FUTURE, "exportConfigToStringAsync(Ljava/lang/String;)" + FUTURE,
            "importFromStringAsync(Ljava/lang/String;Ljava/lang/String;)" + FUTURE,
            "renameConfigAsync(Ljava/lang/String;Ljava/lang/String;)" + FUTURE);
    private static final Set<String> FUTURE_TYPES = Set.of("java/util/concurrent/Future",
            "java/util/concurrent/CompletableFuture", "java/util/concurrent/FutureTask");
    private int literals;
    private int menuCalls;

    void visit(ClassReader reader) {
        var node = new ClassNode();
        reader.accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        for (var method : node.methods) inspect(node.name, method);
    }

    private void inspect(String owner, MethodNode method) {
        boolean ui = owner.startsWith(MENU) || owner.startsWith("vorga/phazeclient/implement/hud/");
        boolean checkLabels = false;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) {
                requireLocale(owner, method, call.owner, call.name, call.desc);
                if (ui) uiCall(owner, method, call.owner, call.name, call.desc);
                if (isTranslation(call)) checkLabels = true;
            } else if (instruction instanceof InvokeDynamicInsnNode dynamic) {
                inspectConstant(owner, method, ui, dynamic.bsm);
                for (Object argument : dynamic.bsmArgs) inspectConstant(owner, method, ui, argument);
            } else if (instruction instanceof LdcInsnNode constant) {
                inspectConstant(owner, method, ui, constant.cst);
            }
        }
        if (!checkLabels) return;
        try {
            // Collect all possible constants at a join, including both sides of a conditional expression.
            var frames = new Analyzer<>(new LiteralSources()).analyze(owner, method);
            for (int i = 0; i < frames.length; i++) {
                if (frames[i] == null || !(method.instructions.get(i) instanceof MethodInsnNode call)
                        || !isTranslation(call)) continue;
                var sources = frames[i].getStack(frames[i].getStackSize() - 1).insns;
                for (var source : sources) {
                    if (!(source instanceof LdcInsnNode value) || !(value.cst instanceof String text)) continue;
                    if (!call.name.equals("t") || !LocalizationManager.getInstance().hasKey(text)) {
                        throw new AssertionError(owner + "." + method.name + " must use a registered localization key: Lang."
                                + call.name + "(" + text + ")");
                    }
                    literals++;
                }
            }
        } catch (AnalyzerException error) {
            throw new AssertionError(owner + "." + method.name + method.desc, error);
        }
    }

    // The standard SourceInterpreter replaces a literal with the ALOAD/ASTORE instruction.
    // Preserve its producer through local aliases and casts while retaining ASM's merge at control-flow joins.
    private static final class LiteralSources extends SourceInterpreter {
        LiteralSources() { super(Opcodes.ASM9); }
        @Override public SourceValue copyOperation(AbstractInsnNode instruction, SourceValue source) {
            return source;
        }
        @Override public SourceValue unaryOperation(AbstractInsnNode instruction, SourceValue source) {
            return instruction.getOpcode() == Opcodes.CHECKCAST ? source : super.unaryOperation(instruction, source);
        }
    }

    private void inspectConstant(String caller, MethodNode method, boolean ui, Object value) {
        if (value instanceof Handle handle && handle.getTag() >= Opcodes.H_INVOKEVIRTUAL) {
            requireLocale(caller, method, handle.getOwner(), handle.getName(), handle.getDesc());
            if (ui) uiCall(caller, method, handle.getOwner(), handle.getName(), handle.getDesc());
        } else if (value instanceof ConstantDynamic dynamic) {
            inspectConstant(caller, method, ui, dynamic.getBootstrapMethod());
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                inspectConstant(caller, method, ui, dynamic.getBootstrapMethodArgument(i));
            }
        }
    }

    private static void requireLocale(String caller, MethodNode method, String owner, String name, String desc) {
        if (owner.equals("java/lang/String") && desc.equals("()Ljava/lang/String;")
                && (name.equals("toLowerCase") || name.equals("toUpperCase"))) {
            throw new AssertionError(caller + "." + method.name + " must specify a Locale for String." + name);
        }
    }

    private static boolean isTranslation(MethodInsnNode call) {
        return call.owner.equals(LANG) && call.desc.equals(STRING) && (call.name.equals("t") || call.name.equals("translate"));
    }

    private void uiCall(String caller, MethodNode method, String owner, String name, String desc) {
        if (FUTURE_TYPES.contains(owner) && (name.equals("join") || name.equals("get"))) {
            throw new AssertionError(caller + "." + method.name + " blocks on " + owner + "." + name + desc);
        }
        if (!owner.equals(CONFIG)) return;
        if (!UI_PROFILE_API.contains(name + desc)) {
            throw new AssertionError(caller + "." + method.name + " calls unapproved ConfigManager." + name + desc);
        }
        menuCalls++;
    }

    void finish() {
        if (literals == 0 || menuCalls == 0) throw new AssertionError("Missing call site coverage");
        System.out.println("Checked " + literals + " localization literals and " + menuCalls + " menu/HUD profile calls");
    }

    static void verifyFixtures() {
        var fixture = new CallSiteAudit();
        for (String name : Set.of("translate", "t")) {
            var method = new MethodNode(Opcodes.ACC_STATIC, "title", "()Ljava/lang/String;", null, null);
            method.visitLdcInsn(name.equals("translate") ? "General" : "fixture.missing_key");
            method.visitMethodInsn(Opcodes.INVOKESTATIC, LANG, name, STRING, false);
            method.visitInsn(Opcodes.ARETURN);
            method.visitMaxs(1, 0);
            fixture.reject(method, "Lang." + name);
        }
        var factory = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                        + "Ljava/lang/invoke/CallSite;", false);
        var method = new MethodNode(Opcodes.ACC_STATIC, "click", "(L" + CONFIG + ";)Ljava/lang/Runnable;", null, null);
        var callback = new Handle(Opcodes.H_INVOKEVIRTUAL, CONFIG, "flushNow", "()V", false);
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitInvokeDynamicInsn("run", method.desc, factory, Type.getMethodType("()V"), callback, Type.getMethodType("()V"));
        method.visitInsn(Opcodes.ARETURN);
        fixture.reject(method, "ConfigManager.flushNow");
        var nested = new MethodNode(Opcodes.ACC_STATIC, "nested", "()V", null, null);
        var bootstrap = new Handle(Opcodes.H_INVOKESTATIC, "Fixture", "resolve", "()Ljava/lang/Object;", false);
        nested.visitLdcInsn(new ConstantDynamic("hidden", "Ljava/lang/Object;", bootstrap,
                new Handle(Opcodes.H_INVOKEVIRTUAL, CONFIG, "close", "()V", false)));
        fixture.reject(nested, "ConfigManager.close");
        var overload = new MethodNode(Opcodes.ACC_STATIC, "overload", "()V", null, null);
        overload.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CONFIG, "catalog", "(I)V", false);
        fixture.reject(overload, "ConfigManager.catalog");
        var wait = new MethodNode(Opcodes.ACC_STATIC, "await", "()V", null, null);
        wait.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/concurrent/CompletableFuture", "join", "()Ljava/lang/Object;", false);
        fixture.reject(wait, "CompletableFuture.join");
        var alias = new MethodNode(Opcodes.ACC_STATIC, "label", STRING, null, null);
        var join = new LabelNode();
        alias.visitVarInsn(Opcodes.ALOAD, 0);
        alias.visitJumpInsn(Opcodes.IFNONNULL, join.getLabel());
        alias.visitLdcInsn("fixture.missing_after_join");
        alias.visitVarInsn(Opcodes.ASTORE, 0);
        alias.visitLabel(join.getLabel());
        alias.visitVarInsn(Opcodes.ALOAD, 0);
        alias.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/String");
        alias.visitMethodInsn(Opcodes.INVOKESTATIC, LANG, "t", STRING, false);
        alias.visitInsn(Opcodes.ARETURN);
        alias.visitMaxs(1, 1);
        fixture.reject(alias, "fixture.missing_after_join");
        var upper = new MethodNode(Opcodes.ACC_STATIC, "key", STRING, null, null);
        upper.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "toUpperCase", "()Ljava/lang/String;", false);
        fixture.reject(upper, "String.toUpperCase");
        var lower = new MethodNode(Opcodes.ACC_STATIC, "category", "()V", null, null);
        var converter = new Handle(Opcodes.H_INVOKEVIRTUAL, "java/lang/String", "toLowerCase", "()Ljava/lang/String;", false);
        lower.visitInvokeDynamicInsn("apply", "()Ljava/util/function/Function;", factory,
                Type.getMethodType("(Ljava/lang/Object;)Ljava/lang/Object;"), converter, Type.getMethodType(STRING));
        fixture.reject(lower, "String.toLowerCase");
    }

    private void reject(MethodNode method, String expected) {
        try {
            inspect(MENU + "Example", method);
        } catch (AssertionError error) {
            if (error.getMessage().contains(expected)) return;
            throw error;
        }
        throw new AssertionError("Missed invalid call to " + expected);
    }
}
