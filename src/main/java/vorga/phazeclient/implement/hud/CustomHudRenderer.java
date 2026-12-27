package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.cursor.HudCursorRelay;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.BossBarHudAccess;
import vorga.phazeclient.api.system.hud.ChatAnimationFrameAccess;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;
import vorga.phazeclient.api.system.hud.HudBlitRegions;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCachedTransform;
import vorga.phazeclient.api.system.hud.HudRefreshPolicy;
import vorga.phazeclient.api.system.hud.HudRenderModes;
import vorga.phazeclient.api.system.hud.Render2DState;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;
import vorga.phazeclient.implement.features.modules.hud.Consumable;
import vorga.phazeclient.implement.features.modules.hud.CoordinatesHud;
import vorga.phazeclient.implement.features.modules.hud.CpsHud;
import vorga.phazeclient.implement.features.modules.hud.DayCounterHud;
import vorga.phazeclient.implement.features.modules.hud.DirectionHud;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.InventoryHud;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;
import vorga.phazeclient.implement.features.modules.hud.MemoryHud;
import vorga.phazeclient.implement.features.modules.hud.MovementSpeedHud;
import vorga.phazeclient.implement.features.modules.hud.PackDisplayHud;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.implement.features.modules.hud.PingHud;
import vorga.phazeclient.implement.features.modules.hud.PotionHud;
import vorga.phazeclient.implement.features.modules.hud.ReachHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;
import vorga.phazeclient.implement.features.modules.hud.ServerAddressHud;
import vorga.phazeclient.implement.features.modules.hud.SessionTimeHud;
import vorga.phazeclient.implement.features.modules.hud.SprintHud;
import vorga.phazeclient.implement.features.modules.hud.TimeHud;
import vorga.phazeclient.implement.features.modules.hud.TpsHud;
import vorga.phazeclient.implement.features.modules.hud.WailaHud;
import vorga.phazeclient.implement.features.modules.hud.HealthIndicator;
import vorga.phazeclient.implement.features.modules.overlay.HudOptimizer;
import vorga.phazeclient.implement.features.modules.hud.TrapTimer;
import vorga.phazeclient.implement.features.modules.camera.Zoom;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.ScaleSnapOverlay;

import java.util.List;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.hud.HudInfoText.getDayCounterText;
import static vorga.phazeclient.implement.hud.HudInfoText.getSessionText;
import static vorga.phazeclient.implement.hud.HudInfoText.getSprintHudText;
import static vorga.phazeclient.implement.hud.HudInfoText.getTimeHudText;
import static vorga.phazeclient.implement.hud.HudInfoText.wrapTextWithBrackets;
import static vorga.phazeclient.implement.hud.HudPaint.renderSolidHudBackground;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_COLOR;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudStyle.textPanelY;

public final class CustomHudRenderer {
    private static final WailaRenderer WAILA = new WailaRenderer();
    private static final long HUD_TEXT_THROTTLE_NS = 50_000_000L;
    private static final HudRegistry HUD = new HudRegistry();
    private static final HudEditor EDITOR = new HudEditor(HUD);
    private static HudState isolatedHud;
    private static boolean typingInChat;
    private static final HudClicks CLICKS = new HudClicks();
    private static final KeystrokesRenderer KEYS = new KeystrokesRenderer(CLICKS);

    public static void initializePanels(List<Module> modules) {
        EDITOR.reset(false);
        selectIsolatedHud(null);
        CLICKS.reset();
        HUD.initialize(modules);
    }

    static HudState stateFor(RectHudModule module) { return HUD.state(module); }
    static HudState isolatedHud() { return isolatedHud; }
    static HudEditor editor() { return EDITOR; }

    public static void tickPanels(MinecraftClient client) {
        for (RectHudModule panel : HUD.contentPanels()) {
            if (panel.isEnabled()) ((HudContent) panel).tickHud(client);
        }
    }

    private static final HudBlitRegions COVERAGE = new HudBlitRegions(0, 0);
    private static final HudBuffer PHAZE_EDITED_HUD_BUFFER = new HudBuffer(org.lwjgl.opengl.GL11C.GL_LINEAR);
    private static HudCachedTransform editedHudTransform;
    private static ChatScreen lastHudEditorScreen;
    private static double lastHudGuiScale = -1;
    private static int lastHudFramebufferWidth = -1;
    private static int lastHudFramebufferHeight = -1;
    private static boolean renderedThisFrame = false;
    private static long lastFrameNanos = -1L;
    private static boolean panelsAnimating;
    private static final HudRenderModes PHAZE_HUD_PASS = new HudRenderModes();

    private CustomHudRenderer() {}

    static void draw(DrawContext context) {
        vorga.phazeclient.api.system.shape.batched.GuiBatch.use(context);
        vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
    }

