package vorga.phazeclient.implement.features.modules.other;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;

import java.io.InputStream;

/** Deferred-render contracts that can run without loading Minecraft or creating GL state. */
public final class ModuleRenderParityChecks {
    private static final String ROOT = "vorga/phazeclient/implement/features/modules/other/";
    private static int checks;

    public static void main(String[] args) throws Exception {
        ClassNode preview = read("ShulkerPreview");
        check(preview.fields.stream().anyMatch(field -> field.name.equals("CACHED_MODEL_SLOTS") && field.desc.equals("[I")),
                "Shulker preview indexes equal stacks");
        check(preview.fields.stream().noneMatch(field -> field.desc.contains("ItemRenderState")),
                "No mutable keyed item state survives a preview submission");
        MethodNode resolver = method(preview, "resolveItemModels");
        check(calls(resolver, "net/minecraft/client/item/ItemModelManager", "clearAndUpdate") == 1,
                "The distinct-stack loop has one live native model resolution");
        check(calls(resolver, "net/minecraft/client/render/item/KeyedItemRenderState", "<init>") == 1,
                "Each distinct model gets a fresh keyed state, including a fresh model key");
        MethodNode render = preview.methods.stream().filter(value -> value.name.equals("renderPreview")
                && value.desc.contains("Lnet/minecraft/item/ItemStack;")).findFirst().orElseThrow();
        check(calls(render, ROOT + "ShulkerPreview", "resolveItemModels") == 1,
                "Every preview invocation resolves live states outside the tick cache");
        check(calls(render, "net/minecraft/client/gui/render/state/GuiRenderState", "addItem") == 1,
                "Items retain the native GUI compositor, bounds and model-key cache");
        check(calls(render, "net/minecraft/client/gui/DrawContext", "drawItem") == 0,
                "Equal slots do not resolve their live model again through DrawContext");

        ClassNode skins = read("ThreeDSkinsHelper");
        MethodNode pre = method(skins, "preRender");
        check(fieldReads(pre, "spectator") >= 5, "Spectators suppress each body voxel layer");
        check(calls(pre, "net/minecraft/client/render/entity/state/PlayerEntityRenderState", "hasOutline") == 1,
                "Outlined invisible players pass the eligibility gate");
        MethodNode post = skins.methods.stream().filter(value -> value.name.equals("postRender")
                && value.desc.contains("OrderedRenderCommandQueue")).findFirst().orElseThrow();
        check(calls(post, "net/minecraft/client/render/RenderLayers", "entityTranslucent") == 1,
                "Ordinary skins retain reference partial-alpha blending");
        check(calls(post, "net/minecraft/client/render/RenderLayers", "itemEntityTranslucentCull") == 1,
                "Visible invisible players use the native ghost layer");
        check(calls(post, "net/minecraft/client/render/RenderLayers", "outlineNoCull") == 1
                        && calls(post, "net/minecraft/client/render/RenderLayer", "getAffectedOutline") == 1,
                "Glowing overlays preserve vanilla primary outlines and affected-outline culling");
        check(fieldReads(post, "outlineColor") == 1, "Outline passes preserve the entity's team color");
        ClassNode mixin = readResource("vorga/phazeclient/mixins/LivingEntityRendererMixin");
        MethodNode submitSkins = method(mixin, "phaze$restoreThreeDSkins");
        check(calls(submitSkins, ROOT + "ThreeDSkinsHelper", "submit") == 1,
                "Production queues immutable meshes and limb poses directly");
        check(calls(submitSkins, "vorga/phazeclient/api/system/render/QueuedVertexConsumers", "borrow") == 0,
                "3D Skins never allocates/copies per-player staging vertex arrays");
        for (ClassNode node : new ClassNode[]{preview, skins}) {
            for (MethodNode value : node.methods) {
                check(calls(value, "com/mojang/blaze3d/systems/RenderSystem", "enableBlend") == 0
                                && calls(value, "com/mojang/blaze3d/systems/RenderSystem", "setShaderColor") == 0,
                        "No removed immediate GL API in " + node.name + "." + value.name);
            }
        }
        System.out.println("Module render parity contract checks passed: " + checks);
    }

    private static int fieldReads(MethodNode method, String name) {
        int count = 0;
        for (AbstractInsnNode instruction : method.instructions)
            if (instruction instanceof FieldInsnNode field && field.name.equals(name)) count++;
        return count;
    }

    private static int calls(MethodNode method, String owner, String name) {
        int count = 0;
        for (AbstractInsnNode instruction : method.instructions)
            if (instruction instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) count++;
        return count;
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(value -> value.name.equals(name)).findFirst().orElseThrow();
    }

    private static ClassNode read(String name) throws Exception {
        return readResource(ROOT + name);
    }

    private static ClassNode readResource(String name) throws Exception {
        try (InputStream input = ModuleRenderParityChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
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
