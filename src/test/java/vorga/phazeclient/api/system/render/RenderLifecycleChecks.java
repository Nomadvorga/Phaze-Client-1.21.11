package vorga.phazeclient.api.system.render;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;

public final class RenderLifecycleChecks {
    private static final String ROOT = "vorga/phazeclient/";
    private static int checks;

    public static void main(String[] args) throws Exception {
        ClassNode snapshots = read(ROOT + "api/system/snapshot/CardSnapshotCache");
        MethodNode begin = method(snapshots, "beginCapture", "(Lvorga/phazeclient/api/system/snapshot/CardSnapshotCache$Snapshot;FF)V");
        check(calls(begin, "endCapture", "(Z)V"), "begin failure rolls capture back");
        check(begin.tryCatchBlocks.stream().anyMatch(t -> "java/lang/Error".equals(t.type)), "begin rolls back Errors as well as exceptions");
        MethodNode end = method(snapshots, "endCapture", "(Z)V");
        check(end.tryCatchBlocks.stream().anyMatch(t -> t.type == null), "end capture has unconditional finally restoration");
        check(calls(end, "close", "(Z)V"), "snapshots close the shared capture with an explicit publication result");
        check(calls(end, "close", "()V"), "snapshots restore their GUI target-size scope");
        ClassNode passState = read(ROOT + "api/system/hud/HudPassState");
        MethodNode stateClose = method(passState, "close", "()V");
        for (String call : new String[]{"setRenderTargetFbHeight", "setProjectionMatrix", "enableScissorForRenderTypeDraws", "disableScissorForRenderTypeDraws", "getModelViewStack", "setShaderFog", "setShaderLights"}) {
            check(calls(stateClose, call, null), "capture restoration includes " + call);
        }
        for (String field : new String[]{"outputColorTextureOverride", "outputDepthTextureOverride"}) {
            check(writes(stateClose, "com/mojang/blaze3d/systems/RenderSystem", field), "capture restores the caller's " + field);
        }
        check(passState.methods.stream().noneMatch(m -> calls(m, "getFramebuffer", null)), "pass restoration never guesses the main framebuffer");
        ClassNode capture = read(ROOT + "api/system/hud/HudCapture");
        MethodNode captureClose = method(capture, "close", "(Z)V");
        check(captureClose.tryCatchBlocks.stream().anyMatch(t -> t.type == null), "failed capture flush still restores its parent");
        check(calls(captureClose, "discard", "()V"), "failed or aborted captures discard pending geometry");
        check(calls(captureClose, "addSuppressed", null), "capture cleanup does not hide the original rendering failure");
        check(calls(method(snapshots, "clearAll", "()V"), "endCapture", "(Z)V"), "cache disposal aborts active capture first");
        check(calls(method(snapshots, "clearAll", "()V"), "abortThrough", null), "snapshot disposal unwinds nested captures before deleting attachments");
        check(calls(method(snapshots, "copyRegionFromFramebuffer", "(Lvorga/phazeclient/api/system/snapshot/CardSnapshotCache$Snapshot;Lnet/minecraft/client/gl/Framebuffer;IIII)V"), "copyTextureToTexture", null), "snapshot copies use the 1.21.11 command encoder, not ambient GL bindings");
        MethodNode gpuDraw = read(ROOT + "api/system/draw/GpuDraw").methods.stream().filter(m -> m.name.equals("drawInternal")).findFirst().orElseThrow();
        check(gpuDraw.tryCatchBlocks.stream().anyMatch(t -> "java/lang/Throwable".equals(t.type)) && calls(gpuDraw, "close", "()V"), "GPU render passes are closed on success and failure");
        check(calls(gpuDraw, "getSortedBuffer", null) && calls(gpuDraw, "uploadImmediateIndexBuffer", null), "GPU draws upload sorted translucent indices");

        ClassNode overlays = read(ROOT + "api/system/render/WorldOverlayRenderer");
        MethodNode clear = method(overlays, "clear", "()V");
        check(calls(clear, "close", "()V"), "world cache closes native allocators");
        check(clear.tryCatchBlocks.stream().anyMatch(t -> t.type == null), "world allocator release is exception safe");

        ClassNode client = read(ROOT + "core/client/ClientMain");
        check(client.methods.stream().noneMatch(m -> calls(m, "saveCurrentConfig", null)), "client resource lifecycle does not duplicate config saves");
        ClassNode resources = read(ROOT + "core/client/ClientRenderResources");
        String clientArg = "(Lnet/minecraft/client/MinecraftClient;)V";
        ClassNode main = read(ROOT + "core/Main");
        String mainArg = "(L" + main.name + ";)V";
        var entry = targets(client, method(client, "onInitializeClient", "()V"));
        var initialized = targets(client, method(client, "initialize", mainArg));
        check(entry.contains(main.name + ".initializeClient") && entry.contains(client.name + ".initialize")
                        && initialized.contains(main.name + ".registerClientCleanup") && initialized.contains(client.name + ".closeResources"),
                "client initialization gives the owner its cleanup before starting client services");
        var clientStart = targets(main, method(main, "initializeClient", "(Ljava/lang/Runnable;)V"));
        var stop = targets(main, method(main, "saveAndStop", "(Ljava/lang/Runnable;)V"));
        check(clientStart.contains(ROOT + "core/ClientLifetime.startClient")
                        && clientStart.contains(ROOT + "core/ClientLifetime.onClose")
                        && stop.contains(ROOT + "core/ShutdownSteps.stop"),
                "client disposal shares the core rollback and once-only profile barrier");
        var stopping = targets(client, method(client, "closeResources", "(L" + ROOT + "api/feature/module/ModuleProvider;)V"));
        check(stopping.contains(resources.name + ".close") && stopping.contains(ROOT + "core/ShutdownSteps.run")
                        && stopping.contains(ROOT + "implement/update/UpdateService.stop")
                        && stopping.contains(ROOT + "implement/features/modules/packs/PackPreviewRenderer.shutdown"),
                "client shutdown closes graphics, preview workers and update service independently");
        check(initialized.contains(resources.name + ".disconnect"),
                "world resources are released on disconnect even if no further world frame is drawn");
        for (var mapping : java.util.Map.of("disconnect", "DISCONNECT", "clear", "RELOAD", "close", "STOP").entrySet()) {
            MethodNode callback = method(resources, mapping.getKey(), clientArg);
            check(calls(callback, "schedule", null) && java.util.Arrays.stream(callback.instructions.toArray())
                    .anyMatch(i -> i instanceof FieldInsnNode field && field.owner.equals(resources.name + "$Event")
                            && field.name.equals(mapping.getValue())), mapping.getKey() + " schedules " + mapping.getValue());
        }
        var schedule = targets(resources, method(resources, "schedule",
                "(Lnet/minecraft/client/MinecraftClient;L" + resources.name + "$Event;)V"));
        check(schedule.contains("net/minecraft/client/MinecraftClient.execute") && schedule.contains(resources.name + ".release"),
                "GPU lifecycle is scheduled on client thread");
        var clearing = targets(resources, method(resources, "<clinit>", "()V"));
        check(clearing.contains(ROOT + "base/util/SkinAvatarService.release"), "resource resets retire the chat atlas");
        check(clearing.contains(ROOT + "implement/features/modules/hud/MinimapHud.releaseResources"), "resource resets drop map caches");
        check(clearing.contains(ROOT + "implement/cosmetics/CosmeticsRenderer.releaseRenderBuffers"), "one owner closes cosmetic meshes");
        check(clearing.contains(ROOT + "implement/features/modules/hud/MinimapHud.deactivate")
                && clearing.contains(ROOT + "implement/cosmetics/CosmeticsRenderer.releaseWorld")
                && clearing.contains(ROOT + "implement/hud/CustomHudRenderer.releaseWorld")
                && clearing.contains(ROOT + "api/system/hud/HudRenderLifecycle.releaseWorld"),
                "world owners have explicit release callbacks");
        check(clearing.contains(ROOT + "implement/features/modules/hud/PackDisplayHud.releaseIcon"),
                "shutdown releases the owned icon and retires asynchronous loads");
        ClassNode avatars = read(ROOT + "base/util/SkinAvatarService");
        var release = method(avatars, "release", "(Lnet/minecraft/client/MinecraftClient;Z)V");
        var stopDownloads = targets(avatars, method(avatars, "stopDownloads", "()V"));
        check(calls(release, "retire", "()V") && calls(release, "destroyTexture", null) && calls(release, "stopDownloads", "()V")
                        && stopDownloads.contains(ROOT + "base/util/WorkerShutdown.stop")
                        && stopDownloads.contains(avatars.name + "$AtlasCache.retire"),
                "atlas release retires requests, unregisters the GPU texture and stops workers at shutdown");
        ClassNode rpc = read(ROOT + "api/system/discord/DiscordManager");
        check(rpc.fields.stream().anyMatch(f -> f.name.equals("running") && (f.access & Opcodes.ACC_VOLATILE) != 0), "RPC shutdown flag is visible to its worker");
        check(calls(method(rpc, "init", "()V"), "setDaemon", "(Z)V"), "RPC worker cannot keep the process alive");
        check(calls(method(rpc, "stopRPC", "()V"), "interrupt", "()V"), "RPC shutdown wakes the sleeping worker");
        System.out.println("Render lifecycle checks PASSED (" + checks + " contracts; no GL context)");
    }

