package vorga.phazeclient.implement.features.modules.other;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerSkinType;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.AssetInfo;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Native deferred GUI states and real voxel output, with no screenshot timing dependence. */
public final class ModuleRenderParityClientTest implements FabricClientGameTest {
    private static int checks;
    private static final Identifier SKIN = Identifier.of("phaze", "tests/voxel-parity");

    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        context.runOnClient(client -> {
            checkPreview(client);
            checkSkins();
        });
        System.out.println("Module render parity client checks passed: " + checks);
    }

    private static void checkPreview(MinecraftClient client) {
        Screen previous = client.currentScreen;
        try {
            client.setScreen(new Screen(Text.literal("Shulker render-state checks")) {});
            ItemStack diamonds = new ItemStack(Items.DIAMOND, 12);
            ItemStack named = diamonds.copy();
            named.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Separate model input"));
            ContainerComponent container = ContainerComponent.fromStacks(List.of(diamonds, diamonds.copy(), named,
                    new ItemStack(Items.CLOCK), new ItemStack(Items.CLOCK)));
            ItemStack hovered = new ItemStack(Items.SHULKER_BOX);
            List<ItemGuiElementRenderState> first = preview(client, container, hovered);
            check(first.size() == 5, "Native compositor receives every preview item");
            check(first.get(0).state() == first.get(1).state(), "Equal stacks share one resolved keyed state");
            check(first.get(0).state() != first.get(2).state(), "Different components have distinct model inputs");
            check(first.get(3).state() == first.get(4).state(), "Animated equal stacks also share within the submission");
            Object firstKey = first.get(0).state().getModelKey();
            List<?> firstKeySnapshot = List.copyOf((List<?>) firstKey);
            List<ItemGuiElementRenderState> second = preview(client, container, hovered);
            check(first.get(0).state() != second.get(0).state(), "Queued states are never reused in a later submission");
            check(first.get(3).state() != second.get(3).state(), "Clocks resolve a fresh live state each invocation");
            check(first.get(0).state().getModelKey() == firstKey && firstKey.equals(firstKeySnapshot),
                    "Later submissions cannot mutate keys already owned by the compositor");
            check(second.get(0).state().getModelKey().equals(firstKeySnapshot),
                    "Fresh keyed states do not accumulate model keys between frames");
            ContainerComponent changed = ContainerComponent.fromStacks(List.of(new ItemStack(Items.STONE)));
            List<ItemGuiElementRenderState> replacement = preview(client, changed, hovered);
            check(replacement.size() == 1 && replacement.getFirst().state() != second.getFirst().state(),
                    "Changing a container drops old per-slot states immediately");
            check(first.get(0).state().getModelKey().equals(firstKeySnapshot),
                    "A changed container cannot clear a previously queued model");
            check(preview(client, ContainerComponent.DEFAULT, hovered).isEmpty(), "An empty shulker submits no item states");
            List<ItemStack> normal = new ArrayList<>();
            List<ItemStack> enchanted = new ArrayList<>();
            List<ItemStack> distinct = new ArrayList<>();
            for (int slot = 0; slot < 27; slot++) {
                normal.add(new ItemStack(Items.DIAMOND, 64));
                ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
                sword.set(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
                sword.setDamage(73);
                enchanted.add(sword);
                ItemStack uniqueSword = sword.copy();
                uniqueSword.setDamage(74 + slot);
                distinct.add(uniqueSword);
            }
            List<ItemGuiElementRenderState> fullNormal = preview(client, ContainerComponent.fromStacks(normal), hovered);
            check(fullNormal.size() == 27 && distinctStates(fullNormal) == 1,
                    "Full normal27 uses one live resolution while submitting all 27 item icons/counts");
            ContainerComponent glintContainer = ContainerComponent.fromStacks(enchanted);
            List<ItemGuiElementRenderState> fullEnchanted = preview(client, glintContainer, hovered);
            check(fullEnchanted.size() == 27 && distinctStates(fullEnchanted) == 1,
                    "Full enchanted27 shares one live native state without merging slots");
            check(fullEnchanted.stream().allMatch(item -> item.state().isAnimated()),
                    "Native glint retains its animated atlas path for every enchanted slot");
            List<ItemGuiElementRenderState> enchantedAgain = preview(client, glintContainer, hovered);
            check(fullEnchanted.getFirst().state() != enchantedAgain.getFirst().state()
                            && enchantedAgain.stream().allMatch(item -> item.state().isAnimated()),
                    "The next invocation retains live animated glint on a fresh deferred state");
            check(distinctStates(preview(client, ContainerComponent.fromStacks(distinct), hovered)) == 27,
                    "Different damage components receive all 27 distinct native model inputs");
        } finally {
            client.setScreen(previous);
        }
    }

    private static int distinctStates(List<ItemGuiElementRenderState> items) {
        Map<Object, Boolean> states = new IdentityHashMap<>();
        for (ItemGuiElementRenderState item : items) states.put(item.state(), true);
        return states.size();
    }

    private static List<ItemGuiElementRenderState> preview(MinecraftClient client, ContainerComponent container,
                                                           ItemStack hovered) {
        GuiRenderState gui = new GuiRenderState();
        ShulkerPreview.getInstance().renderPreview(new DrawContext(client, gui, 20, 40), 20, 40, container, hovered);
        List<ItemGuiElementRenderState> items = itemsInSlotOrder(gui);
        List<ItemStack> expected = container.streamNonEmpty().limit(27).toList();
        check(items.size() == expected.size(), "Every non-empty preview slot is submitted exactly once");
        List<String> countTexts = new ArrayList<>();
        gui.forEachTextElement(text -> {
            StringBuilder label = new StringBuilder();
            text.orderedText.accept((index, style, codepoint) -> { label.appendCodePoint(codepoint); return true; });
            countTexts.add(label.toString());
        });
        countTexts.sort(Comparator.naturalOrder());
        check(countTexts.equals(expected.stream().filter(stack -> stack.getCount() != 1)
                        .map(stack -> Integer.toString(stack.getCount())).sorted().toList()),
                "Every stack count retains its own native text overlay");
        for (int slot = 0; slot < items.size(); slot++) {
            check(items.get(slot).name().equals(expected.get(slot).getItem().getName().toString()),
                    "Slot " + slot + " contains the expected item");
            for (int previous = 0; previous < slot; previous++) {
                check((items.get(slot).state() == items.get(previous).state())
                                == ItemStack.areEqual(expected.get(slot), expected.get(previous)),
                        "Slots " + previous + " and " + slot + " share a state exactly when their stacks are equal");
            }
        }
        return items;
    }

    private static List<ItemGuiElementRenderState> itemsInSlotOrder(GuiRenderState gui) {
        List<ItemGuiElementRenderState> items = new ArrayList<>();
        gui.forEachItemElement(items::add);
        // Native traversal visits compositing layers, not submission order. Count text
        // overlaps can lift individual slots into later layers; identify slots by position.
        items.sort(Comparator.comparingInt(ItemGuiElementRenderState::y)
                .thenComparingInt(ItemGuiElementRenderState::x));
        if (!items.isEmpty()) {
            int originX = items.getFirst().x(), originY = items.getFirst().y();
            for (int slot = 0; slot < items.size(); slot++) {
                check(items.get(slot).x() == originX + slot % 9 * 18
                                && items.get(slot).y() == originY + slot / 9 * 18,
                        "Preview slot " + slot + " has a unique grid position");
            }
        }
        return items;
    }

    private static void checkSkins() {
        ThreeDSkins module = ThreeDSkins.getInstance();
        boolean enabled = module.isState(), others = module.showOthers.isValue();
        boolean hat = module.hat3D.isValue(), jacket = module.jacket3D.isValue();
        boolean sleeves = module.sleeves3D.isValue(), pants = module.pants3D.isValue();
        try {
            module.setStateSilent(true);
            check(module.isEnabled(), "3D Skins fixture enables the module without requiring a world");
            module.showOthers.setValue(true);
            module.hat3D.setValue(true);
            module.jacket3D.setValue(true);
            module.sleeves3D.setValue(true);
            module.pants3D.setValue(true);
            try (NativeImage image = new NativeImage(64, 64, true)) {
                image.fillRect(0, 0, 64, 64, 0xFFFFFFFF);
                ThreeDSkinsVoxelizer.capture(SKIN, image);
            }
            var baked = ThreeDSkinsVoxelizer.get(SKIN);
            check(baked != null && !baked.hat.isEmpty() && !baked.jacket.isEmpty()
                            && !baked.leftSleeveWide.isEmpty() && !baked.rightSleeveWide.isEmpty()
                            && !baked.leftPants.isEmpty() && !baked.rightPants.isEmpty(),
                    "Fixture captures every voxel layer before closing the native image");
            PlayerEntityModel model = new PlayerEntityModel(TexturedModelData.of(
                    PlayerEntityModel.getTexturedModelData(Dilation.NONE, false), 64, 64).createModel(), false);
            ProbeProvider normal = render(model, state(false, false, false, 0));
            ProbeConsumer cutout = normal.buffers.get(RenderLayers.entityCutoutNoCull(SKIN));
            check(normal.buffers.size() == 1 && cutout != null && cutout.vertices > 0,
                    "Ordinary 3D skins render only in the cutout pipeline");
            check(cutout.colors.stream().allMatch(color -> color == 0xFFFFFFFF), "Normal skin vertices remain opaque");

            ProbeProvider ghost = render(model, state(true, false, false, 0));
            ProbeConsumer translucent = ghost.buffers.get(RenderLayers.itemEntityTranslucentCull(SKIN));
            check(ghost.buffers.size() == 1 && translucent != null && translucent.vertices == cutout.vertices,
                    "Visible invisible players keep all voxels in the native translucent layer");
            check(translucent.colors.stream().allMatch(color -> color == 0x26FFFFFF), "Ghost alpha matches vanilla");
            check(render(model, state(true, true, false, 0)).buffers.isEmpty(), "Fully hidden players emit no voxel vertices");

            PlayerEntityRenderState spectator = state(false, false, true, 0);
            ProbeProvider headOnly = render(model, spectator);
            int headVertices = headOnly.buffers.get(RenderLayers.entityCutoutNoCull(SKIN)).vertices;
            check(headVertices == ThreeDSkinsVoxelizer.get(SKIN).hat.size() * 4,
                    "Spectators draw exactly the voxel hat, without torso or limbs");
            check(spectator.jacketVisible && spectator.leftSleeveVisible && spectator.rightSleeveVisible
                            && spectator.leftPantsLegVisible && spectator.rightPantsLegVisible,
                    "Spectator body flags are not unnecessarily changed");

            int outlineColor = 0xFF26A3E8;
            ProbeProvider outlinedInvisible = render(model, state(true, true, false, outlineColor));
            ProbeConsumer outline = outlinedInvisible.buffers.get(RenderLayers.outlineNoCull(SKIN));
            check(outlinedInvisible.buffers.size() == 1 && outline != null && outline.vertices == cutout.vertices,
                    "Invisible glowing players draw their complete voxel outline only");
            check(outline.colors.stream().allMatch(color -> color == outlineColor), "Outline uses the entity's team color");
            ProbeProvider outlinedVisible = render(model, state(false, false, false, outlineColor));
            check(outlinedVisible.buffers.size() == 2
                            && outlinedVisible.buffers.get(RenderLayers.outlineNoCull(SKIN)).vertices == cutout.vertices,
                    "Visible glowing players submit the extra outline required by deferred custom rendering");
            ProbeProvider outlinedGhost = render(model, state(true, false, false, outlineColor));
            check(outlinedGhost.buffers.containsKey(RenderLayers.itemEntityTranslucentCull(SKIN))
                            && outlinedGhost.buffers.containsKey(RenderLayers.outlineNoCull(SKIN)),
                    "Ghost players can retain their colored glowing outline");
        } finally {
            module.hat3D.setValue(hat);
            module.jacket3D.setValue(jacket);
            module.sleeves3D.setValue(sleeves);
            module.pants3D.setValue(pants);
            module.showOthers.setValue(others);
            module.setStateSilent(enabled);
        }
    }

    private static PlayerEntityRenderState state(boolean invisible, boolean hidden, boolean spectator, int outline) {
        PlayerEntityRenderState state = new PlayerEntityRenderState();
        var player = MinecraftClient.getInstance().player;
        if (player != null) state.id = player.getId();
        AssetInfo.TextureAsset asset = new AssetInfo.TextureAsset() {
            @Override public Identifier id() { return SKIN; }
            @Override public Identifier texturePath() { return SKIN; }
        };
        state.skinTextures = new SkinTextures(asset, null, null, PlayerSkinType.WIDE, false);
        state.pose = EntityPose.STANDING;
        state.baseScale = state.ageScale = 1.0F;
        state.invisible = invisible;
        state.invisibleToPlayer = hidden;
        state.spectator = spectator;
        state.outlineColor = outline;
        state.hatVisible = state.jacketVisible = state.leftSleeveVisible = state.rightSleeveVisible = true;
        state.leftPantsLegVisible = state.rightPantsLegVisible = true;
        return state;
    }

    private static ProbeProvider render(PlayerEntityModel model, PlayerEntityRenderState state) {
        ProbeProvider provider = new ProbeProvider();
        ThreeDSkinsHelper.preRender(state);
        ThreeDSkinsHelper.postRender(model, state, new MatrixStack(), provider, 15728880, OverlayTexture.DEFAULT_UV);
        return provider;
    }

    private static final class ProbeProvider implements VertexConsumerProvider {
        private final Map<RenderLayer, ProbeConsumer> buffers = new IdentityHashMap<>();
        @Override public VertexConsumer getBuffer(RenderLayer layer) {
            return buffers.computeIfAbsent(layer, ignored -> new ProbeConsumer());
        }
    }

    private static final class ProbeConsumer implements VertexConsumer {
        private int vertices;
        private final List<Integer> colors = new ArrayList<>();
        @Override public VertexConsumer vertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer color(int red, int green, int blue, int alpha) {
            return color(alpha << 24 | red << 16 | green << 8 | blue);
        }
        @Override public VertexConsumer color(int argb) { colors.add(argb); return this; }
        @Override public VertexConsumer texture(float u, float v) { return this; }
        @Override public VertexConsumer overlay(int u, int v) { return this; }
        @Override public VertexConsumer light(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public VertexConsumer lineWidth(float width) { return this; }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
