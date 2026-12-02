package vorga.phazeclient.implement.features.modules.hud;

import com.sun.management.ThreadMXBean;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.item.ItemModelManager;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.client.render.item.KeyedItemRenderState;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EntityEquipment;
import net.minecraft.entity.player.ItemCooldownManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.BuiltinRegistries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.text.Text;
import net.minecraft.util.HeldItemContext;
import net.minecraft.world.World;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fStack;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** CPU-only live-value, grouping and allocation checks. Creates no client, world, window or GPU. */
public final class InventoryHudItemsChecks {
    private static int checks;
    private static RegistryWrapper.WrapperLookup registries;

    public static void main(String[] args) throws Exception {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        emptyAndHotbarOnly();
        identicalAndDistinctFullInventories();
        mutationsAndDisconnects();
        enchantmentsAndModelComponents();
        cooldownAndDurability();
        randomMutationsMatchUncachedValues();
        deferredStateOwnershipAndBoundaries();
        actualSubmissionBudgetsAndPendingStates();
        steadyAllocationBudgets();
        System.out.println("Inventory HUD item checks passed: " + checks);
    }

    private static void emptyAndHotbarOnly() {
        InventoryHudItems items = new InventoryHudItems();
        List<ItemStack> main = emptyMain();
        items.refresh(main);
        items.refreshOverlays(null);
        check(items.occupiedCount == 0 && items.uniqueCount == 0 && items.snapshotCopies == 0,
                "empty inventory allocates no value snapshots and has no item work");
        for (int i = 0; i < 9; i++) main.set(i, new ItemStack(Items.DIAMOND, 64));
        items.refresh(main);
        check(items.occupiedCount == 0 && items.revision == 0, "the HUD excludes all nine hotbar slots");
        main.set(9, new ItemStack(Items.STONE));
        main.set(35, new ItemStack(Items.DIAMOND));
        items.refresh(main);
        check(items.occupiedCount == 2 && items.occupiedSlots[0] == 0 && items.occupiedSlots[1] == 26,
                "storage slots 9 and 35 retain the top-left and bottom-right positions");
        check(items.stacks[0] == main.get(9) && items.stacks[26] == main.get(35),
                "overlay submission keeps the current live stack references");
    }

    private static void identicalAndDistinctFullInventories() {
        InventoryHudItems items = new InventoryHudItems();
        List<ItemStack> main = fullMain(new ItemStack(Items.STONE, 64));
        items.refresh(main);
        check(items.occupiedCount == 27 && items.uniqueCount == 1 && items.snapshotCopies == 1,
                "36 identical stacks require 27 HUD icons but only one immutable signature/model group");
        long revision = items.revision;
        for (int frame = 0; frame < 100; frame++) items.refresh(main);
        check(items.revision == revision && items.snapshotCopies == 1,
                "unchanged frames do not regroup or clone full inventories");
        for (int i = 9; i < 36; i++) main.set(i, main.get(i).copy());
        items.refresh(main);
        check(items.revision == revision && items.snapshotCopies == 1,
                "equal replacement stacks update live references without invalidating value groups");
        for (int i = 9; i < 36; i++) main.get(i).set(DataComponentTypes.CUSTOM_NAME, Text.literal("slot-" + i));
        items.refresh(main);
        check(items.uniqueCount == 27 && items.snapshotCopies == 28,
                "different component sets never share a model even with identical item/count");
        for (int i = 0; i < 27; i++) check(items.modelSlots[i] == i, "all distinct slots keep independent groups");
    }