    private static void openCapture(HudBuffer buffer, DrawContext context, Runnable renderLogic) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return;
        if (client.getWindow().getFramebufferWidth() <= 0 || client.getWindow().getFramebufferHeight() <= 0) return;
        boolean successful = false;
        try {
            buffer.beginCapture(lastFrameNanos);
            try {
                renderLogic.run();
            } finally {
                draw(context);
            }
            successful = true;
        } finally {
            buffer.endCapture(successful);
        }
    }


    public static void beginFrame(MinecraftClient client, DrawContext context) {
        renderedThisFrame = false;
        PHAZE_HUD_PASS.reset();
        HudCursorRelay.reset();
        Blur.INSTANCE.beginCachedFrame();
        boolean editing = client != null && client.currentScreen instanceof ChatScreen
                && client.options != null && !client.options.hudHidden;
        ChatScreen editor = editing ? (ChatScreen) client.currentScreen : null;
        boolean typing = editor != null && editor.getFocused() instanceof net.minecraft.client.gui.widget.TextFieldWidget field
                && !field.getText().isEmpty();
        if (typingInChat != typing) {
            typingInChat = typing;
            BatchedHudBuffer.INSTANCE.invalidate();
            PHAZE_EDITED_HUD_BUFFER.invalidate();
            editedHudTransform = null;
        }
        if (editor != lastHudEditorScreen) {
            EDITOR.reset(mousePressed(client));
            for (HudState state : HUD.inputOrder()) EDITOR.cancel(state);
            selectIsolatedHud(null);
            BatchedHudBuffer.INSTANCE.invalidate();
            lastHudEditorScreen = editor;
            ScaleSnapOverlay.hide();
        }
        if (isolatedHud != null && (!editing || !isolatedHud.valid || !HudOptimizer.getInstance().isEnabled())) {
            selectIsolatedHud(null);
        }
        if (client != null && client.getWindow() != null) {
            double guiScale = client.getWindow().getScaleFactor();
            int width = client.getWindow().getFramebufferWidth();
            int height = client.getWindow().getFramebufferHeight();
            if (guiScale != lastHudGuiScale || width != lastHudFramebufferWidth || height != lastHudFramebufferHeight) {
                EDITOR.reset(mousePressed(client));
                selectIsolatedHud(null);
                for (HudState state : HUD.inputOrder()) state.valid = false;
                BatchedHudBuffer.INSTANCE.invalidate();
                PHAZE_EDITED_HUD_BUFFER.invalidate();
                editedHudTransform = null;
                lastHudGuiScale = guiScale;
                lastHudFramebufferWidth = width;
                lastHudFramebufferHeight = height;
                ScaleSnapOverlay.hide();
            }
        }

        ExordiumAnimationBridge.beginHudFrame(context);
        if (client != null && client.inGameHud != null) {
            if (BossBarHud.getInstance().isEnabled()) {
                ((BossBarHudAccess) client.inGameHud.getBossBarHud()).phaze$updateLayout();
            }
            BossBarHud.getInstance().beginFrame(System.nanoTime());
        }
        if (client != null && client.inGameHud != null
                && client.inGameHud.getChatHud() instanceof ChatAnimationFrameAccess access) {
            access.phaze$tickAnimationFrame();
        }
    }

    private static boolean mousePressed(MinecraftClient client) {
        return client != null && client.getWindow() != null && GLFW.glfwGetMouseButton(
                client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
    }

    public static void renderFrame(DrawContext context) {
        Render2DState state;
        try {
            draw(context);
            state = Render2DState.capture();
        } catch (RuntimeException | Error failure) {
            PHAZE_HUD_PASS.reset();
            try { Blur.INSTANCE.endCachedFrame(); } catch (RuntimeException | Error cleanup) { if (failure != cleanup) failure.addSuppressed(cleanup); }
            throw failure;
        }
        try (state) {
            try {
                renderCustomHud(context);
            } finally {
                try {
                    Blur.INSTANCE.endCachedFrame();
                } finally {
                    PHAZE_HUD_PASS.reset();
                    draw(context);
                }
            }
        }
    }

    private static void renderCustomHud(DrawContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        boolean hudHidden = client == null || client.options == null || client.options.hudHidden;

        vorga.phazeclient.implement.menu.AnnouncementOverlay.render(context);

        if (!renderedThisFrame) {
            renderedThisFrame = true;
            boolean blurred = !hudHidden && prescanBlurStateFlips(client.currentScreen instanceof ChatScreen);
            if (hudHidden || !HUD.hasEnabledPanel(client.currentScreen instanceof ChatScreen)) {
                BatchedHudBuffer.INSTANCE.invalidate();
            } else {
                HudFrame frame = sampleFrame(client);
                if (frame == null) return;
                HudOptimizer optimizer = HudOptimizer.getInstance();
                if (!optimizer.isEnabled() || shouldBypassHudBatchingForCurrentScreen(client)) {
                    BatchedHudBuffer.INSTANCE.invalidate();
                    if (blurred) {
                        draw(context);
                        Blur.INSTANCE.captureBaseFrameForBlur(frame.nowNs());
                    }
                    renderHudInternal(context, client, frame);
                    EDITOR.finish(frame);
                } else {
                    updateCachedHudInteractions(frame);
                    EDITOR.finish(frame);
                    int fps = HudRefreshPolicy.batch(optimizer.refreshRate.getInt(), blurred,
                            optimizer.blurBackgroundFps.getInt(), panelsAnimating);
                    BatchedHudBuffer.INSTANCE.setTargetFps(fps);
                    if (BatchedHudBuffer.INSTANCE.shouldRefresh(false, frame.nowNs())) {
                        draw(context);
                        PHAZE_HUD_PASS.run(HudRenderModes.Mode.CAPTURE, () -> captureBatch(context, client, frame, blurred));
                    }
                    if (isolatedHud != null && !isolatedHud.valid) {
                        EDITOR.cancel(isolatedHud);
                        selectIsolatedHud(null);
                    }
                    BatchedHudBuffer.INSTANCE.blit();
                    // Live keys stay over their own blur and under any other selected panel.
                    boolean selectedKeys = isolatedHud != null && isolatedHud.owner instanceof KeystrokesHud;
                    if (selectedKeys) drawIsolatedHud(client);
                    KEYS.drawLive(context, client, frame.inverseGuiScale());
                    if (!selectedKeys) drawIsolatedHud(client);
                }
                if (frame.chatEditing()) {
                    renderLiveHudEditor(context, client);
                    EDITOR.guides.draw(context, frame.screenWidth(), frame.screenHeight(), frame.inverseGuiScale());
                }
            }
        }

        if (client != null && client.options != null && !client.options.hudHidden) {
            float screenWidth = client.getWindow().getScaledWidth();
            float screenHeight = client.getWindow().getScaledHeight();
            renderZoomLevel(context, client, screenWidth, screenHeight);
        }

        if (client != null && client.currentScreen instanceof ChatScreen) {
            ScaleSnapOverlay.render(context);
        }

    }

    private static void captureBatch(DrawContext context, MinecraftClient client, HudFrame frame, boolean blurred) {
        BatchedHudBuffer buffer = BatchedHudBuffer.INSTANCE;
        buffer.beginCapture(frame.nowNs());
        if (!buffer.isCaptureActive()) return;
        boolean successful = false;
        try {
            try {
                // While capturing, Blur can sample the original main framebuffer directly.
                if (blurred) Blur.INSTANCE.captureBaseFrameForBlur(frame.nowNs());
                renderHudInternal(context, client, frame);
                prepareBatchedHudBlit(client);
            } finally {
                draw(context);
            }
            successful = true;
        } finally {
            buffer.endCapture(successful);
        }
    }

    private static HudFrame sampleFrame(MinecraftClient client) {
        var window = client.getWindow();
        if (window.getWidth() <= 2 || window.getHeight() <= 2) return null;
        long now = System.nanoTime();
        float delta = lastFrameNanos == -1L ? 0 : MathHelper.clamp((now - lastFrameNanos) * 1.0e-9f, 0, 0.10f);
        lastFrameNanos = now;
        boolean editing = client.currentScreen instanceof ChatScreen;
        boolean left = GLFW.glfwGetMouseButton(window.getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean right = GLFW.glfwGetMouseButton(window.getHandle(), GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        boolean inGame = client.currentScreen == null && client.isWindowFocused() && client.player != null && client.world != null;
        HudFrame frame = new HudFrame(editing, client.mouse.getX(), client.mouse.getY(), left, delta,
                Math.max(1, window.getScaleFactor()), window.getWidth(), window.getHeight(), window.getScaledHeight(), now);
        CLICKS.update(left, right, inGame, inGame && client.player.isUsingItem(), now);
        KEYS.advance(client, left, right, now);
        EDITOR.begin(frame);
        return frame;
    }

    private static void renderHudInternal(DrawContext context, MinecraftClient client, HudFrame frame) {
        boolean chatEditing = frame.chatEditing();
        float inverseGuiScale = frame.inverseGuiScale();
        String fpsText = getCachedHudText(FpsHud.getInstance(), () -> {
            int fps = client.getCurrentFps();
            return FpsHud.getInstance().reverseOrder.isValue() ? fps + " FPS" : "FPS: " + fps;
        });
        final String fpsTextWrapped = wrapTextWithBrackets(fpsText, FpsHud.getInstance());
        renderBufferedHud(context, FpsHud.getInstance(), () ->
                renderRectHud(context, client, FpsHud.getInstance(), fpsTextWrapped, frame));
        String cpsText = getCachedHudText(CpsHud.getInstance(), () -> {
            CpsHud cpsHud = CpsHud.getInstance();
            int left = CLICKS.left(cpsHud.ignoreCancelledClicks.isValue());
            return cpsHud.formatCounts(left, CLICKS.right());
        });
        final String cpsTextWrapped = wrapTextWithBrackets(cpsText, CpsHud.getInstance());
        renderBufferedHud(context, CpsHud.getInstance(), () ->
                renderRectHud(context, client, CpsHud.getInstance(), cpsTextWrapped, frame));
        ReachHud reach = ReachHud.getInstance();
        renderBufferedHud(context, reach, () -> {
            String reachText = reach.getFormattedReach(chatEditing);
            if (reachText.isEmpty()) {
                reach.setHudLayoutSize(0, 0);
                return;
            }
            renderRectHud(context, client, reach, wrapTextWithBrackets(reachText, reach), frame);
        });
        renderBufferedHud(context, ArmorHud.getInstance(), () ->
                ArmorRenderer.draw(context, client, ArmorHud.getInstance(), frame));
        renderBufferedHud(context, InventoryHud.getInstance(), () ->
                renderInventoryHud(context, client, InventoryHud.getInstance(), frame));
        String sprintText = getCachedHudText(SprintHud.getInstance(), () -> getSprintHudText(client));
        final String sprintTextWrapped = wrapTextWithBrackets(sprintText, SprintHud.getInstance());
        renderBufferedHud(context, SprintHud.getInstance(), () ->
                renderRectHud(context, client, SprintHud.getInstance(), sprintTextWrapped, frame));
        renderBufferedHud(context, CoordinatesHud.getInstance(), () ->
                CoordinatesRenderer.draw(context, client, CoordinatesHud.getInstance(), frame));
        renderBufferedHud(context, PingHud.getInstance(), () ->
                renderPingHud(context, client, PingHud.getInstance(), frame));
        renderBufferedHud(context, PotionHud.getInstance(), () ->
                PotionRenderer.draw(context, client, PotionHud.getInstance(), frame));
        String dayText = getCachedHudText(DayCounterHud.getInstance(), () -> getDayCounterText(client));
        final String dayTextWrapped = wrapTextWithBrackets(dayText, DayCounterHud.getInstance());
        renderBufferedHud(context, DayCounterHud.getInstance(), () ->
                renderRectHud(context, client, DayCounterHud.getInstance(), dayTextWrapped, frame));
        TimeHud time = TimeHud.getInstance();
        renderBufferedHud(context, time, () ->
                renderLabel(context, client, time, getTimeHudText(time, client), frame));
        SessionTimeHud session = SessionTimeHud.getInstance();
        renderBufferedHud(context, session, () ->
                renderLabel(context, client, session, getSessionText(session), frame));
        MemoryHud memory = MemoryHud.getInstance();
        renderBufferedHud(context, memory, () ->
                renderLabel(context, client, memory, memory.getMemoryText(), frame));
        TpsHud tps = TpsHud.getInstance();
        renderBufferedHud(context, tps, () ->
                renderLabel(context, client, tps, tps.getFormattedText(), frame));
        ComboCounterHud combo = ComboCounterHud.getInstance();
        renderBufferedHud(context, combo, () ->
                renderLabel(context, client, combo, combo.getComboText(), frame));
        ServerAddressHud address = ServerAddressHud.getInstance();
        renderBufferedHud(context, address, () ->
                renderLabel(context, client, address, address.getServerAddress(), frame));

        final TrapTimer trapTimer = TrapTimer.getInstance();
        renderBufferedHud(context, trapTimer, () -> {
            Text trapText = trapTimer.getDisplayText(chatEditing);
            if (trapText == null || trapText.getString().isEmpty()) {
                return;
            }
            renderTrapTimerHud(context, client, trapTimer, trapText, frame);
        });

        String speedText = getCachedHudText(MovementSpeedHud.getInstance(), () -> {
            if (client.player == null) return "0.00 m/s";

            MovementSpeedHud module = MovementSpeedHud.getInstance();
            double dx = client.player.getX() - client.player.lastX;
            double dy = module.onlyUseGroundSpeed.isValue() ? 0 : client.player.getY() - client.player.lastY;
            double dz = client.player.getZ() - client.player.lastZ;
            double speed = Math.sqrt(dx * dx + dy * dy + dz * dz) * 20.0;
            if (speed < 0.01) speed = 0.0;

            String value = module.getSpeedText(speed) + " m/s";
            return module.reverseOrder.isValue() ? "Speed: " + value : value;
        });
        final String speedTextWrapped = wrapTextWithBrackets(speedText, MovementSpeedHud.getInstance());
        renderBufferedHud(context, MovementSpeedHud.getInstance(), () ->
                renderRectHud(context, client, MovementSpeedHud.getInstance(), speedTextWrapped, frame));

        WailaHud waila = WailaHud.getInstance();
        renderBufferedHud(context, waila, () -> WAILA.drawPanel(context, client, waila, frame));

        final HealthIndicator healthIndicator = HealthIndicator.getInstance();
        renderBufferedHud(context, healthIndicator, () -> {
            String hpText;
            if (chatEditing) {
                hpText = healthIndicator.getPlaceholderText();
            } else {
                hpText = healthIndicator.getDisplayText();
                if (hpText.isEmpty()) {
                    return;
                }
            }
            String wrappedHpText = wrapTextWithBrackets(hpText, healthIndicator);
            renderRectHud(context, client, healthIndicator, wrappedHpText, frame);
        });

        final PackDisplayHud packDisplay = PackDisplayHud.getInstance();
        renderBufferedHud(context, packDisplay, () -> {
            net.minecraft.util.Identifier packIcon = packDisplay.getPackIcon(client);
            String packText = packDisplay.getDisplayText(client);
            if (packText.isEmpty()) return;
            HudState origin = renderRectHud(context, client, packDisplay, packText, frame,
                    packDisplay.getPanelBaseWidth(client), packDisplay.getPanelBaseHeight());
            if (packIcon != null) {
                context.getMatrices().pushMatrix();
                try {
                    context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
                    context.getMatrices().translate(origin.x, origin.y);
                    float iconScale = packDisplay.getRenderHudScale() * packDisplay.getPanelBaseHeight() / PackDisplayHud.ICON_SIZE;
                    context.getMatrices().scale(iconScale, iconScale);
                    packDisplay.drawPackIcon(context);
                } finally {
                    context.getMatrices().popMatrix();
                }
            }
        });


        Consumable consumable = Consumable.getInstance();
        renderBufferedHud(context, consumable, () ->
                renderConsumableHud(context, client, consumable, frame));

        renderBufferedHud(context, ScoreboardHud.getInstance(), () ->
                ScoreboardRenderer.draw(context, client, ScoreboardHud.getInstance(), frame));

        BossBarHud bossBar = BossBarHud.getInstance();
        HUD.registerInput(bossBar);
        if (chatEditing) {
            renderBufferedHud(context, bossBar, () ->
                    renderRectHud(context, client, bossBar, "", frame,
                            bossBar.getBaseWidth(), bossBar.getBaseHeight()));
        }

        renderBufferedHud(context, PaperDoll.getInstance(), () -> renderPaperDollHud(context, frame));
        for (RectHudModule panel : HUD.contentPanels()) {
            renderBufferedHud(context, panel, () -> {
                HudContent.Bounds bounds = ((HudContent) panel).measure(client, chatEditing);
                if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
                    panel.setHudLayoutSize(0, 0);
                    return;
                }
                renderRectHud(context, client, panel, "", frame,
                        bounds.width(), bounds.height());
            });
        }
        // Keep the same stacking order when the keys switch between cached and live drawing.
        renderBufferedHud(context, KeystrokesHud.getInstance(), () ->
                KEYS.drawPanel(context, client, KeystrokesHud.getInstance(), frame, PHAZE_HUD_PASS.isBatchPass()));
    }

    private static void renderLabel(DrawContext context, MinecraftClient client, RectHudModule module,
                                    String text, HudFrame frame) {
        renderRectHud(context, client, module, wrapTextWithBrackets(text, module), frame);
    }

    private static void renderBufferedHud(DrawContext context, RectHudModule module, Runnable renderLogic) {
        HUD.registerInput(module);
        if (!module.isEnabled() || hiddenWhileTyping(module)) return;
        renderBufferedHudInternal(context, module, renderLogic);
    }

    private static boolean prescanBlurStateFlips(boolean editing) {
        boolean blurred = false;
        panelsAnimating = false;
        for (HudState state : HUD.panels()) {
            RectHudModule module = state.owner;
            boolean visible = module.isEnabled() && !hiddenWhileTyping(module)
                    && (editing || !(module instanceof BossBarHud));
            boolean blur = visible && module.hasActiveBackgroundBlur();
            if (!visible && (state.valid || state.previousVisible)) {
                EDITOR.cancel(state);
                state.valid = false;
                state.animating = false;
                if (state == isolatedHud) selectIsolatedHud(null);
            }
            if (state.previousVisible != visible || state.previousBlur != blur) {
                state.previousVisible = visible;
                state.previousBlur = blur;
                BatchedHudBuffer.INSTANCE.invalidate();
                if (isolatedHud == state) {
                    PHAZE_EDITED_HUD_BUFFER.invalidate();
                    editedHudTransform = null;
                }
            }
            blurred |= blur;
            panelsAnimating |= visible && state.animating;
        }
        return blurred;
    }

    static boolean hiddenWhileTyping(RectHudModule module) {
        return typingInChat && !module.showWhileTyping.isValue();
    }

    private static void renderBufferedHudInternal(DrawContext context, RectHudModule module, Runnable renderLogic) {
        HudState state = HUD.state(module);
        if (!PHAZE_HUD_PASS.isBatchPass() || state != isolatedHud) {
            state.valid = false;
            state.animating = false;
            renderLogic.run();
            if (!state.valid) module.setHudLayoutSize(0, 0);
            return;
        }
        boolean blur = module.hasActiveBackgroundBlur();
        int fps = HudRefreshPolicy.edited(HudOptimizer.getInstance().refreshRate.getInt(), blur,
                HudOptimizer.getInstance().blurBackgroundFps.getInt(), state.animating);
        if (!PHAZE_EDITED_HUD_BUFFER.shouldUpdate(fps, lastFrameNanos)) return;

        draw(context);
        state.valid = false;
        state.animating = false;
        openCapture(PHAZE_EDITED_HUD_BUFFER, context, renderLogic);
        editedHudTransform = state.valid ? captureEditedHudTransform(MinecraftClient.getInstance()) : null;
    }

    private static void selectIsolatedHud(HudState state) {
        if (isolatedHud == state) return;
        isolatedHud = state;
        editedHudTransform = null;
        PHAZE_EDITED_HUD_BUFFER.invalidate();
        BatchedHudBuffer.INSTANCE.invalidate();
    }

    private static void updateCachedHudInteractions(HudFrame frame) {
        EDITOR.updateCached(frame);
        selectIsolatedHud(EDITOR.active());
    }

    private static void renderLiveHudEditor(DrawContext context, MinecraftClient client) {
        EDITOR.draw(context, client);
    }

    private static float capturePadding(Module owner, float scale) {
        if (owner instanceof PaperDoll) return PaperDollRenderer.capturePadding(scale);
        // Bearings and oversized resource-pack models may extend beyond the draggable rectangle.
        int bleed = owner instanceof DirectionHud d ? Math.max(d.topInset(), d.bottomInset())
                : owner instanceof InventoryHud ? InventoryHud.getItemOverflow() : 0;
        return Math.max(4, scale * Math.max(4, bleed + 1));
    }

    private static HudCachedTransform captureEditedHudTransform(MinecraftClient client) {
        HudState state = isolatedHud;
        float scale = state.pixelScale((float) client.getWindow().getScaleFactor());
        int framebufferWidth = client.getWindow().getFramebufferWidth();
        int framebufferHeight = client.getWindow().getFramebufferHeight();
        // The native GUI projection already converts the HUD's inverse GUI scale to framebuffer pixels.
        float padding = capturePadding(state.owner, scale);
        if (!Float.isFinite(padding)) padding = Math.max(framebufferWidth, framebufferHeight);
        return HudCachedTransform.captureAnchored(state.anchorX(), state.x, state.y,
                state.width, state.height, scale, padding, framebufferWidth, framebufferHeight);
    }

    private static void prepareBatchedHudBlit(MinecraftClient client) {
        var window = client.getWindow();
        int width = window.getFramebufferWidth(), height = window.getFramebufferHeight();
        COVERAGE.begin(width, height);
        float guiScale = (float) window.getScaleFactor();
        for (HudState state : HUD.inputOrder()) {
            if (state == isolatedHud || !state.valid || !state.owner.isEnabled()) continue;
            float padding = capturePadding(state.owner, state.pixelScale(guiScale));
            if (!Float.isFinite(padding)) {
                COVERAGE.add(0, 0, width, height, 0);
                break;
            }
            COVERAGE.add(state.x, state.y, state.width, state.height, padding);
        }
        BatchedHudBuffer.INSTANCE.setBlitRegions(COVERAGE.snapshot());
    }

    private static void drawIsolatedHud(MinecraftClient client) {
        HudState state = isolatedHud;
        if (state == null || !state.valid || editedHudTransform == null) return;
        var window = client.getWindow();
        PHAZE_EDITED_HUD_BUFFER.drawCached(editedHudTransform, state.anchorX(), state.y,
                state.pixelScale((float) window.getScaleFactor()));
    }

    private static String getCachedHudText(RectHudModule module, Supplier<String> supplier) {
        HudState state = HUD.state(module);
        if (!module.isEnabled()) return "";
        long now = lastFrameNanos;
        long interval = HUD_TEXT_THROTTLE_NS;
        if (module instanceof MovementSpeedHud speed && speed.useAverageVelocity.isValue()) {
            interval = Math.min(interval, 1_000_000_000L / Math.max(1, speed.averagingPeriod.getInt()));
        }
        boolean throttledDue = now - state.cachedTextAt >= interval;
        if (state.cachedText == null || throttledDue) {
            state.cachedText = supplier.get();
            state.cachedTextAt = now;
        }
        return state.cachedText;
    }

    static HudState layout(RectHudModule module, HudFrame frame, float baseWidth, float baseHeight) {
        HudState state = HUD.state(module);
        state.baseWidth = baseWidth;
        state.baseHeight = baseHeight;
        state.measure(frame.guiScale());
        state.syncPosition(frame.guiScale());
        float factor = state.coordinateScale(frame.guiScale());
        float x = MathHelper.clamp(state.x, 0, frame.maxX(state));
        float y = MathHelper.clamp(state.y, 0, frame.maxY(state));
        if (x != state.x) module.setHudX(x / factor);
        if (y != state.y) module.setHudY(y / factor);
        state.x = x;
        state.y = y;
        state.valid = state.width > 0 && state.height > 0;
        if (state.valid && !PHAZE_HUD_PASS.isBatchPass()) EDITOR.update(state, frame);
        return state;
    }

    private static void renderRectHud(
            DrawContext context,
            MinecraftClient client,
            RectHudModule module,
            String text,
            HudFrame frame
    ) {
        float height = module.textPanelHeight(client.textRenderer.fontHeight);
        float width = module.textPanelWidth(getHudTextWidth(client, text, HUD_TEXT_SIZE) + PanelContent.iconSpace(module));
        if (hasServerIcon(module)) width += height;
        HudState state = renderRectHud(context, client, module, text, frame, width, height);
        if (module instanceof ServerAddressHud address && address.displayServerIcon.isValue()) {
            address.renderServerIcon(context, state.x, state.y, height * module.getRenderHudScale(), frame.inverseGuiScale());
        }
    }

    private static boolean hasServerIcon(RectHudModule module) {
        return module instanceof ServerAddressHud address && address.displayServerIcon.isValue() && address.getServerInfo() != null;
    }

    static HudState renderRectHud(
            DrawContext context,
            MinecraftClient client,
            RectHudModule module,
            String text,
            HudFrame frame,
            float baseWidth,
            float baseHeight
    ) {
        HudState state = layout(module, frame, baseWidth, baseHeight);
        float x = state.x, y = state.y, scale = module.getRenderHudScale();
        if (module instanceof BossBarHud && frame.chatEditing() && !BossBarHud.getInstance().hasLiveBars()) {
            ((BossBarHudAccess) client.inGameHud.getBossBarHud()).phaze$renderPreview(context);
        }

        float textY = textPanelY(baseHeight);

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());

            context.getMatrices().pushMatrix();
            try {
                context.getMatrices().translate(x, y);
                context.getMatrices().scale(scale, scale);

                HudBackground.draw(context, client, state, frame);
                if (module instanceof HudContent content) content.paint(context, client, frame.chatEditing());
            } finally {
                context.getMatrices().popMatrix();
            }

            int textColor = module.textColor.getColor();
            if (module instanceof MemoryHud memoryHud) {
                textColor = memoryHud.getMemoryColor();
            } else if (module instanceof HealthIndicator) {
                int healthColor = ((HealthIndicator) module).getCurrentHpColor();
                if (healthColor != HUD_TEXT_COLOR) {
                    textColor = healthColor;
                }
            } else if (module instanceof TpsHud) {
                int tpsColor = ((TpsHud) module).getColor();
                if (tpsColor != HUD_TEXT_COLOR) {
                    textColor = tpsColor;
                }
            }

            if (module instanceof PackDisplayHud packDisplay) {
                renderPackDisplayText(context, client, packDisplay, x, y, baseHeight, scale, textColor);
            } else if (!text.isEmpty() && !(module instanceof BossBarHud)) {
                float textX = RectHudModule.textPanelX(baseWidth + (hasServerIcon(module) ? baseHeight : 0),
                        getHudTextWidth(client, text, HUD_TEXT_SIZE) + PanelContent.iconSpace(module));
                PanelContent.draw(context, client, module, text, x, y, scale, textX, textY, textColor);
            }

        } finally {
            context.getMatrices().popMatrix();
        }
        return state;
    }

    private static void renderPackDisplayText(
            DrawContext context,
            MinecraftClient client,
            PackDisplayHud module,
            float x,
            float y,
            float baseHeight,
            float scale,
            int textColor
    ) {
        net.minecraft.text.Text title = module.getNameText(client);
        float panelWidth = module.getPanelBaseWidth(client);
        int textX = module.getLineX(panelWidth, -1);
        boolean hasDescription = module.hasDescription(client);
        float titleY = (baseHeight - module.getContentTextHeight()) * 0.5f;

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            context.drawText(client.textRenderer, title, textX, Math.round(titleY), textColor, module.textShadow.isValue());

            if (hasDescription) {
                float lineY = titleY + 11;
                int index = 0;
                for (Text line : module.getDescriptionLines(client)) {
                    textX = module.getLineX(panelWidth, index++);
                    context.drawText(client.textRenderer, line, textX, Math.round(lineY), textColor, module.textShadow.isValue());
                    lineY += 11;
                }
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    private static void renderConsumableHud(
            DrawContext context,
            MinecraftClient client,
            Consumable module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        Consumable.Layout layout = module.computeLayout(frame.chatEditing());
        if (layout.entries().isEmpty()) {
            return;
        }

        float baseWidth = layout.baseWidth();
        float baseHeight = layout.baseHeight();

        HudState state = layout(module, frame, baseWidth, baseHeight);
        float x = state.x, y = state.y, scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);

            HudBackground.draw(context, client, state, frame);

            for (Consumable.IconEntry entry : layout.entries()) {
                if ((entry.fill() >>> 24) != 0) {
                    renderSolidHudBackground(context, entry.x(), entry.y(), entry.width(), entry.height(),
                            entry.fill(), module.cornerRounding.getValue());
                }
                if (entry.thickness() > 0.0F) {
                    HudPaint.drawBorder(context, entry.x(), entry.y(), entry.width(), entry.height(),
                            entry.edge(), entry.thickness(), module.cornerRounding.getValue());
                }
                module.drawEntry(context, client, entry);
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    private static void renderPingHud(
            DrawContext context,
            MinecraftClient client,
            PingHud module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        PanelContent.PingLine line = PanelContent.PingLine.read(module, client);
        boolean bars = module.signalBars.isValue();
        float textWidth = line.width(client);
        float baseWidth = bars ? Math.max(28, textWidth + 8) : module.textPanelWidth(textWidth);
        float height = module.textPanelHeight(client.textRenderer.fontHeight);
        float baseHeight = bars ? Math.max(28, height + 10) : height;
        HudState origin = renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);

        float scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(origin.x, origin.y);
            context.getMatrices().scale(scale, scale);
            line.draw(context, client, module, RectHudModule.textPanelX(baseWidth, textWidth),
                    bars ? 15 + textPanelY(baseHeight - 15) : textPanelY(baseHeight), baseWidth);
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    private static void renderTrapTimerHud(
            DrawContext context,
            MinecraftClient client,
            TrapTimer module,
            Text text,
            HudFrame frame
    ) {
        float baseWidth = module.textPanelWidth(client.textRenderer.getWidth(text));
        float baseHeight = module.textPanelHeight(client.textRenderer.fontHeight);
        module.ensureDefaultHudPosition(frame.screenWidth(), frame.screenHeight(), baseWidth, baseHeight);

        HudState origin = renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);
        float x = origin.x;
        float y = origin.y;
        float scale = module.getRenderHudScale();

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            float textX = RectHudModule.textPanelX(baseWidth, client.textRenderer.getWidth(text));
            float textY = textPanelY(baseHeight);
            context.drawText(client.textRenderer, text, Math.round(textX), Math.round(textY), module.textColor.getColor(), module.textShadow.isValue());
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    private static boolean shouldBypassHudBatchingForCurrentScreen(MinecraftClient client) {
        return client != null
                && client.world != null
                && client.currentScreen != null
                && !(client.currentScreen instanceof ChatScreen)
                && !(client.currentScreen instanceof MenuScreen);
    }

    static float snapAndAnnounceHudScale(Module module, float rawScale, float minScale, float maxScale) {
        float clamped = MathHelper.clamp(rawScale, minScale, maxScale);
        boolean canReachDefault = minScale <= 1.0F && maxScale >= 1.0F;
        boolean snapped = canReachDefault && clamped >= 0.92F && clamped <= 1.08F;
        float value = snapped ? 1.0F : clamped;
        ScaleSnapOverlay.show(value, snapped, module.getVisibleName() + " Scale");
        return value;
    }

    private static void renderZoomLevel(DrawContext context, MinecraftClient client, float screenWidth, float screenHeight) {
        if (!Zoom.getInstance().isShowCurrentZoom() || !Zoom.isZoomActive()) {
            return;
        }

        String displayText = Zoom.getInstance().getFormattedZoomLevel();

        float textWidth = client.textRenderer.getWidth(displayText);
        float x = (screenWidth - textWidth) / 2.0f;
        float y = screenHeight - 50.0f;

        context.drawText(client.textRenderer, Text.literal(displayText), (int)x, (int)y, 0xFFFFFFFF, true);
    }
    private static void renderPaperDollHud(DrawContext context, HudFrame frame) {
        PaperDoll module = PaperDoll.getInstance();
        if (module == null || !module.isEnabled()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null || mc.options == null) return;
        if (mc.options.hudHidden) return;

        boolean chatEditing = mc.currentScreen instanceof ChatScreen;
        Entity subject = PaperDollRenderer.subject(mc);
        if (subject == null || !chatEditing && PaperDollRenderer.isHidden(mc, module, subject)) return;

        HudState state = layout(module, frame, PaperDoll.BASE_WIDTH, PaperDoll.BASE_HEIGHT);
        float scale = module.getRenderHudScale();
        float panelX = state.x / frame.guiScale(), panelY = state.y / frame.guiScale();
        float panelW = state.width / frame.guiScale();
        PaperDollRenderer.draw(context, module, subject,
                panelX + panelW * 0.5F, panelY + PaperDoll.FEET_Y * scale,
                PaperDoll.BASE_DOLL_SIZE * scale, mc.getRenderTickCounter().getTickProgress(true));
    }

    private static final int PHAZE_INV_SLOT = 18;
    private static final int PHAZE_INV_ICON = 16;
    private static final int PHAZE_INV_BORDER = 7;
    private static final Identifier PHAZE_INV_PANEL_SPRITE = Identifier.of("phaze", "shulker_box_tooltip");

    private static void renderInventoryHud(
            DrawContext context,
            MinecraftClient client,
            InventoryHud module,
            HudFrame frame
    ) {
        if (module == null || !module.isEnabled() || client == null || client.player == null || client.options == null) {
            return;
        }
        if (client.options.hudHidden) {
            return;
        }

        if (!module.visible(client, frame.chatEditing())) return;
        int border = module.compact.isValue() ? 0 : PHAZE_INV_BORDER;
        float baseWidth = border * 2.0F + PHAZE_INV_SLOT * 9.0F;
        float baseHeight = border * 2.0F + PHAZE_INV_SLOT * 3.0F;
        HudState state = layout(module, frame, baseWidth, baseHeight);
        float panelX = state.x, panelY = state.y, scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            context.getMatrices().translate(panelX, panelY);
            context.getMatrices().scale(scale, scale);

            if (module.background.isValue() && module.compact.isValue()) {
                context.fill(0, 0, (int) baseWidth, (int) baseHeight, module.getResolvedBackgroundColor(client));
                if (module.showGrid.isValue()) {
                    for (int row = 0; row < 3; row++) {
                        for (int col = 0; col < 9; col++) {
                            int left = col * PHAZE_INV_SLOT + 1, top = row * PHAZE_INV_SLOT + 1;
                            context.fill(left, top, left + PHAZE_INV_ICON, top + PHAZE_INV_ICON, module.gridColor.getColor());
                        }
                    }
                }
            } else if (module.background.isValue()) {
                context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, PHAZE_INV_PANEL_SPRITE, 0, 0,
                        (int) baseWidth, (int) baseHeight, module.tintPanel.isValue() ? module.getResolvedBackgroundColor(client) : 0xFFFFFFFF);
            }
            HudPaint.drawBorder(context, module, 0, 0, baseWidth, baseHeight);
            module.renderItems(context, client, border + 1, PHAZE_INV_SLOT, module.drawCounts.isValue());
        } finally {
            context.getMatrices().popMatrix();
        }
    }
}
