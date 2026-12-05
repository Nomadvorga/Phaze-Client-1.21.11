package vorga.phazeclient.implement.menu;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Runs the production constructor classification and tick gate without starting Minecraft or GL. */
public final class LoadingOverlayChecks {
    private static final String MIXIN = "vorga/phazeclient/mixins/SplashOverlayMixin";
    private static final String LOADING = "vorga/phazeclient/implement/menu/loading/";
    private static final String PRELOADER = LOADING + "StartupPreloader";
    private static final String RELOAD = "net/minecraft/resource/ResourceReload";
    private static final String CALLBACK = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    private static int checks;

    public static void main(String[] args) throws Exception {
        startupOwnershipAndTick();
        barWidths();
        renderContracts();
        System.out.println("Loading overlay headless checks passed: " + checks);
    }

    private static void startupOwnershipAndTick() throws Exception {
        ClassNode overlay = readClass(MIXIN);
        overlay.access = Opcodes.ACC_PUBLIC;
        overlay.visibleAnnotations = overlay.invisibleAnnotations = null;
        overlay.fields.removeIf(field -> !Set.of("phaze$startupOverlay", "reloadCompleteTime", "reload").contains(field.name));
        for (var field : overlay.fields) {
            field.access = Opcodes.ACC_PUBLIC;
            field.desc = remap(field.desc);
            field.visibleAnnotations = field.invisibleAnnotations = null;
        }
        overlay.methods.removeIf(method -> !Set.of("phaze$captureInitialLoad", "phaze$waitForPreparation").contains(method.name));
        for (MethodNode method : overlay.methods) {
            method.access = Opcodes.ACC_PUBLIC;
            method.desc = remap(method.desc);
            method.signature = null;
            method.visibleAnnotations = method.invisibleAnnotations = null;
            method.visibleParameterAnnotations = method.invisibleParameterAnnotations = null;
            method.localVariables = null;
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field) field.desc = remap(field.desc);
                if (instruction instanceof MethodInsnNode call) {
                    call.desc = remap(call.desc);
                    if (call.owner.equals(RELOAD)) {
                        call.owner = internal(ReloadStub.class);
                        call.setOpcode(Opcodes.INVOKEVIRTUAL);
                        call.itf = false;
                    } else if (call.owner.equals(PRELOADER)) call.owner = internal(PreloaderStub.class);
                    else if (call.owner.equals(CALLBACK)) call.owner = internal(CallbackStub.class);
                }
            }
        }
        overlay.methods.add(constructor());
        Class<?> type = new OfflineClasses().define(overlay);
        Method capture = type.getMethod("phaze$captureInitialLoad", Object.class, ReloadStub.class,
                Consumer.class, boolean.class, CallbackStub.class);
        Method tick = type.getMethod("phaze$waitForPreparation", CallbackStub.class);
        for (boolean prepared : new boolean[]{false, true}) {
            for (boolean reloading : new boolean[]{false, true}) {
                PreloaderStub.complete = prepared;
                Object instance = type.getConstructor().newInstance();
                ReloadStub reload = new ReloadStub();
                capture.invoke(instance, null, reload, null, reloading, new CallbackStub());
                boolean startup = !prepared && !reloading;
                check(get(type, instance, "phaze$startupOverlay").equals(startup),
                        "constructor flag and existing completion determine startup ownership");
                set(type, instance, "reload", reload);
                set(type, instance, "reloadCompleteTime", -1L);
                PreloaderStub.complete = false;
                reload.complete = true;
                check(cancelled(tick, instance) == startup,
                        "only the original startup overlay blocks a successful vanilla completion");
                reload.complete = false;
                check(!cancelled(tick, instance), "incomplete resources retain vanilla's tick lifecycle");
                reload.complete = true;
                for (Throwable failure : List.of(new IllegalStateException("fixture"), new AssertionError("fixture"))) {
                    reload.failure = failure;
                    check(!cancelled(tick, instance), "resource failures reach vanilla recovery even before prewarm");
                }
                reload.failure = null;
                PreloaderStub.complete = true;
                check(!cancelled(tick, instance), "finished prewarm releases vanilla's completion callback");
                PreloaderStub.complete = false;
                set(type, instance, "reloadCompleteTime", 123L);
                check(!cancelled(tick, instance), "already completed overlays never block vanilla tick");
            }
        }
    }

    private static boolean cancelled(Method tick, Object overlay) throws Exception {
        CallbackStub callback = new CallbackStub();
        tick.invoke(overlay, callback);
        return callback.cancelled;
    }

    private static void barWidths() throws Exception {
        ClassNode renderer = readClass(LOADING + "BootstrapLoadingRenderer");
        renderer.fields.clear();
        renderer.methods.removeIf(method -> !Set.of("barWidth", "reloadBarWidth").contains(method.name));
        Class<?> type = new OfflineClasses().define(renderer);
        for (int width : new int[]{1, 4, 16, 24, 48, 96, 128, 320, 854, 1920, 3840}) {
            float startup = (float) type.getMethod("barWidth", int.class).invoke(null, width);
            float reload = (float) type.getMethod("reloadBarWidth", int.class).invoke(null, width);
            check(startup > 0 && reload >= startup && reload <= width, "both bars fit the framebuffer at " + width);
            if (2 * startup <= width - 24) {
                check(reload == 2 * startup, "reload bar is exactly twice the startup width at " + width);
            }
        }
    }

    private static void renderContracts() throws Exception {
        ClassNode overlay = readClass(MIXIN);
        MethodNode capture = method(overlay, "phaze$captureInitialLoad");
        boolean readsVanillaFlag = false;
        for (AbstractInsnNode instruction : capture.instructions) {
            if (instruction instanceof FieldInsnNode field && field.name.equals("reloading")) readsVanillaFlag = true;
        }
        check(!readsVanillaFlag, "startup ownership never reads a mod-mutated vanilla reloading field");
        check(!calls(method(overlay, "phaze$waitForPreparation"),
                        "vorga/phazeclient/implement/menu/MenuUiSettings", "isCustomLoadingScreenEnabled"),
                "startup completion waits for preparation with custom loading enabled or disabled");
        MethodNode render = method(overlay, "phaze$renderLoadingScreen");
        check(!calls(render, "java/util/function/Consumer", "accept"), "render never invokes vanilla's completion callback");
        check(calls(render, "vorga/phazeclient/api/system/shape/batched/GuiBatch", "flush"),
                "1.21.11 queued GUI work is flushed before bootstrap GL rendering");
        MethodNode framebuffer = method(overlay, "phaze$renderIntoMainFramebuffer");
        check(calls(framebuffer, "net/minecraft/client/texture/GlTexture", "getOrCreateFramebuffer")
                        && calls(framebuffer, "com/mojang/blaze3d/opengl/GlStateManager", "_glBindFramebuffer")
                        && !framebuffer.tryCatchBlocks.isEmpty(),
                "1.21.11 main framebuffer binding has exception-safe restoration");
        MethodNode draw = method(overlay, "phaze$drawLoadingScreen");
        check(calls(draw, LOADING + "BootstrapLoadingRenderer", "render")
                        && calls(draw, LOADING + "BootstrapLoadingRenderer", "renderReload"),
                "startup and ordinary reload use their distinct renderer entrypoints");
        ClassNode preloader = readClass(PRELOADER);
        check(preloader.methods.stream().noneMatch(method -> method.name.equals("invalidate")),
                "process-wide startup preparation cannot be reset by a resource reload");
        ClassNode client = readClass("vorga/phazeclient/core/client/ClientMain$1");
        check(client.methods.stream().noneMatch(method -> calls(method, PRELOADER, "invalidate")),
                "resource listener does not reset startup preparation");
    }

    public static final class PreloaderStub {
        public static boolean complete;
        public static boolean isComplete() { return complete; }
    }

    public static final class ReloadStub {
        public boolean complete;
        public Throwable failure;
        public boolean isComplete() { return complete; }
        public void throwException() {
            if (failure instanceof RuntimeException error) throw error;
            if (failure instanceof Error error) throw error;
        }
    }

    public static final class CallbackStub {
        public boolean cancelled;
        public void cancel() { cancelled = true; }
    }

    private static String internal(Class<?> type) { return type.getName().replace('.', '/'); }

    private static String remap(String descriptor) {
        return descriptor.replace("net/minecraft/client/MinecraftClient", "java/lang/Object")
                .replace(RELOAD, internal(ReloadStub.class)).replace(CALLBACK, internal(CallbackStub.class));
    }

    private static MethodNode constructor() {
        MethodNode result = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        result.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        result.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        result.instructions.add(new InsnNode(Opcodes.RETURN));
        return result;
    }

    private static Object get(Class<?> type, Object instance, String name) throws Exception {
        return type.getField(name).get(instance);
    }

    private static void set(Class<?> type, Object instance, String name, Object value) throws Exception {
        type.getField(name).set(instance, value);
    }

    private static MethodNode method(ClassNode type, String name) {
        return type.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static boolean calls(MethodNode method, String owner, String name) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) return true;
        }
        return false;
    }

    private static ClassNode readClass(String name) throws Exception {
        try (InputStream stream = LoadingOverlayChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (stream == null) throw new AssertionError("Missing class: " + name);
            ClassNode result = new ClassNode();
            new ClassReader(stream).accept(result, ClassReader.SKIP_FRAMES);
            return result;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static final class OfflineClasses extends ClassLoader {
        OfflineClasses() { super(LoadingOverlayChecks.class.getClassLoader()); }
        Class<?> define(ClassNode node) {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            byte[] bytes = writer.toByteArray();
            return defineClass(node.name.replace('/', '.'), bytes, 0, bytes.length);
        }
    }
}
