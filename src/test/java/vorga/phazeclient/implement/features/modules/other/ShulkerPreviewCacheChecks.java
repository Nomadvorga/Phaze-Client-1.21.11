package vorga.phazeclient.implement.features.modules.other;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Runs the production cache/resolver bytecode with CPU-only counted native API stand-ins. */
public final class ShulkerPreviewCacheChecks {
    private static final String SOURCE = "vorga/phazeclient/implement/features/modules/other/ShulkerPreview";
    private static int checks;

    public static void main(String[] args) throws Exception {
        tooltipDispatchContract();
        Class<?> probe = cacheProbe();
        Method refresh = probe.getMethod("refreshContents", Contents.class, Stack.class);
        Method resolve = probe.getMethod("resolveItemModels", Client.class);
        Client client = new Client();
        verifyBudget(refresh, resolve, client, "empty27", List.of(), 0);
        verifyBudget(refresh, resolve, client, "normal27/equal", repeated(false), 1);
        verifyBudget(refresh, resolve, client, "enchanted27/equal", repeated(true), 1);
        List<Stack> differentCounts = new ArrayList<>();
        for (int slot = 0; slot < 27; slot++) differentCounts.add(new Stack("diamond", slot + 1, "", 0, false));
        verifyBudget(refresh, resolve, client, "normal27/distinct-counts", differentCounts, 27);
        List<Stack> different = new ArrayList<>();
        for (int slot = 0; slot < 27; slot++) {
            different.add(new Stack("diamond_sword", 1, "name=" + slot, slot, true));
        }
        verifyBudget(refresh, resolve, client, "enchanted27/distinct-components", different, 27);

        Contents versions = new Contents(List.of(new Stack("diamond_chestplate", 1, "", 1, true)));
        Stack hovered = new Stack("shulker_box", 1, "", 0, false);
        check((boolean) refresh.invoke(null, versions, hovered), "A new container is observed immediately");
        ModelState first = ((ModelState[]) resolve.invoke(null, client))[0];
        client.models.generation++;
        check(!(boolean) refresh.invoke(null, versions, hovered), "Resource reload does not recopy unchanged contents");
        ModelState reloaded = ((ModelState[]) resolve.invoke(null, client))[0];
        check(reloaded != first && reloaded.generation != first.generation,
                "A new resource generation resolves without stale baked-state retention");
        client.models.ready = false;
        ModelState missing = ((ModelState[]) resolve.invoke(null, client))[0];
        client.models.ready = true;
        ModelState ready = ((ModelState[]) resolve.invoke(null, client))[0];
        check(missing.empty && !ready.empty && missing != ready, "First-start unready models are retried next invocation");
        check(first.generation + 1 == reloaded.generation && !first.empty,
                "A later generation cannot mutate an already submitted state");

        Stack changed = new Stack("diamond_chestplate", 1, "new components", 900, true);
        check((boolean) refresh.invoke(null, new Contents(List.of(changed)), hovered),
                "Component and durability replacement invalidates contents in the same tick");
        ModelState changedModel = ((ModelState[]) resolve.invoke(null, client))[0];
        check(changedModel.stack.damage == 900 && changedModel.stack.components.equals("new components")
                        && changedModel.stack.glint,
                "All components, damage and glint reach the native resolver");
        check((boolean) refresh.invoke(null, new Contents(List.of()), hovered), "Empty replacement clears old contents");
        check(((ModelState[]) resolve.invoke(null, client)).length == 0, "Empty contents cannot retain old models");
        Stack[] retained = (Stack[]) probe.getField("CACHED_STACKS").get(null);
        check(Arrays.stream(retained).allMatch(value -> value == null), "Shrinking the cache releases every stale stack");
        List<Stack> oversized = new ArrayList<>(different);
        oversized.add(different.getFirst());
        Stack.copies = 0;
        refresh.invoke(null, new Contents(oversized), hovered);
        check(((ModelState[]) resolve.invoke(null, client)).length == 27 && Stack.copies == 27,
                "Preview neither resolves nor copies beyond its 27-slot capacity");
        System.out.println("Shulker preview CPU cache checks passed: " + checks);
    }