    private static void mutationsAndDisconnects() {
        InventoryHudItems items = new InventoryHudItems();
        List<ItemStack> main = fullMain(new ItemStack(Items.STONE, 64));
        items.refresh(main);
        long revision = items.revision;
        main.get(9).setCount(17);
        items.refresh(main);
        check(items.revision == revision + 1 && items.uniqueCount == 2 && items.stacks[0].getCount() == 17,
                "in-place count changes are visible without waiting for a game tick");
        check(items.modelSlots[0] == 0 && items.modelSlots[1] == 1 && items.modelSlots[26] == 1,
                "changing a group leader promotes a correct new leader for the unchanged siblings");
        main.set(9, ItemStack.EMPTY);
        main.set(10, new ItemStack(Items.DIAMOND));
        items.refresh(main);
        check(items.occupiedCount == 26 && items.stacks[0].isEmpty() && items.stacks[1].isOf(Items.DIAMOND),
                "same-tick removal and replacement cannot leave missing or stale icons");
        items.refresh(null);
        items.refreshOverlays(null);
        check(items.occupiedCount == 0 && items.uniqueCount == 0,
                "a disconnect clears the previous player's contents without a tick change");
        for (int i = 0; i < 27; i++) check(items.stacks[i].isEmpty() && !items.overlays[i]
                && items.modelSlots[i] == -1 && items.names[i] == null, "disconnect releases old stack/name/overlay state");
        List<ItemStack> otherPlayer = emptyMain();
        otherPlayer.set(35, new ItemStack(Items.APPLE, 2));
        items.refresh(otherPlayer);
        check(items.occupiedCount == 1 && items.occupiedSlots[0] == 26 && items.stacks[26].isOf(Items.APPLE),
                "another player/inventory is immediately observed even if the HUD tick is unchanged");
        items.refresh(List.of());
        check(items.occupiedCount == 0, "short synthetic inventories are safe and clear absent slots");
    }

    private static void enchantmentsAndModelComponents() {
        InventoryHudItems items = new InventoryHudItems();
        List<ItemStack> main = fullMain(new ItemStack(Items.DIAMOND_SWORD));
        registries = BuiltinRegistries.createWrapperLookup();
        var enchantments = registries.getOrThrow(RegistryKeys.ENCHANTMENT);
        for (int i = 9; i < 36; i++) main.get(i).addEnchantment(enchantments.getOrThrow(Enchantments.SHARPNESS), 3);
        items.refresh(main);
        check(main.get(9).hasEnchantments() && main.get(9).hasGlint() && items.uniqueCount == 1,
                "real enchanted stacks retain glint and form one exact-value group");
        main.get(9).remove(DataComponentTypes.ENCHANTMENTS);
        items.refresh(main);
        check(items.uniqueCount == 2 && !items.stacks[0].hasGlint() && items.stacks[1].hasGlint(),
                "removing enchantments from a live stack invalidates its group immediately");
        main.get(10).set(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, false);
        items.refresh(main);
        check(items.uniqueCount == 3 && !items.stacks[1].hasGlint(), "glint overrides participate in group equality");
        main.get(11).set(DataComponentTypes.ITEM_MODEL, net.minecraft.util.Identifier.of("phaze", "cpu_fixture"));
        items.refresh(main);
        check(items.uniqueCount == 4 && items.modelSlots[2] == 2, "item-model components invalidate without resource-cache polling");
    }

    private static void cooldownAndDurability() {
        InventoryHudItems items = new InventoryHudItems();
        List<ItemStack> main = fullMain(new ItemStack(Items.DIAMOND_SWORD));
        ItemCooldownManager cooldowns = new ItemCooldownManager();
        items.refresh(main);
        items.refreshOverlays(cooldowns);
        check(!items.overlays[0] && !items.overlays[26], "an undamaged single item needs no overlay");
        cooldowns.set(main.get(9), 2);
        items.refreshOverlays(cooldowns);
        check(items.overlays[0] && items.overlays[26], "cooldown start is observed with unchanged inventory values");
        long revision = items.revision;
        cooldowns.update();
        cooldowns.update();
        items.refreshOverlays(cooldowns);
        check(!items.overlays[0] && !items.overlays[26] && items.revision == revision,
                "cooldown expiry updates overlays without regrouping/cloning stacks");
        main.get(9).setDamage(87);
        items.refresh(main);
        items.refreshOverlays(cooldowns);
        check(items.overlays[0] && !items.overlays[1] && items.stacks[0].getDamage() == 87,
                "same-object durability updates split the correct model and overlay group");
        main.get(9).setDamage(0);
        items.refresh(main);
        items.refreshOverlays(cooldowns);
        check(!items.overlays[0] && items.uniqueCount == 1, "repairing an item removes its bar and rejoins the equal group");
        main.get(9).setCount(2);
        items.refresh(main);
        items.refreshOverlays(cooldowns);
        check(items.overlays[0] && !items.overlays[1], "count badges update independently of durability and cooldown");
    }

