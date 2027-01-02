package vorga.phazeclient.implement.features.modules.hud;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import vorga.phazeclient.implement.hud.HudStateProbe;
import vorga.phazeclient.implement.hud.HudTextDrawClientProbe;
import vorga.phazeclient.implement.hud.PaperDollRenderer;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.world.Difficulty;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.draw.ScreenBlit;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudAnimationRefreshClock;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCachedTransform;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.hud.Render2DState;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.config.ConfigManager;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.graphics.Animations;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.ScaleSnapOverlay;
import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;
import vorga.phazeclient.testsupport.ClientGpu;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.CRC32;

public final class HudEditorClientTest implements FabricClientGameTest {
    private static int checks;

    @Override
    public void runTest(ClientGameTestContext context) {
        checks = 0;
        context.waitFor(client -> client.getOverlay() == null);
        SavedState saved = context.computeOnClient(client -> {
            check(System.getProperty("fabric.client.gametest") != null && client.world == null
                            && client.runDirectory.toPath().toAbsolutePath().normalize().getParent().getFileName().equals(Path.of("build")),
                    "HUD editor checks require an isolated build/ runner");
            return SavedState.capture(client);
        });
        TestSingleplayerContext world = null;
        boolean callbacks = Boolean.getBoolean("phaze.test.hudEditorCallbacks");
        boolean instrumented = context.computeOnClient(client -> (Object) client.mouse instanceof HudEditorInput.ButtonState);
        check(callbacks == instrumented, "Fabric callback fixture must be loaded only for its explicit test run");
        String source = callbacks ? "Fabric callback" : "native";
        try (HudEditorInput mouse = callbacks ? new HudEditorInput.Callbacks() : new NativeMouseInput()) {
            context.runOnClient(client -> {
                prepareNativeDepthState();
                check(GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC) == GL11C.GL_LEQUAL,
                        "fixture synchronizes the native entity depth comparison");
                Setting.setGlobalChangeListener(null);
                Module.setGlobalStateChangeListener(null);
                disableModules();
                client.options.hudHidden = false;
                client.options.pauseOnLostFocus = false;
                client.options.getViewDistance().setValue(2);
                client.options.getGuiScale().setValue(2);
                client.getToastManager().clear();
                if (client.inGameHud.getDebugHud().shouldShowDebugHud()) client.debugHudEntryList.toggleF3Enabled();
                MenuScreen.INSTANCE.closeModuleDetail();
                WindowManager.INSTANCE.clear();
            });
            // The software-rendered loading screen can starve spawn preparation in lockstep tests.
            context.getInput().resizeWindow(480, 270);
            world = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Phaze cached HUD editor integration");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setDifficulty(Difficulty.PEACEFUL);
            }).create();
            context.getInput().resizeWindow(1600, 900);
            world.getClientWorld().waitForChunksRender();
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerManager().getPlayerList().getFirst();
                player.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
                player.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                player.equipStack(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
                player.equipStack(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
                Item[] items = {Items.GOLDEN_APPLE, Items.ENDER_PEARL, Items.TOTEM_OF_UNDYING,
                        Items.DIAMOND, Items.EMERALD, Items.OAK_LOG, Items.IRON_INGOT, Items.APPLE, Items.STONE};
                for (int slot = 9; slot < 36; slot++) player.getInventory().setStack(slot, new ItemStack(items[(slot - 9) % items.length], 16));
                player.currentScreenHandler.sendContentUpdates();
            });
            context.waitFor(client -> client.player != null && client.getOverlay() == null
                    && client.player.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.DIAMOND_HELMET)
                    && client.player.getInventory().getStack(9).isOf(Items.GOLDEN_APPLE));
            context.runOnClient(client -> {
                checkModelLayers(client);
                HudTextDrawClientProbe.verify(client);
                HudEditorProbe.start();
                client.inGameHud.getChatHud().addMessage(Text.literal("LIVE CHAT — never captured in the Phaze HUD texture"));
            });
            List<Target> targets = context.computeOnClient(client -> List.of(
                    new Target(FpsHud.getInstance()),
                    new Target(ArmorHud.getInstance()),
                    new Target(Consumable.getInstance()),
                    new Target(InventoryHud.getInstance()),
                    new Target(PaperDoll.getInstance()),
                    Target.content(ItemTrackerHud.getInstance()),
                    Target.content(DirectionHud.getInstance())));
            regionalCoverage(context);
            chatVisibility(context);
            stationaryClicks(context, mouse);
            for (int guiScale : new int[]{1, 2, 3}) for (Target target : targets) dragAndResize(context, mouse, target, guiScale);
            idleBudgets(context, targets.getFirst());
            backgroundBudgets(context, mouse, targets.getFirst());
            allPanelsOff(context, mouse, targets.getFirst());
            for (Target target : targets) {
                invalidateDuringDrag(context, mouse, target);
                for (String interruption : List.of("screen", "F1", "disable", "guiScale", "framebuffer")) {
                    interrupt(context, mouse, target, interruption);
                }
            }
            context.runOnClient(client -> {
                check(HudEditorProbe.cachedItems > 0 && HudEditorProbe.cachedModels > 0, "real item and entity renderers participated in cache captures");
                check(HudEditorProbe.chatRenders > 0 && HudEditorProbe.capturedChat == 0, "vanilla chat remains live outside both caches");
                check(HudBuffer.activeCaptureTarget == -1 && HudBuffer.getActiveCaptureFramebuffer() == null, "editor leaves no framebuffer redirect behind");
                check(GL11C.glGetError() == GL11C.GL_NO_ERROR, "native editor rendering introduces no GL errors");
            });
        } finally {
            try {
                context.runOnClient(client -> {
                    HudEditorProbe.recording = false;
                    disableModules();
                    client.setScreen(null);
                    MenuScreen.INSTANCE.closeModuleDetail();
                    WindowManager.INSTANCE.clear();
                    ScaleSnapOverlay.hide();
                });
                if (world != null) world.close();
            } finally {
                context.getInput().resizeWindow(saved.width(), saved.height());
                context.runOnClient(client -> saved.restore(client));
            }
        }
        System.out.println("HUD cached editor " + source + " integration PASSED: " + checks
                + " checks; seven input paths at GUI scale 1/2/3, synchronized background layers and interruptions (no game FPS benchmark)");
    }

    private static void stationaryClicks(ClientGameTestContext context, HudEditorInput mouse) {
        Target direction = Target.content(DirectionHud.getInstance());
        configure(context, direction, 2);
        context.runOnClient(client -> {
            CpsHud.getInstance().setStateSilent(false);
            TeamViewHud team = TeamViewHud.getInstance();
            solid(team);
            team.setHudPosition(900, 200, 1600, 900);
            team.setStateSilent(true);
            team.backgroundBlurRadius.setValue(4);
            direction.module().backgroundBlurRadius.setValue(4);
            BatchedHudBuffer.INSTANCE.invalidate();
            render(client, 3);
            check(HudStateProbe.valid(team) && HudStateProbe.valid(direction.module()), "Team View and Direction visible");
        });
        for (Target target : List.of(direction, Target.content(TeamViewHud.getInstance()))) {
            double[] pointer = point(context, target, false);
            context.getInput().setCursorPos(pointer[0], pointer[1]);
            render(context, 2);
            int captures = context.computeOnClient(client -> HudEditorProbe.childCaptures);
            for (int click = 0; click < 5; click++) {
                mouse.hold(context);
                render(context, 2);
                context.runOnClient(client -> check(target.interaction(false) && HudStateProbe.selected() == null,
                        target.label() + ": click owns input without isolating the panel"));
                mouse.release(context);
                render(context, 2);
            }
            context.runOnClient(client -> check(captures == HudEditorProbe.childCaptures,
                    target.label() + ": clicks created no isolated captures"));
        }
    }

    private static void holdAndMove(ClientGameTestContext context, HudEditorInput mouse, double[] pointer) {
        mouse.hold(context);
        render(context, 2);
        context.runOnClient(client -> check(HudStateProbe.selected() == null && transform() == null,
                "stationary press keeps the shared texture"));
        context.getInput().setCursorPos(pointer[0] + 3, pointer[1]);
        render(context, 2);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
    }

    private static void dragAndResize(ClientGameTestContext context, HudEditorInput mouse, Target target, int guiScale) {
        configure(context, target, guiScale);
        double[] pointer = point(context, target, false);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
        holdAndMove(context, mouse, pointer);
        Frozen drag = context.computeOnClient(client -> {
            check(target.interaction(false) && HudStateProbe.selected() == target.module(), target.label() + ": movement starts cached drag");
            check(!CursorManager.ownsCursor(client.currentScreen), "chat HUD dragging leaves the cursor native-owned");
            check(!hasAlpha(HudEditorProbe.batchFramebuffer, bounds(target)), "selected widget is removed from the shared texture");
            check(!hasAlpha(HudEditorProbe.batchFramebuffer, new float[]{0, 720, 420, 180}), "vanilla chat/input rows never enter the shared texture");
            Framebuffer child = HudEditorProbe.childFramebuffer;
            check(hasAlpha(child, bounds(target)), "selected texture contains the actual widget: child="
                    + (child == null ? "null" : child.textureWidth + "x" + child.textureHeight + " anyAlpha="
                    + hasAlpha(child, new float[]{0, 0, child.textureWidth, child.textureHeight}))
                    + " bounds=" + java.util.Arrays.toString(bounds(target)) + pipelineState());
            return Frozen.capture();
        });
        float[] origin = context.computeOnClient(client -> bounds(target));
        for (int step = 1; step <= 3; step++) {
            double dx = 37.25 * step, dy = 29.5 * step;
            context.getInput().setCursorPos(pointer[0] + dx, pointer[1] + dy);
            context.runOnClient(client -> {
                render(client, 3);
                close(bounds(target)[0], origin[0] + (float) dx, target.label() + ": drag keeps its pixel X offset");
                close(bounds(target)[1], origin[1] + (float) dy, target.label() + ": drag keeps its pixel Y offset");
                drag.assertUnchanged();
            });
        }
        if (target.model()) {
            int width = context.computeOnClient(client -> client.getWindow().getWidth());
            for (int edge : new int[]{0, width - 1}) {
                context.getInput().setCursorPos(edge, pointer[1]);
                context.runOnClient(client -> {
                    render(client, 3);
                    float[] box = bounds(target);
                    if (edge == 0) close(box[0], 0, "PaperDoll reaches left edge");
                    else close(box[0] + box[2], width, "PaperDoll reaches right edge");
                });
            }
            context.getInput().setCursorPos(pointer[0], pointer[1]);
            render(context, 3);
        }
        release(context, mouse, target, false);

        pointer = point(context, target, true);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
        holdAndMove(context, mouse, pointer);
        Frozen resize = context.computeOnClient(client -> {
            check(target.interaction(true) && HudStateProbe.selected() == target.module(), target.label() + ": corner starts cached resize");
            check(!CursorManager.ownsCursor(client.currentScreen), "chat HUD resizing leaves the cursor native-owned");
            return Frozen.capture();
        });
        float reference = context.computeOnClient(client -> target.model() ? PaperDoll.BASE_WIDTH
                : target.module() instanceof ArmorHud || target.module() instanceof Consumable
                ? 60 : HudStateProbe.baseWidth(target.module()));
        for (int step = 1; step <= 3; step++) {
            double delta = reference / 3.0 * step * (target.model() ? guiScale : 1);
            float expected = 1 + 0.15F * step;
            context.getInput().setCursorPos(pointer[0] + delta, pointer[1] + delta);
            context.runOnClient(client -> {
                render(client, 3);
                close(target.scale(), expected, target.label() + ": resize preserves its legacy sensitivity");
                float pixelScale = target.scale() * 2 * (target.model() ? guiScale : 1);
                float expectedWidth = target.model() ? PaperDoll.panelWidth(target.scale() * 2) * guiScale
                        : HudStateProbe.baseWidth(target.module()) * pixelScale;
                close(bounds(target)[2], expectedWidth, "live resize updates the snap width");
                close(bounds(target)[3], HudStateProbe.baseHeight(target.module()) * pixelScale, "live resize updates the snap height");
                check(field(ScaleSnapOverlay.class, "valueText", null) != null, "scale readout stays live outside the textures");
                resize.assertUnchanged();
            });
        }
        release(context, mouse, target, true);
        System.out.println("HUD " + (mouse instanceof NativeMouseInput ? "native" : "Fabric callback") + " cached drag/resize PASSED: " + target.label() + ", GUI scale " + guiScale);
    }

    private static void chatVisibility(ClientGameTestContext context) {
        Target armor = context.computeOnClient(client -> new Target(ArmorHud.getInstance()));
        configure(context, armor, 2);
        context.runOnClient(client -> {
            RectHudModule panel = armor.module();
            client.setScreen(null);
            panel.showWhileTyping.setValue(true);
            render(client, 2);
            check(HudStateProbe.valid(panel), "armor remains visible outside chat");
            client.setScreen(new ChatScreen("", false));
            render(client, 1);
            check(!HudStateProbe.valid(panel), "opening empty chat immediately hides armor");
            check(HudStateProbe.valid(CpsHud.getInstance()), "other panels remain editable");
            client.setScreen(null);
            render(client, 1);
            check(HudStateProbe.valid(panel), "closing chat immediately restores armor");
            panel.showWhileTyping.setValue(false);
            client.setScreen(new ChatScreen("", false));
            render(client, 1);
            check(HudStateProbe.valid(panel), "disabling chat hiding keeps armor editable");
        });
    }

    private static void idleBudgets(ClientGameTestContext context, Target target) {
        configure(context, target, 2);
        for (boolean menu : new boolean[]{false, true}) {
            context.runOnClient(client -> {
                if (menu) MenuScreen.INSTANCE.openGui(); else client.setScreen(new ChatScreen("", false));
                render(client, 3);
                parkBatch();
                HudEditorProbe.Counts before = HudEditorProbe.counts();
                render(client, 60);
                check(before.equals(HudEditorProbe.counts()), "idle chat/MenuScreen does not force captures on display frames");
                long now = System.nanoTime();
                long interval = 1_000_000_000L / 120;
                batchClock().reset();
                batchClock().captured(now);
                check(!BatchedHudBuffer.INSTANCE.shouldRefresh(false, now + interval - 1)
                                && BatchedHudBuffer.INSTANCE.shouldRefresh(false, now + interval),
                        "chat and menu honor the 120 Hz boundary");
                batchClock().reset();
                int initial = HudEditorProbe.batchCaptures;
                long started = System.nanoTime();
                render(client, 90);
                long elapsed = System.nanoTime() - started;
                int captures = HudEditorProbe.batchCaptures - initial;
                check(captures >= 1 && captures <= Math.ceil(elapsed / (double) interval) + 2,
                        "real captures obey their wall-clock budget instead of screen/display FPS");
            });
        }
    }

    private static void checkModelLayers(MinecraftClient client) {
        int scale = client.getWindow().getScaleFactor();
        var target = ClientGpu.framebuffer("hud-item-model-layers", 128 * scale, 112 * scale, true);
        byte[] reference = null;
        try (GuiProjection.TargetSize ignored = GuiProjection.targetSize(128, 112)) {
            for (boolean separate : new boolean[]{true, false}) {
                RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                        target.getColorAttachment(), 0, target.getDepthAttachment(), 1);
                var context = ClientGpu.gameContext(client);
                try (HudCapture capture = HudCapture.begin(target)) {
                    context.drawItem(new ItemStack(Items.EMERALD), 8, 8);
                    context.drawItem(new ItemStack(Items.GOLD_BLOCK), 56, 46);
                    if (separate) GuiBatch.flush();
                    context.drawText(client.textRenderer, "Waila over item", 15, 48, 0xFFFFFFFF, true);
                    if (separate) GuiBatch.flush();
                    PaperDollRenderer.draw(context, PaperDoll.getInstance(), client.player, 64, 100, 44, 0);
                    if (separate) GuiBatch.flush();
                    else check(!context.state.getItemModelKeys().isEmpty(), "model keeps item draws queued in the same GUI submission");
                    context.fill(36, 58, 92, 62, 0xFFFF00FF);
                    capture.commit();
                }
                if (separate) {
                    reference = ClientGpu.readRgba(target);
                } else {
                    int mismatch = java.util.Arrays.mismatch(reference, ClientGpu.readRgba(target));
                    check(mismatch < 0, "queued item, text, model and foreground match separate submissions, byte=" + mismatch);
                    check(hasAlpha(target, new float[]{8 * scale, 8 * scale, 16 * scale, 16 * scale}), "isolated item remains visible");
                    check(hasAlpha(target, new float[]{44 * scale, 18 * scale, 40 * scale, 24 * scale}), "player helmet remains visible");
                }
            }
        } finally { target.delete(); }
    }

    private static void regionalCoverage(ClientGameTestContext context) {
        for (int guiScale : new int[]{1, 2, 3}) context.runOnClient(client -> {
            disableModules();
            client.options.getGuiScale().setValue(guiScale);
            client.onResolutionChanged();
            client.setScreen(new ChatScreen("", false));
            int index = 0;
            for (Module module : Main.getInstance().getModuleProvider().getModules()) {
                if (!(module instanceof RectHudModule rect) || module instanceof PaperDoll) continue;
                solid(rect);
                rect.setHudScale(index % 3 == 0 ? 1.5F : 0.6F);
                rect.setHudPosition(12 + index % 7 * 215, 15 + index / 7 * 165,
                        client.getWindow().getWidth(), client.getWindow().getHeight());
                module.setStateSilent(true);
                index++;
            }
            for (boolean blur : new boolean[]{false, true}) {
                FpsHud.getInstance().backgroundBlurRadius.setValue(blur ? 8 : 0);
                BatchedHudBuffer.INSTANCE.invalidate();
                render(client, 2);
                check((boolean) field(BatchedHudBuffer.class, "hasBlitRegions", BatchedHudBuffer.INSTANCE),
                        "ordinary widgets use occupied coverage at GUI scale " + guiScale);
                assertBatchReplay("all HUDs, mixed scales, overlap and blur=" + blur + ", GUI=" + guiScale);
            }
            PaperDoll.getInstance().setStateSilent(true);
            BatchedHudBuffer.INSTANCE.invalidate();
            render(client, 2);
            assertBatchReplay("player model and neighbouring panels, GUI=" + guiScale);
            disableModules();
            PaperDoll model = PaperDoll.getInstance();
            model.setHudScale(0.5F);
            model.setStateSilent(true);
            BatchedHudBuffer.INSTANCE.invalidate();
            render(client, 2);
            check((boolean) field(BatchedHudBuffer.class, "hasBlitRegions", BatchedHudBuffer.INSTANCE)
                            == HudStateProbe.localModelCapture(),
                    "model replay follows the native renderer's local or full-frame bounds");
            assertBatchReplay("isolated player model at minimum scale, GUI=" + guiScale);
        });
        System.out.println("HUD occupied coverage PASSED: all widgets, items, mixed scales, overlaps, blur and player model at GUI 1/2/3");
    }

    private static void assertBatchReplay(String scenario) {
        Framebuffer source = HudEditorProbe.batchFramebuffer;
        check(source != null && BatchedHudBuffer.INSTANCE.hasContent(), "real HUD cache published: " + scenario);
        var target = ClientGpu.framebuffer("hud-coverage-integration", source.textureWidth, source.textureHeight, false);
        try (Render2DState state = Render2DState.capture()) {
            RenderSystem.outputColorTextureOverride = target.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = null;
            ClientGpu.clear(target, 0xFF203040);
            ScreenBlit.blitOverMain(source);
            byte[] reference = ClientGpu.readRgba(target);
            ClientGpu.clear(target, 0xFF203040);
            BatchedHudBuffer.INSTANCE.blit();
            byte[] actual = ClientGpu.readRgba(target);
            int mismatch = java.util.Arrays.mismatch(reference, actual);
            check(mismatch < 0, "occupied replay preserves every real HUD pixel: " + scenario + "; byte=" + mismatch);
        } finally { target.delete(); }
    }

    private static void backgroundBudgets(ClientGameTestContext context, HudEditorInput mouse, Target target) {
        configure(context, target, 2);
        double[] pointer = point(context, target, false);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
        holdAndMove(context, mouse, pointer);
        context.runOnClient(client -> {
            Frozen selected = Frozen.capture();
            // Change one layer at a time before the next deadline, then check the combined composition.
            RectHudModule neighbour = CpsHud.getInstance();
            for (RectHudModule panel : List.of(neighbour, target.module(), neighbour, target.module())) {
                panel.backgroundBlurRadius.setValue(panel.hasActiveBackgroundBlur() ? 0 : 4);
                render(client, 1);
                checkRefreshedSelection(selected);
                int expectedMasks = (neighbour.hasActiveBackgroundBlur() ? 1 : 0)
                        + (target.module().hasActiveBackgroundBlur() ? 1 : 0);
                check(HudEditorProbe.blurMasks - selected.counts().blur() == expectedMasks,
                        "each active background draws one blur mask, expected " + expectedMasks);
                selected = Frozen.capture();
                render(client, 12);
                selected.assertUnchanged();
            }
            batchClock().reset();
            render(client, 1);
            checkRefreshedSelection(selected);
            check(HudEditorProbe.uncachedModels == 0, "PaperDoll has no separate unthrottled render path");
        });
        release(context, mouse, target, false);
    }

    private static void checkRefreshedSelection(Frozen before) {
        check(HudEditorProbe.batchCaptures == before.counts().batch() + 1
                        && HudEditorProbe.childCaptures == before.counts().child() + 1,
                "a shared refresh rebuilds the selected layer exactly once");
        check(before.child() == HudEditorProbe.childFramebuffer && editedBuffer().hasContent(),
                "the selected layer reuses its framebuffer");
        check(transform() != null && transform() != before.transform(),
                "the refreshed selection publishes its current transform");
    }

    private static void allPanelsOff(ClientGameTestContext context, HudEditorInput mouse, Target target) {
        configure(context, target, 2);
        double[] pointer = point(context, target, false);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
        holdAndMove(context, mouse, pointer);
        try {
            context.runOnClient(client -> {
                check(target.interaction(false) && editedBuffer().hasContent() && BatchedHudBuffer.INSTANCE.hasContent(),
                        "both layers contain panels before switching off the entire HUD");
                HudEditorProbe.Counts before = HudEditorProbe.counts();
                Framebuffer batch = HudEditorProbe.batchFramebuffer;
                target.module().setStateSilent(false);
                CpsHud.getInstance().setStateSilent(false);
                render(client, 1);
                check(!target.interaction(false) && HudStateProbe.selected() == null && transform() == null,
                        "turning off the last panels releases the drag and its transform");
                check(!BatchedHudBuffer.INSTANCE.hasContent() && !editedBuffer().hasContent()
                                && !HudStateProbe.valid(target.module()) && !HudStateProbe.valid(CpsHud.getInstance()),
                        "the empty HUD cannot replay stale pixels or use stale hit boxes");
                render(client, 30);
                check(before.equals(HudEditorProbe.counts()), "no panel captures or blur masks while all HUDs are off");
                target.module().setStateSilent(true);
                render(client, 1);
                check(HudEditorProbe.batchCaptures == before.batch() + 1 && HudEditorProbe.childCaptures == before.child()
                                && batch == HudEditorProbe.batchFramebuffer && hasAlpha(batch, bounds(target)),
                        "the first enabled panel immediately reuses the framebuffer with fresh pixels");
                check(!target.interaction(false) && HudStateProbe.selected() == null,
                        "a held button cannot restart a drag after all HUDs were off");
            });
        } finally {
            mouse.release(context);
        }
        render(context, 2);
    }

    private static void invalidateDuringDrag(ClientGameTestContext context, HudEditorInput mouse, Target target) {
        configure(context, target, 2);
        double[] pointer = point(context, target, false);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
        holdAndMove(context, mouse, pointer);
        context.getInput().setCursorPos(pointer[0] + 47.5, pointer[1] + 31.25);
        context.runOnClient(client -> {
            Frozen previous = Frozen.capture();
            BatchedHudBuffer.INSTANCE.invalidate();
            render(client, 1);
            checkRefreshedSelection(previous);
            check(target.interaction(false) && HudStateProbe.selected() == target.module(),
                    "invalidating the batch preserves isolated dragging without another press");
            close(bounds(target)[0], 111.5F, "refresh retains the horizontal drag offset");
            close(bounds(target)[1], 95.25F, "refresh retains the vertical drag offset");
            check(!hasAlpha(HudEditorProbe.batchFramebuffer, bounds(target)), "refresh keeps selected pixels out of the shared layer");
            Frozen frozen = Frozen.capture();
            render(client, 15);
            frozen.assertUnchanged();
        });
        release(context, mouse, target, false);
    }

    private static void interrupt(ClientGameTestContext context, HudEditorInput mouse, Target target, String kind) {
        configure(context, target, 2);
        double[] pointer = point(context, target, false);
        context.getInput().setCursorPos(pointer[0], pointer[1]);
        render(context, 2);
        holdAndMove(context, mouse, pointer);
        context.runOnClient(client -> {
            check(target.interaction(false), target.label() + ": interaction is live before " + kind);
            switch (kind) {
                case "screen" -> MenuScreen.INSTANCE.openGui();
                case "F1" -> client.options.hudHidden = true;
                case "disable" -> target.module().setStateSilent(false);
                case "guiScale" -> { client.options.getGuiScale().setValue(3); client.onResolutionChanged(); }
                case "framebuffer" -> { }
                default -> throw new AssertionError(kind);
            }
        });
        if (kind.equals("framebuffer")) context.getInput().resizeWindow(1440, 810);
        context.runOnClient(client -> {
            render(client, 2);
            check(!target.interaction(false) && !target.interaction(true) && HudStateProbe.selected() == null,
                    target.label() + ": " + kind + " clears both interaction guards and isolated membership");
            client.options.hudHidden = false;
            target.module().setStateSilent(true);
            client.setScreen(new ChatScreen("", false));
            BatchedHudBuffer.INSTANCE.invalidate();
            render(client, 2);
            check(!target.interaction(false) && !target.interaction(true), "restoring the HUD while held does not synthesize another press");
        });
        float[] restored = context.computeOnClient(client -> bounds(target));
        context.getInput().setCursorPos(pointer[0] + 65, pointer[1] + 45);
        context.runOnClient(client -> {
            render(client, 2);
            check(!target.interaction(false) && !target.interaction(true), "held motion after interruption cannot restart editing");
            close(bounds(target)[0], restored[0], "interrupted drag never jumps on subsequent mouse motion");
            close(bounds(target)[1], restored[1], "interrupted vertical offset is not reused");
        });
        mouse.release(context);
        render(context, 2);
        if (kind.equals("framebuffer")) context.getInput().resizeWindow(1600, 900);
    }

    private static void prepareNativeDepthState() {
        GlStateManager._depthFunc(GL11C.GL_ALWAYS);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL);
    }

    private static void configure(ClientGameTestContext context, Target target, int guiScale) {
        context.runOnClient(client -> {
            disableModules();
            client.options.hudHidden = false;
            client.options.getGuiScale().setValue(guiScale);
            client.onResolutionChanged();
            check(client.getWindow().getScaleFactor() == guiScale, "requested native GUI scale is active");
            Animations.getInstance().setStateSilent(true);
            CpsHud neighbour = CpsHud.getInstance();
            neighbour.setStateSilent(true);
            solid(neighbour);
            neighbour.setHudScale(1);
            neighbour.setHudPosition(1200, 36, 1600, 900);
            RectHudModule rect = target.module();
            solid(rect);
            rect.setHudScale(1);
            float coordinateScale = target.model() ? guiScale : 1;
            rect.setHudPosition(64 / coordinateScale, 64 / coordinateScale,
                    target.model() ? client.getWindow().getScaledWidth() : client.getWindow().getWidth(),
                    target.model() ? client.getWindow().getScaledHeight() : client.getWindow().getHeight());
            if (target.model()) PaperDoll.getInstance().headMode.setSelected(PaperDoll.HEAD_LOCKED);
            target.module().setStateSilent(true);
            client.setScreen(new ChatScreen("", false));
            BatchedHudBuffer.INSTANCE.invalidate();
            render(client, 3);
            check(HudStateProbe.valid(target.module()), target.label() + ": warm capture publishes native bounds");
        });
    }

    private static void solid(RectHudModule hud) {
        hud.setHudLayoutSize(0, 0);
        hud.showWhileTyping.setValue(false);
        hud.background.setValue(true);
        hud.backgroundColor.setColor(0x80203447);
        hud.backgroundBlurRadius.setValue(0);
        hud.cornerRounding.setValue(4);
    }

    private static double[] point(ClientGameTestContext context, Target target, boolean corner) {
        return context.computeOnClient(client -> {
            float[] bounds = bounds(target);
            float coordinateScale = target.model() ? (float) client.getWindow().getScaleFactor() : 1;
            if (!corner) return new double[]{bounds[0] + 20 * coordinateScale, bounds[1] + 20 * coordinateScale};
            float inset = target.module() instanceof Consumable ? 5 : 0;
            return new double[]{bounds[0] + bounds[2] - inset, bounds[1] + bounds[3] - inset};
        });
    }

    private static void release(ClientGameTestContext context, HudEditorInput mouse, Target target, boolean resize) {
        int before = context.computeOnClient(client -> HudEditorProbe.batchCaptures);
        mouse.release(context);
        context.runOnClient(client -> {
            render(client, 3);
            check(!target.interaction(false) && !target.interaction(true) && HudStateProbe.selected() == null && transform() == null,
                    target.label() + ": release clears cached " + (resize ? "resize" : "drag"));
            check(HudEditorProbe.batchCaptures > before && hasAlpha(HudEditorProbe.batchFramebuffer, bounds(target)),
                    "release immediately merges the widget into the shared texture at its final transform");
            check(!editedBuffer().hasContent(), "released isolated pixels cannot be replayed as a ghost");
        });
    }

    private static void disableModules() {
        for (Module module : Main.getInstance().getModuleProvider().getModules()) module.setStateSilent(false);
    }

    private static void render(ClientGameTestContext context, int frames) { context.runOnClient(client -> render(client, frames)); }

    private static void render(MinecraftClient client, int frames) {
        for (int frame = 0; frame < frames; frame++) client.gameRenderer.render(RenderTickCounter.ZERO, true);
    }

    private static HudCachedTransform transform() { return HudStateProbe.transform(); }
    private static HudBuffer editedBuffer() { return HudStateProbe.editedBuffer(); }

    private static String pipelineState() {
        StringBuilder out = new StringBuilder();
        Class<?> batch = vorga.phazeclient.api.system.shape.batched.GuiBatch.class;
        for (String name : new String[]{"flushing", "flushHold", "pending"}) {
            out.append(' ').append(name).append('=').append(field(batch, name, null));
        }
        Class<?> projection = vorga.phazeclient.api.system.draw.GuiProjection.class;
        out.append(" target=").append(field(projection, "targetWidth", null)).append('x').append(field(projection, "targetHeight", null));
        out.append(" scopes=").append(((java.util.Collection<?>) field(projection, "scopes", null)).size());
        Object scissor = vorga.phazeclient.core.Main.getInstance().getScissorManager();
        out.append(" scissors=").append(((java.util.Collection<?>) field(scissor.getClass(), "scissorStack", scissor)).size());
        out.append(" override=").append(com.mojang.blaze3d.systems.RenderSystem.outputColorTextureOverride);
        return out.toString();
    }

    private static float[] bounds(Target target) {
        return HudStateProbe.bounds(target.module());
    }

    private static HudAnimationRefreshClock batchClock() {
        return (HudAnimationRefreshClock) field(BatchedHudBuffer.class, "refreshClock", BatchedHudBuffer.INSTANCE);
    }

    private static void parkBatch() {
        batchClock().captured(System.nanoTime() + 60_000_000_000L);
    }

    private static long crc(Framebuffer framebuffer) {
        byte[] pixels = vorga.phazeclient.testsupport.ClientGpu.readRgba(framebuffer);
        CRC32 crc = new CRC32();
        crc.update(pixels);
        return crc.getValue();
    }

    private static boolean hasAlpha(Framebuffer framebuffer, float[] rectangle) {
        int left = Math.clamp((int) Math.floor(rectangle[0]), 0, framebuffer.textureWidth);
        int top = Math.clamp((int) Math.floor(rectangle[1]), 0, framebuffer.textureHeight);
        int right = Math.clamp((int) Math.ceil(rectangle[0] + rectangle[2]), left, framebuffer.textureWidth);
        int bottom = Math.clamp((int) Math.ceil(rectangle[1] + rectangle[3]), top, framebuffer.textureHeight);
        if (right == left || bottom == top) return false;
        byte[] pixels = vorga.phazeclient.testsupport.ClientGpu.readRgba(framebuffer);
        int width = framebuffer.textureWidth;
        int height = framebuffer.textureHeight;
        for (int y = top; y < bottom; y++) {
            int glY = height - 1 - y;
            for (int x = left; x < right; x++) {
                if (pixels[(glY * width + x) * 4 + 3] != 0) return true;
            }
        }
        return false;
    }

    private record Frozen(HudEditorProbe.Counts counts, HudCachedTransform transform, Framebuffer child, long crc) {
        static Frozen capture() {
            check(HudEditorClientTest.transform() != null && editedBuffer().hasContent(), "selected capture publishes pixels with their transform");
            parkBatch();
            return new Frozen(HudEditorProbe.counts(), HudEditorClientTest.transform(), HudEditorProbe.childFramebuffer,
                    HudEditorClientTest.crc(HudEditorProbe.childFramebuffer));
        }

        void assertUnchanged() {
            check(counts.equals(HudEditorProbe.counts()), "mouse/display frames do not recapture content, items, entity models or blur masks");
            check(transform == HudEditorClientTest.transform(), "live input never overwrites a cached image's published transform");
            check(child == HudEditorProbe.childFramebuffer && crc == HudEditorClientTest.crc(child), "drag/resize keeps the same FBO and pixels");
        }
    }

    private record Target(RectHudModule module) {
        static Target content(RectHudModule module) {
            check(module instanceof HudContent, module.getName() + " supplies panel content");
            return new Target(module);
        }
        boolean model() { return module instanceof PaperDoll; }
        String label() { return module.getVisibleName(); }
        float scale() { return module.getHudScale(); }
        boolean interaction(boolean resize) {
            return resize ? HudStateProbe.resizing(module) : HudStateProbe.dragging(module);
        }
    }

    private record SavedState(JsonObject config, String language, Screen screen, int width, int height, int guiScale,
                              int viewDistance, boolean hidden, boolean pause, Consumer<Setting> settings, Consumer<Module> modules) {
        @SuppressWarnings("unchecked")
        static SavedState capture(MinecraftClient client) {
            return new SavedState(((JsonObject) invoke(ConfigManager.getInstance(), "buildCurrentConfigJson", new Class<?>[0])).deepCopy(),
                    Theme.getInstance().language.getSelected(), client.currentScreen, client.getWindow().getWidth(), client.getWindow().getHeight(),
                    client.options.getGuiScale().getValue(), client.options.getViewDistance().getValue(), client.options.hudHidden,
                    client.options.pauseOnLostFocus, (Consumer<Setting>) field(Setting.class, "globalChangeListener", null),
                    (Consumer<Module>) field(Module.class, "globalStateChangeListener", null));
        }

        void restore(MinecraftClient client) {
            try {
                invoke(ConfigManager.getInstance(), "applyConfigJson", new Class<?>[]{JsonObject.class}, config);
                client.options.getGuiScale().setValue(guiScale);
                client.onResolutionChanged();
                client.options.getViewDistance().setValue(viewDistance);
                client.options.hudHidden = hidden;
                client.options.pauseOnLostFocus = pause;
                Lang.setActive(language);
                client.setScreen(screen);
                BatchedHudBuffer.INSTANCE.invalidate();
            } finally {
                Setting.setGlobalChangeListener(settings);
                Module.setGlobalStateChangeListener(modules);
            }
        }
    }

    private static Object field(Class<?> owner, String name, Object instance) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(owner.getName() + "." + name, failure); }
    }

    private static Object invoke(Object instance, String name, Class<?>[] types, Object... arguments) {
        try {
            var method = instance.getClass().getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(instance, arguments);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(name, failure); }
    }

    private static void close(float actual, float expected, String message) { check(Math.abs(actual - expected) < 0.05F, message + ": " + actual + " vs " + expected); }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