    private static void tooltipDispatchContract() throws Exception {
        ClassNode mixin = new ClassNode();
        try (InputStream input = ShulkerPreviewCacheChecks.class.getClassLoader().getResourceAsStream(
                "vorga/phazeclient/mixins/HandledScreenMixin.class")) {
            if (input == null) throw new AssertionError("HandledScreenMixin bytecode missing");
            new ClassReader(input).accept(mixin, 0);
        }
        int calls = 0;
        for (MethodNode method : mixin.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof org.objectweb.asm.tree.MethodInsnNode call
                        && call.owner.equals(SOURCE) && call.name.equals("renderPreview")) {
                    calls++;
                    check(method.name.equals("phaze$suppressShulkerVanillaTooltip"),
                            "Preview shares the native tooltip hook used by recipe-book inventories");
                }
            }
        }
        check(calls == 1, "Exactly one shared preview submission, without duplicate render-tail output");
    }

    private static void verifyBudget(Method refresh, Method resolve, Client client,
                                     String name, List<Stack> stacks, int unique) throws Exception {
        Contents contents = new Contents(stacks);
        Stack hovered = new Stack("shulker_box", 1, "", 0, false);
        Stack.copies = Stack.comparisons = 0;
        client.models.resolves = 0;
        ModelState[] previous = null;
        int comparisonsAfterFirst = 0;
        for (int frame = 0; frame < 120; frame++) {
            check((boolean) refresh.invoke(null, contents, hovered) == (frame == 0),
                    name + ": contents rebuild only on identity change");
            if (frame == 0) comparisonsAfterFirst = Stack.comparisons;
            ModelState[] models = (ModelState[]) resolve.invoke(null, client);
            check(Arrays.stream(models).filter(value -> value != null).count() == unique,
                    name + ": one state per complete equal-stack class");
            if (previous != null) {
                for (int slot = 0; slot < models.length; slot++) {
                    if (models[slot] != null) {
                        check(models[slot] != previous[slot], name + ": submitted states are never reused");
                    }
                }
            }
            previous = models;
        }
        check(contents.streams == 1 && Stack.copies == stacks.size(), name + ": bounded copied-stack budget");
        check(Stack.comparisons == comparisonsAfterFirst, name + ": no repeat equality scan while unchanged");
        check(client.models.resolves == unique * 120, name + ": exact native resolve budget over 120 frames");
        System.out.println(name + ": frames=120 contentsReads=" + contents.streams + " stackCopies=" + Stack.copies
                + " equalityChecks=" + Stack.comparisons + " clearAndUpdateCalls=" + client.models.resolves);
    }

    private static List<Stack> repeated(boolean glint) {
        List<Stack> stacks = new ArrayList<>();
        for (int slot = 0; slot < 27; slot++) {
            stacks.add(new Stack(glint ? "diamond_sword" : "diamond", glint ? 1 : 64, "", 0, glint));
        }
        return stacks;
    }

    private static Class<?> cacheProbe() throws Exception {
        ClassNode source = new ClassNode();
        try (InputStream input = ShulkerPreviewCacheChecks.class.getClassLoader().getResourceAsStream(SOURCE + ".class")) {
            if (input == null) throw new AssertionError("Missing compiled ShulkerPreview");
            new ClassReader(input).accept(source, 0);
        }
        String target = SOURCE + "CountedProbe";
        Map<String, String> mappings = new HashMap<>();
        mappings.put(SOURCE, target);
        mappings.put("net/minecraft/item/ItemStack", Type.getInternalName(Stack.class));
        mappings.put("net/minecraft/component/type/ContainerComponent", Type.getInternalName(Contents.class));
        mappings.put("net/minecraft/client/MinecraftClient", Type.getInternalName(Client.class));
        mappings.put("net/minecraft/client/item/ItemModelManager", Type.getInternalName(Models.class));
        mappings.put("net/minecraft/client/render/item/KeyedItemRenderState", Type.getInternalName(ModelState.class));
        mappings.put("net/minecraft/client/render/item/ItemRenderState", Type.getInternalName(ModelState.class));
        mappings.put("net/minecraft/item/ItemDisplayContext", Type.getInternalName(Display.class));
        mappings.put("net/minecraft/client/world/ClientWorld", Type.getInternalName(World.class));
        mappings.put("net/minecraft/world/World", Type.getInternalName(World.class));
        mappings.put("net/minecraft/client/network/ClientPlayerEntity", Type.getInternalName(Player.class));
        mappings.put("net/minecraft/util/HeldItemContext", Type.getInternalName(HeldContext.class));
        SimpleRemapper remapper = new SimpleRemapper(Opcodes.ASM9, mappings);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, target, null, "java/lang/Object", null);
        List<String> fields = List.of("CACHED_STACKS", "CACHED_OVERLAYS", "CACHED_MODEL_SLOTS", "cachedSlotsToDraw",
                "lastHoveredStack", "lastContainer");
        for (FieldNode field : source.fields) {
            if (fields.contains(field.name)) {
                writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, field.name,
                        remapper.mapDesc(field.desc), null, null).visitEnd();
            }
        }
        var initializer = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        initializer.visitCode();
        initializer.visitIntInsn(Opcodes.BIPUSH, 27);
        initializer.visitTypeInsn(Opcodes.ANEWARRAY, Type.getInternalName(Stack.class));
        initializer.visitFieldInsn(Opcodes.PUTSTATIC, target, "CACHED_STACKS", Type.getDescriptor(Stack[].class));
        initializer.visitIntInsn(Opcodes.BIPUSH, 27);
        initializer.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_BOOLEAN);
        initializer.visitFieldInsn(Opcodes.PUTSTATIC, target, "CACHED_OVERLAYS", "[Z");
        initializer.visitIntInsn(Opcodes.BIPUSH, 27);
        initializer.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_INT);
        initializer.visitFieldInsn(Opcodes.PUTSTATIC, target, "CACHED_MODEL_SLOTS", "[I");
        initializer.visitInsn(Opcodes.RETURN);
        initializer.visitMaxs(0, 0);
        initializer.visitEnd();
        for (MethodNode method : source.methods) {
            if (List.of("refreshContents", "resolveItemModels").contains(method.name)) {
                method.accept(new MethodRemapper(writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        method.name, remapper.mapMethodDesc(method.desc), null, null), remapper));
            }
        }
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        return new ClassLoader(ShulkerPreviewCacheChecks.class.getClassLoader()) {
            Class<?> define() { return defineClass(target.replace('/', '.'), bytes, 0, bytes.length); }
        }.define();
    }

    public static final class Stack {
        static int copies, comparisons;
        final String item, components;
        final int count, damage;
        final boolean glint;
        Stack(String item, int count, String components, int damage, boolean glint) {
            this.item = item; this.count = count; this.components = components; this.damage = damage; this.glint = glint;
        }
        public static boolean areEqual(Stack left, Stack right) {
            comparisons++;
            return left.count == right.count && left.damage == right.damage && left.glint == right.glint
                    && left.item.equals(right.item) && left.components.equals(right.components);
        }
        Stack copy() { copies++; return new Stack(item, count, components, damage, glint); }
    }

    public static final class Contents {
        private final List<Stack> stacks;
        int streams;
        Contents(List<Stack> stacks) { this.stacks = stacks; }
        public Stream<Stack> streamNonEmpty() { streams++; return stacks.stream().map(Stack::copy); }
    }

    public enum Display { GUI }
    public static final class World { }
    public interface HeldContext { }
    public static final class Player implements HeldContext { }
    public static final class ModelState {
        Stack stack;
        int generation;
        boolean empty;
        public ModelState() { }
    }
    public static final class Models {
        int resolves, generation;
        boolean ready = true;
        public void clearAndUpdate(ModelState state, Stack stack, Display display,
                                   World world, HeldContext player, int seed) {
            check(display == Display.GUI && seed == 0, "Native GUI model context and seed remain unchanged");
            resolves++;
            state.stack = stack;
            state.generation = generation;
            state.empty = !ready;
        }
    }
    public static final class Client {
        public World world;
        public Player player;
        final Models models = new Models();
        public Models getItemModelManager() { return models; }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