    private static void randomMutationsMatchUncachedValues() {
        InventoryHudItems items = new InventoryHudItems();
        List<ItemStack> main = emptyMain();
        ItemCooldownManager cooldowns = new ItemCooldownManager();
        Random random = new Random(474506L);
        for (int frame = 0; frame < 400; frame++) {
            int target = 9 + random.nextInt(27);
            switch (random.nextInt(6)) {
                case 0 -> main.set(target, ItemStack.EMPTY);
                case 1 -> main.set(target, new ItemStack(Items.STONE, 1 + random.nextInt(64)));
                case 2 -> main.set(target, new ItemStack(Items.DIAMOND_SWORD));
                case 3 -> { if (!main.get(target).isEmpty()) main.get(target).setCount(1 + random.nextInt(4)); }
                case 4 -> { if (main.get(target).isDamageable()) main.get(target).setDamage(random.nextInt(100)); }
                default -> { if (!main.get(target).isEmpty()) main.get(target).set(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, random.nextBoolean()); }
            }
            if (frame % 13 == 0 && !main.get(target).isEmpty()) cooldowns.set(main.get(target), 3);
            cooldowns.update();
            items.refresh(main);
            items.refreshOverlays(cooldowns);
            int count = 0;
            for (int slot = 0; slot < 27; slot++) {
                ItemStack stack = main.get(slot + 9);
                check(items.stacks[slot] == stack || stack.isEmpty() && items.stacks[slot].isEmpty(),
                        "the cached grid agrees with uncached current stack references");
                if (stack.isEmpty()) continue;
                count++;
                int expectedLeader = slot;
                for (int previous = 0; previous < slot; previous++) {
                    if (ItemStack.areEqual(stack, main.get(previous + 9))) { expectedLeader = previous; break; }
                }
                check(items.modelSlots[slot] == expectedLeader, "group leaders match a fresh exact-value scan");
                check(items.overlays[slot] == (stack.getCount() != 1 || stack.isItemBarVisible()
                                || cooldowns.getCooldownProgress(stack, 0) > 0),
                        "overlay flags agree with the original uncached expression");
            }
            check(items.occupiedCount == count, "occupied count matches all 27 current storage slots");
        }
    }

    private static void deferredStateOwnershipAndBoundaries() throws Exception {
        ClassNode module = read(InventoryHud.class);
        MethodNode render = method(module, "renderItems");
        check(calls(render, "clearAndUpdate") == 1 && allocations(render, "net/minecraft/client/render/item/KeyedItemRenderState") == 1,
                "each required model is resolved into a fresh native keyed state");
        check(calls(render, "addItem") == 1 && allocations(render, "net/minecraft/client/gui/render/state/ItemGuiElementRenderState") == 1,
                "all visible items retain the native deferred GUI submission path");
        check(allocations(render, "org/joml/Matrix3x2f") == 1 && calls(render, "getMatrices") == 1,
                "the immutable invocation pose is copied once, outside the item loop");
        check(calls(render, "peekLast") == 1 && calls(render, "drawStackOverlay") == 1,
                "native parent scissor, live count/durability/cooldown and overlay order remain intact");
        check(calls(render, "flush") == 0 && calls(render, "draw") == 0
                        && calls(render, "createNewRootLayer") == 0 && calls(render, "enableScissor") == 0,
                "the helper does not alter capture boundaries, layers, batching or clipping");
        check(calls(render, "refreshSnapshotIfStale") == 1 && calls(method(module, "refreshSnapshotIfStale"), "getTicks") == 0,
                "each actual item pass sees current data without tick-only suppression");
        check(module.fields.stream().noneMatch(field -> field.desc.contains("KeyedItemRenderState")
                        || field.desc.contains("Matrix3x2f") || field.desc.contains("Texture") || field.desc.contains("Framebuffer")),
                "the module retains no cross-invocation GPU state, pose, texture or framebuffer cache");
        ClassNode cache = read(InventoryHudItems.class);
        check(cache.fields.stream().noneMatch(field -> field.desc.contains("render/item") || field.desc.contains("Texture")),
                "persistent inventory snapshots contain only value/group/diagnostic data");
        check(calls(method(cache, "refresh"), "copy") == 1 && calls(method(cache, "refresh"), "areEqual") == 3,
                "all stack cloning is guarded by exact component/count comparisons");
        check(calls(method(cache, "refreshOverlays"), "isCoolingDown") == 1,
                "cooldown invalidation reads current gameplay state on every item pass");
        boolean countedAfterSubmission = false;
        boolean submitted = false;
        for (AbstractInsnNode instruction : render.instructions) {
            if (instruction instanceof MethodInsnNode call && call.name.equals("addItem")) submitted = true;
            if (submitted && instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTSTATIC
                    && field.name.equals("submittedItems")) countedAfterSubmission = true;
        }
        check(countedAfterSubmission, "benchmark counters advance only after a real queue submission");
    }

