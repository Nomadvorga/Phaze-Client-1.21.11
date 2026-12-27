package vorga.phazeclient.implement.features.modules.appearance;

import vorga.phazeclient.implement.features.modules.inventory.ShulkerPreview;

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
import net.minecraft.client.texture.NativeImageBackedTexture;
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

public final class ModuleRenderParityClientTest implements FabricClientGameTest {
    private static int checks;
    private static final Identifier SKIN = Identifier.of("phaze", "tests/voxel-parity");

    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        context.runOnClient(client -> {
            checkPreview(client);
            checkSkins();
            ThreeDSkinsGpuParity.run();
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
            List<ItemGuiElementRenderState> sparse = preview(client,
                    ContainerComponent.fromStacks(List.of(diamonds, ItemStack.EMPTY, diamonds.copy())), hovered);
            check(sparse.size() == 2 && sparse.get(1).x() - sparse.get(0).x() == 36,
                    "Empty slots retain their place in the shulker grid");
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
        List<ItemGuiElementRenderState> items = itemsInSlotOrder(gui, container);
        List<ItemStack> expected = container.streamNonEmpty().limit(27).toList();
        check(items.size() == expected.size(), "Every non-empty preview slot is submitted exactly once");
        List<String> countTexts = new ArrayList<>();
        gui.forEachTextElement(text -> {
            StringBuilder label = new StringBuilder();
            text.orderedText.accept((index, style, codepoint) -> { label.appendCodePoint(codepoint); return true; });
            countTexts.add(label.toString());
        });
        check(countTexts.remove(hovered.getName().getString()), "The shulker title is drawn once");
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

    private static List<ItemGuiElementRenderState> itemsInSlotOrder(GuiRenderState gui, ContainerComponent container) {
        List<ItemGuiElementRenderState> items = new ArrayList<>();
        gui.forEachItemElement(items::add);
        items.sort(Comparator.comparingInt(ItemGuiElementRenderState::y)
                .thenComparingInt(ItemGuiElementRenderState::x));
        List<ItemStack> slots = container.stream().limit(27).toList();
        int originX = 0, originY = 0, drawn = 0;
        for (int slot = 0; slot < slots.size(); slot++) {
            if (slots.get(slot).isEmpty()) continue;
            check(drawn < items.size(), "Missing preview item at slot " + slot);
            ItemGuiElementRenderState item = items.get(drawn++);
            int dx = slot % 9 * 18, dy = slot / 9 * 18;
            if (drawn == 1) {
                originX = item.x() - dx;
                originY = item.y() - dy;
            }
            check(item.x() == originX + dx && item.y() == originY + dy,
                    "Preview slot " + slot + " has a unique grid position");
        }
        check(items.size() == drawn, "No preview items outside occupied slots");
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
            checkSkinCache(module);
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
            ProbeConsumer cutout = normal.buffers.get(RenderLayers.entityTranslucent(SKIN));
            check(normal.buffers.size() == 1 && cutout != null && cutout.vertices > 0,
                    "Ordinary 3D skins retain the reference translucent pipeline");
            check(cutout.colors.stream().allMatch(color -> color == 0xFFFFFFFF), "Normal skin vertices remain opaque");
            check(!RenderLayers.entityTranslucent(SKIN).getRenderPipeline().isCull(),
                    "Ordinary overlays retain native two-sided faces");

            ProbeProvider ghost = render(model, state(true, false, false, 0));
            ProbeConsumer translucent = ghost.buffers.get(RenderLayers.itemEntityTranslucentCull(SKIN));
            check(ghost.buffers.size() == 1 && translucent != null && translucent.vertices == cutout.vertices,
                    "Visible invisible players keep all voxels in the native translucent layer");
            check(translucent.colors.stream().allMatch(color -> color == 0x26FFFFFF), "Ghost alpha matches vanilla");
            check(RenderLayers.itemEntityTranslucentCull(SKIN).getRenderPipeline().isCull(),
                    "Ghost overlays retain the original native translucent culling rule");
            check(render(model, state(true, true, false, 0)).buffers.isEmpty(), "Fully hidden players emit no voxel vertices");

            PlayerEntityRenderState spectator = state(false, false, true, 0);
            ProbeProvider headOnly = render(model, spectator);
            int headVertices = headOnly.buffers.get(RenderLayers.entityTranslucent(SKIN)).vertices;
            check(headVertices == ThreeDSkinsVoxelizer.get(SKIN).hat.size() * 4,
                    "Spectators draw exactly the voxel hat, without torso or limbs");
            check(spectator.jacketVisible && spectator.leftSleeveVisible && spectator.rightSleeveVisible
                            && spectator.leftPantsLegVisible && spectator.rightPantsLegVisible,
                    "Spectator body flags are not unnecessarily changed");

            int outlineColor = 0xFF26A3E8;
            ProbeProvider outlinedInvisible = render(model, state(true, true, false, outlineColor));
            ProbeConsumer outline = outlinedInvisible.buffers.get(RenderLayers.outlineNoCull(SKIN));
            check(outlinedInvisible.buffers.size() == 1 && outline != null && outline.vertices == cutout.vertices * 2,
                    "Invisible glowing players retain vanilla's primary and team-color outline passes");
            check(outline.colors.subList(0, cutout.vertices).stream().allMatch(color -> color == -1)
                            && outline.colors.subList(cutout.vertices, outline.colors.size()).stream().allMatch(color -> color == outlineColor),
                    "Primary outline tint and explicit team color match vanilla");
            check(!RenderLayers.outlineNoCull(SKIN).getRenderPipeline().isCull(), "Outlines retain native two-sided coverage");
            ProbeProvider outlinedVisible = render(model, state(false, false, false, outlineColor));
            check(outlinedVisible.buffers.size() == 2
                            && outlinedVisible.buffers.get(RenderLayers.outlineNoCull(SKIN)).vertices == cutout.vertices,
                    "Visible glowing players submit the extra outline required by deferred custom rendering");
            ProbeProvider outlinedGhost = render(model, state(true, false, false, outlineColor));
            check(outlinedGhost.buffers.containsKey(RenderLayers.itemEntityTranslucentCull(SKIN))
                            && outlinedGhost.buffers.containsKey(RenderLayers.itemEntityTranslucentCull(SKIN).getAffectedOutline().orElseThrow()),
                    "Ghost outline inherits the native translucent layer's culling");
            checkDeferredSkins(model);
            for (boolean slim : new boolean[]{false, true}) {
                PlayerEntityModel posedModel = new PlayerEntityModel(TexturedModelData.of(
                        PlayerEntityModel.getTexturedModelData(Dilation.NONE, slim), 64, 64).createModel(), slim);
                for (int pose = 0; pose < 4; pose++) {
                    PlayerEntityRenderState posed = state(false, false, false, 0);
                    posed.skinTextures = new SkinTextures(posed.skinTextures.body(), null, null,
                            slim ? PlayerSkinType.SLIM : PlayerSkinType.WIDE, false);
                    posed.isInSneakingPose = pose == 1;
                    posed.isSwimming = pose == 2;
                    posed.isGliding = pose == 3;
                    posed.leaningPitch = pose == 2 ? 1f : 0f;
                    ProbeProvider posedOutput = render(posedModel, posed);
                    var geometry = ThreeDSkinsVoxelizer.get(SKIN);
                    int expected = 4 * (geometry.hat.size() + geometry.jacket.size() + geometry.leftPants.size()
                            + geometry.rightPants.size() + (slim ? geometry.leftSleeveSlim.size() + geometry.rightSleeveSlim.size()
                            : geometry.leftSleeveWide.size() + geometry.rightSleeveWide.size()));
                    check(posedOutput.buffers.get(RenderLayers.entityTranslucent(SKIN)).vertices == expected,
                            "Every voxel survives wide/slim standing/crouch/swim/glide poses");
                }
            }
            PlayerEntityRenderState toggled = state(false, false, false, 0);
            toggled.hatVisible = false;
            toggled.leftSleeveVisible = false;
            toggled.rightPantsLegVisible = false;
            int toggledVertices = render(model, toggled).buffers.get(RenderLayers.entityTranslucent(SKIN)).vertices;
            check(toggledVertices == cutout.vertices - 4 * (baked.hat.size() + baked.leftSleeveWide.size() + baked.rightPants.size()),
                    "Player skin-part choices remove only their selected voxel layers");
            module.hat3D.setValue(false);
            PlayerEntityRenderState flatHat = state(false, false, false, 0);
            check(render(model, flatHat).buffers.get(RenderLayers.entityTranslucent(SKIN)).vertices
                            == cutout.vertices - baked.hat.size() * 4 && flatHat.hatVisible,
                    "Disabled part settings preserve the vanilla flat layer and all other voxels");
            module.hat3D.setValue(true);
        } finally {
            module.hat3D.setValue(hat);
            module.jacket3D.setValue(jacket);
            module.sleeves3D.setValue(sleeves);
            module.pants3D.setValue(pants);
            module.showOthers.setValue(others);
            module.setStateSilent(enabled);
        }
    }

    private static void checkSkinCache(ThreeDSkins module) {
        float depth = module.voxelThickness.getValue();
        Identifier cacheSkin = Identifier.of("phaze", "tests/voxel-cache");
        try (NativeImage image = new NativeImage(64, 64, true)) {
            image.fillRect(0, 0, 64, 64, 0xFF103060);
            ThreeDSkinsVoxelizer.capture(cacheSkin, image);
            var first = ThreeDSkinsVoxelizer.get(cacheSkin);
            image.fillRect(0, 0, 64, 64, 0x7FEEA010);
            ThreeDSkinsVoxelizer.capture(cacheSkin, image);
            check(ThreeDSkinsVoxelizer.get(cacheSkin) != first,
                    "Opaque-to-partial alpha changes invalidate the wall-culling source");
            first = ThreeDSkinsVoxelizer.get(cacheSkin);
            image.fillRect(0, 0, 64, 64, 0x01AA0010);
            ThreeDSkinsVoxelizer.capture(cacheSkin, image);
            check(ThreeDSkinsVoxelizer.get(cacheSkin) == first, "RGB and partial-alpha changes reuse equivalent geometry");
            for (int skin = 0; skin < 256; skin++) {
                Identifier id = Identifier.of("phaze", "tests/crowd-cache-" + skin);
                ThreeDSkinsVoxelizer.capture(id, image);
                check(ThreeDSkinsVoxelizer.get(id) == first, "Equal alpha masks share immutable geometry across skin IDs");
            }
            check(ThreeDSkinsVoxelizer.get(cacheSkin) == first,
                    "A crowd exceeding the old 128-source limit retains downloaded alpha masks");
            ThreeDSkinsVoxelizer.BakedSkinLayers firstUnique = null;
            for (int skin = 0; skin < 256; skin++) {
                image.fillRect(0, 0, 64, 64, 0);
                image.setColorArgb(32 + skin % 32, 8 + skin / 32, 0xFFFFFFFF);
                Identifier id = Identifier.of("phaze", "tests/unique-crowd-cache-" + skin);
                ThreeDSkinsVoxelizer.capture(id, image);
                var unique = ThreeDSkinsVoxelizer.get(id);
                if (skin == 0) firstUnique = unique;
                check(unique.hasAny(), "Every distinct crowd skin keeps its real overlay geometry");
            }
            check(ThreeDSkinsVoxelizer.get(Identifier.of("phaze", "tests/unique-crowd-cache-0")) == firstUnique,
                    "A 256-shape crowd under the mesh memory budget does not rebake every frame");
            image.fillRect(0, 0, 64, 64, 0x0EFFFFFF);
            ThreeDSkinsVoxelizer.capture(cacheSkin, image);
            var empty = ThreeDSkinsVoxelizer.get(cacheSkin);
            check(empty.hasAny() && empty == first, "Alpha 14 retains reference voxel geometry and shares partial-alpha masks");
            image.fillRect(0, 0, 64, 64, 0);
            ThreeDSkinsVoxelizer.capture(cacheSkin, image);
            var transparent = ThreeDSkinsVoxelizer.get(cacheSkin);
            check(!transparent.hasAny() && ThreeDSkinsVoxelizer.get(cacheSkin) == transparent, "Fully transparent sources have cached empty visibility");
            image.fillRect(0, 0, 64, 64, 0x0FFFFFFF);
            ThreeDSkinsVoxelizer.capture(cacheSkin, image);
            check(ThreeDSkinsVoxelizer.get(cacheSkin) == first, "Alpha 15 restores the exact occupancy geometry");
            MatrixStack beforeDepth = new MatrixStack();
            SkinLayerPose.apply(beforeDepth, SkinLayerPose.HEAD, false, false);
            ProbeConsumer before = new ProbeConsumer();
            first.hat.render(beforeDepth.peek(), before, 15728880, 655360, -1);
            module.voxelThickness.setValue(depth < .8f ? 1.1f : .3f);
            var changed = ThreeDSkinsVoxelizer.get(cacheSkin);
            check(changed == first, "Changing depth reuses topology without rebaking any geometry");
            MatrixStack afterDepth = new MatrixStack();
            SkinLayerPose.apply(afterDepth, SkinLayerPose.HEAD, false, false);
            ProbeConsumer after = new ProbeConsumer();
            changed.hat.render(afterDepth.peek(), after, 15728880, 655360, -1);
            check(before.signature != after.signature, "Depth changes the submitted coordinates through the captured pose");
            check(ThreeDSkinsVoxelizer.get(Identifier.of("phaze", "tests/crowd-cache-0")) == changed,
                    "All skin IDs resolve the updated depth consistently");
        } finally {
            module.voxelThickness.setValue(depth);
        }
        try (NativeImage rgb = new NativeImage(NativeImage.Format.RGB, 64, 64, true);
             NativeImage valid = new NativeImage(64, 64, true)) {
            ThreeDSkinsVoxelizer.capture(cacheSkin, rgb);
            check(ThreeDSkinsVoxelizer.get(cacheSkin) == null, "RGB-only replacements invalidate stale alpha masks");
            ThreeDSkinsVoxelizer.capture(cacheSkin, valid);
            check(ThreeDSkinsVoxelizer.get(cacheSkin) != null, "a new RGBA capture immediately recovers from a bad source");
        }
        try (NativeImage unsupported = new NativeImage(32, 32, true)) {
            ThreeDSkinsVoxelizer.capture(cacheSkin, unsupported);
            check(ThreeDSkinsVoxelizer.get(cacheSkin) == null, "An unsupported replacement cannot retain stale geometry");
        }
        Identifier lateSkin = Identifier.of("phaze", "tests/voxel-late-dynamic");
        check(ThreeDSkinsVoxelizer.get(lateSkin) == null, "A missing skin enters resource retry throttling");
        NativeImage lateImage = new NativeImage(64, 64, true);
        lateImage.fillRect(0, 0, 64, 64, 0xFFFFFFFF);
        var textures = MinecraftClient.getInstance().getTextureManager();
        textures.registerTexture(lateSkin, new NativeImageBackedTexture(() -> "3D Skins late image fixture", lateImage));
        try {
            var late = ThreeDSkinsVoxelizer.get(lateSkin);
            check(late != null && late.hasAny(), "New client-owned images render immediately despite an earlier miss");
            check(lateImage.getWidth() == 64 && lateImage.getColorArgb(0, 0) == 0xFFFFFFFF,
                    "Voxel capture preserves texture-manager ownership of the live native image");
        } finally {
            textures.destroyTexture(lateSkin);
        }
    }

    private static void checkDeferredSkins(PlayerEntityModel model) {
        int outlineColor = 0xFF26A3E8;
        ProbeProvider expected = render(model, state(true, false, false, outlineColor));
        ThreeDSkinsReference.Queue queue = new ThreeDSkinsReference.Queue();
        MatrixStack matrices = new MatrixStack();
        PlayerEntityRenderState submitted = state(true, false, false, outlineColor);
        ThreeDSkinsHelper.preRender(submitted);
        model.setAngles(submitted);
        ThreeDSkinsHelper.submit(model, submitted, matrices, queue.api, 15728880, OverlayTexture.DEFAULT_UV);
        check(queue.size() == 2, "A deferred ghost with glow submits exactly its two native layers");
        matrices.translate(100, 100, 100);
        model.head.pitch = 1.2f;
        model.body.yaw = -.7f;
        submitted.outlineColor = 0xFFFF0000;
        ThreeDSkinsVoxelizer.clearCache();
        render(model, state(false, false, true, 0));
        ProbeProvider actual = new ProbeProvider();
        queue.replay(actual);
        check(actual.buffers.size() == expected.buffers.size(), "Deferred render retains its original layer selection");
        expected.buffers.forEach((layer, before) -> {
            ProbeConsumer after = actual.buffers.get(layer);
            check(after != null && after.vertices == before.vertices && after.signature == before.signature,
                    "Queued mesh/pose/color/light/overlay/normal/UV output survives cache, model and state mutations");
        });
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
        model.setAngles(state);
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
        private long signature = 0xcbf29ce484222325L;
        private final List<Integer> colors = new ArrayList<>();
        @Override public VertexConsumer vertex(float x, float y, float z) {
            vertices++; mix(Float.floatToRawIntBits(x)); mix(Float.floatToRawIntBits(y)); mix(Float.floatToRawIntBits(z)); return this;
        }
        @Override public VertexConsumer color(int red, int green, int blue, int alpha) {
            return color(alpha << 24 | red << 16 | green << 8 | blue);
        }
        @Override public VertexConsumer color(int argb) { colors.add(argb); mix(argb); return this; }
        @Override public VertexConsumer texture(float u, float v) { mix(Float.floatToRawIntBits(u)); mix(Float.floatToRawIntBits(v)); return this; }
        @Override public VertexConsumer overlay(int u, int v) { mix(u); mix(v); return this; }
        @Override public VertexConsumer light(int u, int v) { mix(u); mix(v); return this; }
        @Override public VertexConsumer normal(float x, float y, float z) {
            mix(Float.floatToRawIntBits(x)); mix(Float.floatToRawIntBits(y)); mix(Float.floatToRawIntBits(z)); return this;
        }
        @Override public VertexConsumer lineWidth(float width) { return this; }
        private void mix(int value) { signature = (signature ^ value) * 0x100000001b3L; }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
