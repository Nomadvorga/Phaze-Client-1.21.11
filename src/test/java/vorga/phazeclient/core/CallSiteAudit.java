package vorga.phazeclient.core;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import vorga.phazeclient.api.system.localization.LocalizationManager;

import java.util.Set;

/** Checks individual API calls that a class dependency graph cannot distinguish. */
final class CallSiteAudit {
    private static final String LANG = "vorga/phazeclient/base/util/Lang";
    private static final String CONFIG = "vorga/phazeclient/implement/config/ConfigManager";
    private static final String MENU = "vorga/phazeclient/implement/menu/";
    private static final String STRING = "(Ljava/lang/String;)Ljava/lang/String;";
    private static final Set<String> BLOCKING = Set.of("open", "setCurrentConfigName", "save", "saveConfig",
            "exportCurrentToString", "exportConfigToString", "importFromString", "saveCurrentConfig",
            "saveOnShutdown", "finishPendingOnExit", "flushNow", "loadConfig", "loadCurrentConfig", "getConfigList",
            "configExists", "metadata", "isImportedConfig", "deleteConfig", "renameConfig", "createNewConfig");
    private int literals;
    private int menuCalls;

    void visit(ClassReader reader) {
        var node = new ClassNode();
        reader.accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        for (var method : node.methods) inspect(node.name, method);
    }

    private void inspect(String owner, MethodNode method) {
        boolean menu = owner.startsWith(MENU);
        boolean checkLabels = false;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) {
                requireLocale(owner, method, call.owner, call.name, call.desc);
                if (menu) configCall(owner, method, call.owner, call.name);
                if (isTranslation(call)) checkLabels = true;
            } else if (instruction instanceof InvokeDynamicInsnNode dynamic) {
                for (Object argument : dynamic.bsmArgs) {
                    if (argument instanceof Handle handle) {
                        requireLocale(owner, method, handle.getOwner(), handle.getName(), handle.getDesc());
                        if (menu) configCall(owner, method, handle.getOwner(), handle.getName());
                    }
                }
            }
        }
        if (!checkLabels) return;
        try {
            // Collect all possible constants at a join, including both sides of a conditional expression.
            var frames = new Analyzer<>(new SourceInterpreter()).analyze(owner, method);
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

    private static void requireLocale(String caller, MethodNode method, String owner, String name, String desc) {
        if (owner.equals("java/lang/String") && desc.equals("()Ljava/lang/String;")
                && (name.equals("toLowerCase") || name.equals("toUpperCase"))) {
            throw new AssertionError(caller + "." + method.name + " must specify a Locale for String." + name);
        }
    }

    private static boolean isTranslation(MethodInsnNode call) {
        return call.owner.equals(LANG) && call.desc.equals(STRING) && (call.name.equals("t") || call.name.equals("translate"));
    }

    private void configCall(String caller, MethodNode method, String owner, String name) {
        if (!owner.equals(CONFIG)) return;
        if (BLOCKING.contains(name)) {
            throw new AssertionError(caller + "." + method.name + " calls blocking ConfigManager." + name);
        }
        menuCalls++;
    }

    void finish() {
        if (literals == 0 || menuCalls == 0) throw new AssertionError("Missing call site coverage");
        System.out.println("Checked " + literals + " localization literals and " + menuCalls + " menu profile calls");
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
        var method = new MethodNode(Opcodes.ACC_STATIC, "click", "()V", null, null);
        var callback = new Handle(Opcodes.H_INVOKEVIRTUAL, CONFIG, "flushNow", "()V", false);
        method.visitInvokeDynamicInsn("run", "()Ljava/lang/Runnable;", callback, callback);
        fixture.reject(method, "ConfigManager.flushNow");
        var upper = new MethodNode(Opcodes.ACC_STATIC, "key", STRING, null, null);
        upper.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "toUpperCase", "()Ljava/lang/String;", false);
        fixture.reject(upper, "String.toUpperCase");
        var lower = new MethodNode(Opcodes.ACC_STATIC, "category", "()V", null, null);
        var converter = new Handle(Opcodes.H_INVOKEVIRTUAL, "java/lang/String", "toLowerCase", "()Ljava/lang/String;", false);
        lower.visitInvokeDynamicInsn("apply", "()Ljava/util/function/Function;", converter, converter);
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