    private static void steadyAllocationBudgets() {
        if (!(ManagementFactory.getThreadMXBean() instanceof ThreadMXBean bean)
                || !bean.isThreadAllocatedMemorySupported()) return;
        bean.setThreadAllocatedMemoryEnabled(true);
        allocationBudget(bean, "empty", emptyMain());
        allocationBudget(bean, "full-identical", fullMain(new ItemStack(Items.STONE, 64)));
        List<ItemStack> distinct = fullMain(new ItemStack(Items.DIAMOND_SWORD));
        for (int i = 9; i < 36; i++) distinct.get(i).setDamage(i);
        allocationBudget(bean, "full-distinct-damaged", distinct);
    }

    private static void actualSubmissionBudgetsAndPendingStates() throws Exception {
        // Bypass only constructors which require GPU-backed atlases or a live world.
        // All item states, scissor/pose bounds and GUI queue methods below are real CPU objects.
        MinecraftClient client = allocate(MinecraftClient.class);
        ClientPlayerEntity player = allocate(ClientPlayerEntity.class);
        PlayerInventory inventory = new PlayerInventory(player, new EntityEquipment());
        field(PlayerEntity.class, "inventory").set(player, inventory);
        field(PlayerEntity.class, "itemCooldownManager").set(player, new ItemCooldownManager());
        client.player = player;
        CountingModels modelManager = allocate(CountingModels.class);
        modelManager.states = new ArrayList<>();
        field(MinecraftClient.class, "itemModelManager").set(client, modelManager);
        CountingContext context = allocate(CountingContext.class);
        context.pose = new Matrix3x2fStack(16);
        context.pose.translate(11.25F, 15.5F).scale(1.25F);
        context.overlays = new ArrayList<>();
        var scissorConstructor = DrawContext.ScissorStack.class.getDeclaredConstructor();
        scissorConstructor.setAccessible(true);
        DrawContext.ScissorStack scissors = scissorConstructor.newInstance();
        ScreenRect clip = new ScreenRect(0, 0, 600, 400);
        scissors.push(clip);
        field(DrawContext.class, "scissorStack").set(context, scissors);
        CountingQueue queue = new CountingQueue();
        field(DrawContext.class, "state").set(context, queue);
        InventoryHud module = InventoryHud.getInstance();
        long passes = InventoryHud.getItemRenderPasses();
        long submitted = InventoryHud.getSubmittedItems();
        long resolved = InventoryHud.getResolvedItemModels();
        module.renderItems(context, client, 8, 18, true);
        check(queue.items.isEmpty() && modelManager.states.isEmpty() && InventoryHud.getItemRenderPasses() == passes + 1,
                "an actual empty item pass submits zero icons and resolves zero models");
        for (int slot = 0; slot < 36; slot++) inventory.setStack(slot, new ItemStack(Items.STONE, 64));
        modelManager.frame = 1;
        module.renderItems(context, client, 8, 18, true);
        check(queue.items.size() == 27 && modelManager.states.size() == 1 && context.overlays.size() == 27,
                "actual FULL submission uses 27 native icons/overlays and one model resolution");
        check(InventoryHud.getLastSubmittedItems() == 27 && InventoryHud.getLastResolvedItemModels() == 1,
                "public last-pass proof counters match actual queue/model calls");
        KeyedItemRenderState firstModel = queue.items.getFirst().state();
        Object firstKey = List.copyOf((List<?>) firstModel.getModelKey());
        Matrix3x2f firstPose = new Matrix3x2f(context.pose);
        for (int slot = 0; slot < 27; slot++) {
            ItemGuiElementRenderState item = queue.items.get(slot);
            check(item.x() == 8 + slot % 9 * 18 && item.y() == 8 + slot / 9 * 18,
                    "the original 9x3 layout and 18-pixel pitch survive native submission");
            check(item.state() == firstModel && item.pose().equals(firstPose) && item.scissorArea().equals(clip),
                    "only exact equal models share a submission-local state and copied pose/parent scissor");
            check(item.bounds().equals(new ScreenRect(item.x(), item.y(), 16, 16).transformEachVertex(firstPose).intersection(clip)),
                    "native bounds use the original parent transform and clipping");
        }
        context.pose.identity();
        context.overlays.clear();
        modelManager.frame = 2;
        module.renderItems(context, client, 8, 18, false);
        check(queue.items.size() == 54 && modelManager.states.size() == 2 && context.overlays.isEmpty(),
                "the next pass re-resolves animated/resource-sensitive models and preserves Draw Counts off");
        check(queue.items.get(27).state() != firstModel && firstModel.getModelKey().equals(firstKey),
                "later submissions never clear, append to or overwrite a queued model key");
        check(queue.items.getFirst().pose().equals(firstPose) && !queue.items.get(27).pose().equals(firstPose),
                "later HUD transforms cannot mutate any already queued pose");
        for (int slot = 9; slot < 36; slot++) inventory.getStack(slot).setCount(slot);
        modelManager.frame = 3;
        module.renderItems(context, client, 8, 18, true);
        check(queue.items.size() == 81 && modelManager.states.size() == 29
                        && InventoryHud.getLastResolvedItemModels() == 27,
                "27 exact distinct stacks resolve 27 independent fresh models without stale deduplication");
        check(InventoryHud.getSubmittedItems() == submitted + 81 && InventoryHud.getResolvedItemModels() == resolved + 29,
                "cumulative proof counters account only for successful real operations");
        CountingModels reloadedManager = allocate(CountingModels.class);
        reloadedManager.states = new ArrayList<>();
        reloadedManager.frame = 4;
        field(MinecraftClient.class, "itemModelManager").set(client, reloadedManager);
        module.renderItems(context, client, 8, 18, true);
        check(reloadedManager.states.size() == 27 && queue.items.size() == 108
                        && queue.items.get(81).state().getModelKey().equals(List.of(4)),
                "a replaced/reloaded item model manager is used on the very next unchanged-inventory pass");
        check(modelManager.states.size() == 29 && firstModel.getModelKey().equals(firstKey),
                "reload resolution cannot mutate states retained by an earlier GUI queue");
        inventory.setStack(36, new ItemStack(Items.DIAMOND_BOOTS));
        inventory.setStack(40, new ItemStack(Items.TOTEM_OF_UNDYING));
        InventoryHudTestWorkloads.fullMain(inventory, registries);
        module.renderItems(context, client, 8, 18, true);
        check(InventoryHud.getLastSubmittedItems() == InventoryHudTestWorkloads.HUD_ITEMS
                        && InventoryHud.getLastResolvedItemModels() == InventoryHudTestWorkloads.FULL_MODEL_GROUPS,
                "the shared FULL-frame workload actually submits 27 icons and nine live model groups");
        for (int slot = 0; slot < 36; slot++) check(!inventory.getStack(slot).isEmpty(), "FULL sets all 36 main slots");
        check(inventory.getStack(13).hasEnchantments() && inventory.getStack(13).hasGlint()
                        && inventory.getStack(13).getDamage() == 87 && inventory.getStack(14).getDamage() == 240,
                "FULL supplies real enchantments/glint and precise mutable tool damage");
        InventoryHudTestWorkloads.emptyMain(inventory);
        module.renderItems(context, client, 8, 18, true);
        check(queue.items.size() == 135 && InventoryHud.getLastSubmittedItems() == 0
                        && InventoryHud.getLastResolvedItemModels() == 0,
                "FULL-to-EMPTY immediately stops model/submission work within the same HUD tick");
        check(inventory.getStack(36).isOf(Items.DIAMOND_BOOTS) && inventory.getStack(40).isOf(Items.TOTEM_OF_UNDYING),
                "the shared workload leaves independently configured equipment/offhand untouched");
        client.player = null;
        InventoryHud.refreshSnapshotIfStale(client);
        check(java.util.Arrays.stream(InventoryHud.getSnapshotStacks()).allMatch(ItemStack::isEmpty),
                "legacy snapshot consumers also clear immediately after disconnect");
    }