    // Include nested lambda bodies and method references, keeping unrelated methods out of each check.
    private static Set<String> targets(ClassNode owner, MethodNode entry) {
        var found = new HashSet<String>();
        visitTargets(owner, entry, found, new HashSet<>());
        return found;
    }

    private static void visitTargets(ClassNode owner, MethodNode entry, Set<String> found, Set<MethodNode> seen) {
        if (!seen.add(entry)) return;
        for (var instruction : entry.instructions) {
            if (instruction instanceof MethodInsnNode call) found.add(call.owner + "." + call.name);
            if (instruction instanceof InvokeDynamicInsnNode dynamic) {
                for (Object argument : dynamic.bsmArgs) {
                    if (!(argument instanceof Handle handle)) continue;
                    found.add(handle.getOwner() + "." + handle.getName());
                    if (handle.getOwner().equals(owner.name)) {
                        visitTargets(owner, method(owner, handle.getName(), handle.getDesc()), found, seen);
                    }
                }
            }
        }
    }

    private static boolean writes(MethodNode method, String owner, String name) {
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTSTATIC
                    && field.owner.equals(owner) && field.name.equals(name)) return true;
        }
        return false;
    }

    private static boolean calls(MethodNode method, String name, String desc) {
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.name.equals(name)
                    && (desc == null || call.desc.equals(desc))) return true;
        }
        return false;
    }

    private static MethodNode method(ClassNode type, String name, String desc) {
        return type.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(desc)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing method " + type.name + "." + name + desc));
    }

    private static ClassNode read(String name) throws Exception {
        try (InputStream input = RenderLifecycleChecks.class.getResourceAsStream("/" + name + ".class")) {
            if (input == null) throw new AssertionError("Missing " + name);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