    private static final class CountingModels extends ItemModelManager {
        private List<ItemRenderState> states;
        private int frame;
        private CountingModels() { super(null); }

        @Override public void clearAndUpdate(ItemRenderState state, ItemStack stack, ItemDisplayContext display,
                                             World world, HeldItemContext user, int seed) {
            check(display == ItemDisplayContext.GUI && world == null && user instanceof ClientPlayerEntity && seed == 0,
                    "the native GUI model call retains vanilla world/user/display/seed arguments");
            check(((List<?>) ((KeyedItemRenderState) state).getModelKey()).isEmpty(),
                    "a model resolve always starts with a fresh empty model key");
            state.addModelKey(frame);
            state.markAnimated();
            states.add(state);
        }
    }

    private static final class CountingQueue extends GuiRenderState {
        private final List<ItemGuiElementRenderState> items = new ArrayList<>();
        @Override public void addItem(ItemGuiElementRenderState state) {
            super.addItem(state);
            items.add(state);
        }
    }

    private static final class CountingContext extends DrawContext {
        private Matrix3x2fStack pose;
        private List<ItemStack> overlays;
        private CountingContext() { super(null, null, 0, 0); }
        @Override public Matrix3x2fStack getMatrices() { return pose; }
        @Override public void drawStackOverlay(TextRenderer renderer, ItemStack stack, int x, int y) { overlays.add(stack); }
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Object unsafe = field(unsafeType, "theUnsafe").get(null);
        return type.cast(unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe, type));
    }

    private static void allocationBudget(ThreadMXBean bean, String label, List<ItemStack> main) {
        InventoryHudItems items = new InventoryHudItems();
        ItemCooldownManager cooldowns = new ItemCooldownManager();
        for (int i = 0; i < 20_000; i++) { items.refresh(main); items.refreshOverlays(cooldowns); }
        long copies = items.snapshotCopies;
        long revision = items.revision;
        long thread = Thread.currentThread().threadId();
        int iterations = 40_000;
        long allocatedBefore = bean.getThreadAllocatedBytes(thread);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) { items.refresh(main); items.refreshOverlays(cooldowns); }
        long elapsed = System.nanoTime() - start;
        long allocated = bean.getThreadAllocatedBytes(thread) - allocatedBefore;
        check(items.snapshotCopies == copies && items.revision == revision,
                "steady " + label + " never clones or rebuilds signatures");
        check(allocated <= 4096, "steady " + label + " refresh/overlay checks have no per-frame allocation: " + allocated);
        System.out.println("Inventory HUD CPU budget " + label + ": " + allocated + " bytes / " + iterations
                + " refreshes; " + elapsed / iterations + " ns/refresh; copies=" + copies);
    }

    private static List<ItemStack> emptyMain() {
        return new ArrayList<>(Collections.nCopies(36, ItemStack.EMPTY));
    }

    private static List<ItemStack> fullMain(ItemStack template) {
        List<ItemStack> main = emptyMain();
        for (int i = 0; i < 36; i++) main.set(i, template.copy());
        return main;
    }

    private static ClassNode read(Class<?> type) throws Exception {
        try (InputStream input = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            if (input == null) throw new AssertionError("Missing class: " + type.getName());
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    private static MethodNode method(ClassNode type, String name) {
        return type.methods.stream().filter(value -> value.name.equals(name)).findFirst().orElseThrow();
    }

    private static long calls(MethodNode method, String name) {
        long count = 0;
        for (AbstractInsnNode instruction : method.instructions) if (instruction instanceof MethodInsnNode call && call.name.equals(name)) count++;
        return count;
    }

    private static long allocations(MethodNode method, String name) {
        long count = 0;
        for (AbstractInsnNode instruction : method.instructions) if (instruction instanceof TypeInsnNode type
                && type.getOpcode() == Opcodes.NEW && type.desc.equals(name)) count++;
        return count;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
