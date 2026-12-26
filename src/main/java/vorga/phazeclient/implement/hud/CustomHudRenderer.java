package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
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
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCachedTransform;
import vorga.phazeclient.api.system.hud.HudRefreshPolicy;
import vorga.phazeclient.api.system.hud.HudRenderModes;
import vorga.phazeclient.api.system.hud.Render2DState;
import vorga.phazeclient.api.system.shape.ShapeProperties;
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
import vorga.phazeclient.implement.features.modules.other.HealthIndicator;
import vorga.phazeclient.implement.features.modules.other.HudOptimizer;
import vorga.phazeclient.implement.features.modules.other.TrapTimer;
import vorga.phazeclient.implement.features.modules.other.Zoom;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.ScaleSnapOverlay;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.hud.HudInfoText.getDayCounterText;
import static vorga.phazeclient.implement.hud.HudInfoText.getSessionText;
import static vorga.phazeclient.implement.hud.HudInfoText.getSprintHudText;
import static vorga.phazeclient.implement.hud.HudInfoText.getTimeHudText;
import static vorga.phazeclient.implement.hud.HudInfoText.getWailaIcon;
import static vorga.phazeclient.implement.hud.HudInfoText.getWailaText;
import static vorga.phazeclient.implement.hud.HudInfoText.wrapTextWithBrackets;
import static vorga.phazeclient.implement.hud.HudPaint.getClampedHudCornerRadius;
import static vorga.phazeclient.implement.hud.HudPaint.renderSolidHudBackground;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderScaledHudTextColored;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_COLOR;
import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudStyle.textPanelY;

public final class CustomHudRenderer {
    private static final long HUD_TEXT_THROTTLE_MS = 50L;
    private static final HudRegistry HUD = new HudRegistry();
    private static final HudEditor EDITOR = new HudEditor(HUD);
    private static HudState isolatedHud;
    private static boolean typingInChat;
    private static final KeyOverlay KEY_OVERLAY = new KeyOverlay();
    private static KeyLayout keyLayout;
    private static int keyLayoutSignature;
    private static List<ShapeProperties> keyBlurRects;

    private static void prepareKeys(KeystrokesHud module) {
        int signature = KeyLayout.signature(module);
        if (keyLayout != null && signature == keyLayoutSignature) return;
        keyLayoutSignature = signature;
        keyLayout = KeyLayout.of(module);
        keyBlurRects = keyLayout.boxes().stream()
                .map(box -> createKeystrokeBlurRect(box.x(), box.y(), box.width(), box.height())).toList();
    }

    public static void initializePanels(List<Module> modules) {
        EDITOR.reset(false);
        selectIsolatedHud(null);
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

    private static final HudBuffer PHAZE_EDITED_HUD_BUFFER = new HudBuffer(org.lwjgl.opengl.GL11C.GL_LINEAR);
    private static HudCachedTransform editedHudTransform;
    private static ChatScreen lastHudEditorScreen;
    private static double lastHudGuiScale = -1;
    private static int lastHudFramebufferWidth = -1;
    private static int lastHudFramebufferHeight = -1;
    private static final Deque<Long> LEFT_CLICKS = new ArrayDeque<>();
    private static final Deque<Long> ACCEPTED_LEFT_CLICKS = new ArrayDeque<>();
    private static final Deque<Long> RIGHT_CLICKS = new ArrayDeque<>();
    private static boolean renderedThisFrame = false;
    private static boolean wasLeftMouseDown = false;
    private static boolean wasRightMouseDown = false;
    private static long lastFrameNanos = -1L;
    private static float cachedFrameDeltaSeconds = 0.0f;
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
            buffer.beginCapture();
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
            selectIsolatedHud(null);
            BatchedHudBuffer.INSTANCE.invalidate();
            lastHudEditorScreen = editor;
            ScaleSnapOverlay.hide();
        }
        for (HudState state : HUD.inputOrder()) {
            boolean hidden = !state.owner.isEnabled() || hiddenWhileTyping(state.owner);
            if (!editing || !state.valid || hidden) EDITOR.cancel(state);
            if (hidden && state.valid) {
                state.valid = false;
                BatchedHudBuffer.INSTANCE.invalidate();
            }
        }
        if (!editing || isolatedHud != null && !isolatedHud.valid || !HudOptimizer.getInstance().isEnabled()) {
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
            if (!editing) EDITOR.reset(mousePressed(client));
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
        try {
            draw(context);
        } catch (RuntimeException | Error failure) {
            PHAZE_HUD_PASS.reset();
            try { Blur.INSTANCE.endCachedFrame(); } catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        try (Render2DState state = Render2DState.capture()) {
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
            boolean hasActiveHudBlurThisFrame = !hudHidden && prescanBlurStateFlips();
            if (hasActiveHudBlurThisFrame) {
                draw(context);
                Blur.INSTANCE.captureBaseFrameForBlur();
            }

            if (hudHidden || !HUD.hasEnabledPanel(client.currentScreen instanceof ChatScreen)) {
                BatchedHudBuffer.INSTANCE.invalidate();
            } else if (!HudOptimizer.getInstance().isEnabled()) {
                BatchedHudBuffer.INSTANCE.invalidate();
                renderHudInternal(context);
            } else if (shouldBypassHudBatchingForCurrentScreen(client)) {
                BatchedHudBuffer.INSTANCE.invalidate();
                renderHudInternal(context);
            } else {
                int configuredRefreshRate = HudOptimizer.getInstance().refreshRate.getInt();
                int effectiveRefreshRate = HudRefreshPolicy.batch(configuredRefreshRate,
                        hasActiveHudBlurThisFrame, HudOptimizer.getInstance().blurBackgroundFps.getInt());
                BatchedHudBuffer.INSTANCE.setTargetFps(effectiveRefreshRate);

                PHAZE_HUD_PASS.run(HudRenderModes.Mode.LOGIC, () -> renderHudInternal(context));
                boolean shouldRefresh = BatchedHudBuffer.INSTANCE.shouldRefresh(false);

                if (shouldRefresh) {
                    draw(context);
                    for (HudState state : HUD.inputOrder()) if (state != isolatedHud) state.valid = false;
                    PHAZE_HUD_PASS.run(HudRenderModes.Mode.CAPTURE, () -> {
                        BatchedHudBuffer.INSTANCE.beginCapture();
                        if (!BatchedHudBuffer.INSTANCE.isCaptureActive()) return;
                        boolean successful = false;
                        try {
                            try {
                                renderHudInternal(context);
                                prepareBatchedHudBlit(client);
                            } finally {
                                draw(context);
                            }
                            successful = true;
                        } finally {
                            BatchedHudBuffer.INSTANCE.endCapture(successful);
                        }
                    });
                }
                if (isolatedHud != null && !isolatedHud.valid) {
                    EDITOR.cancel(isolatedHud);
                    selectIsolatedHud(null);
                }
                BatchedHudBuffer.INSTANCE.blit();
                drawIsolatedHud(client);
                float inverseGuiScale = 1.0F / Math.max(1.0F, (float) client.getWindow().getScaleFactor());
                renderLiveKeystrokeAnimation(context, client, inverseGuiScale);
                if (client.currentScreen instanceof ChatScreen) {
                    renderLiveHudEditor(context, client);
                    EDITOR.guides.draw(context, client.getWindow().getWidth(), client.getWindow().getHeight(), inverseGuiScale);
                }
            }
        }
        Blur.INSTANCE.endCachedFrame();

        if (client != null && client.options != null && !client.options.hudHidden) {
            float screenWidth = client.getWindow().getScaledWidth();
            float screenHeight = client.getWindow().getScaledHeight();
            renderZoomLevel(context, client, screenWidth, screenHeight);
        }

        if (client != null && client.currentScreen instanceof ChatScreen) {
            ScaleSnapOverlay.render(context);
        }

        draw(context);
    }

    private static void renderHudInternal(DrawContext context) {
        boolean firstCallThisFrame = !renderedThisFrame;
        boolean lastCallThisFrame = !PHAZE_HUD_PASS.isBatchPass();
        renderedThisFrame = true;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.options == null || client.options.hudHidden) {
            return;
        }

        float deltaSeconds;
        if (firstCallThisFrame) {
            long now = System.nanoTime();
            if (lastFrameNanos < 0L) {
                lastFrameNanos = now;
            }
            deltaSeconds = MathHelper.clamp((now - lastFrameNanos) / 1_000_000_000.0f, 0.0f, 0.10f);
            lastFrameNanos = now;
            cachedFrameDeltaSeconds = deltaSeconds;
        } else {
            deltaSeconds = cachedFrameDeltaSeconds;
        }

        float guiScale = (float) client.getWindow().getScaleFactor();
        if (guiScale <= 0.0f) {
            guiScale = 1.0f;
        }
        float inverseGuiScale = 1.0f / guiScale;
        float screenWidth = client.getWindow().getWidth();
        float screenHeight = client.getWindow().getHeight();
        if (screenWidth <= 2.0f || screenHeight <= 2.0f) {
            return;
        }
        boolean chatEditing = client.currentScreen instanceof ChatScreen;
        double mouseX = client.mouse.getX();
        double mouseY = client.mouse.getY();
        boolean mouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean rightMouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        boolean gameplayInput = client.currentScreen == null && client.player != null && client.world != null;
        HudFrame frame = new HudFrame(chatEditing, mouseX, mouseY, mouseDown, deltaSeconds, guiScale,
                screenWidth, screenHeight, client.getWindow().getScaledHeight());
        if (firstCallThisFrame) {
            updateClicksPerSecond(mouseDown, rightMouseDown, gameplayInput, gameplayInput && client.player.isUsingItem());
            KEY_OVERLAY.advance(client, mouseDown, rightMouseDown, lastFrameNanos);
            EDITOR.begin(frame);
        }
        if (PHAZE_HUD_PASS.isLogicOnlyPass()) {
            updateCachedHudInteractions(frame);
            EDITOR.finish(frame);
            return;
        }

        String fpsText = getCachedHudText(FpsHud.getInstance(), () -> {
            int fps = client.getCurrentFps();
            return FpsHud.getInstance().reverseOrder.isValue() ? fps + " FPS" : "FPS: " + fps;
        });
        final String fpsTextWrapped = wrapTextWithBrackets(fpsText, FpsHud.getInstance());
        renderBufferedHud(context, FpsHud.getInstance(), () ->
                renderRectHud(context, client, FpsHud.getInstance(), fpsTextWrapped, frame));
        String cpsText = getCachedHudText(CpsHud.getInstance(), () -> {
            CpsHud cpsHud = CpsHud.getInstance();
            int left = (cpsHud.ignoreCancelledClicks.isValue() ? ACCEPTED_LEFT_CLICKS : LEFT_CLICKS).size();
            return cpsHud.formatCounts(left, RIGHT_CLICKS.size());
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
        renderBufferedHud(context, KeystrokesHud.getInstance(), () ->
                renderKeystrokesHud(context, client, KeystrokesHud.getInstance(), frame));
        renderBufferedHud(context, PotionHud.getInstance(), () ->
                PotionRenderer.draw(context, client, PotionHud.getInstance(), frame));
        String dayText = getCachedHudText(DayCounterHud.getInstance(), () -> getDayCounterText(client));
        final String dayTextWrapped = wrapTextWithBrackets(dayText, DayCounterHud.getInstance());
        renderBufferedHud(context, DayCounterHud.getInstance(), () ->
                renderRectHud(context, client, DayCounterHud.getInstance(), dayTextWrapped, frame));
        String timeText = getTimeHudText(TimeHud.getInstance(), client);
        final String timeTextWrapped = wrapTextWithBrackets(timeText, TimeHud.getInstance());
        renderBufferedHud(context, TimeHud.getInstance(), () ->
                renderRectHud(context, client, TimeHud.getInstance(), timeTextWrapped, frame));
        String sessionText = getSessionText(SessionTimeHud.getInstance());
        final String sessionTextWrapped = wrapTextWithBrackets(sessionText, SessionTimeHud.getInstance());
        renderBufferedHud(context, SessionTimeHud.getInstance(), () ->
                renderRectHud(context, client, SessionTimeHud.getInstance(), sessionTextWrapped, frame));

        String memoryText = MemoryHud.getInstance().getMemoryText();
        final String memoryTextWrapped = wrapTextWithBrackets(memoryText, MemoryHud.getInstance());
        renderBufferedHud(context, MemoryHud.getInstance(), () ->
                renderRectHud(context, client, MemoryHud.getInstance(), memoryTextWrapped, frame));

        String tpsText = TpsHud.getInstance().getFormattedText();
        final String tpsTextWrapped = wrapTextWithBrackets(tpsText, TpsHud.getInstance());
        renderBufferedHud(context, TpsHud.getInstance(), () ->
                renderRectHud(context, client, TpsHud.getInstance(), tpsTextWrapped, frame));

        String comboText = ComboCounterHud.getInstance().getComboText();
        final String comboTextWrapped = wrapTextWithBrackets(comboText, ComboCounterHud.getInstance());
        renderBufferedHud(context, ComboCounterHud.getInstance(), () ->
                renderRectHud(context, client, ComboCounterHud.getInstance(), comboTextWrapped, frame));

        String serverAddressText = ServerAddressHud.getInstance().getServerAddress();
        final String serverAddressTextWrapped = wrapTextWithBrackets(serverAddressText, ServerAddressHud.getInstance());
        renderBufferedHud(context, ServerAddressHud.getInstance(), () ->
                renderRectHud(context, client, ServerAddressHud.getInstance(), serverAddressTextWrapped, frame));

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

        ItemStack wailaIcon = WailaHud.getInstance().isEnabled() ? getWailaIcon(client) : null;
        String wailaText = getCachedHudText(WailaHud.getInstance(), () -> {
            if (client.player == null) return "";
            return getWailaText(client);
        });
        final String wailaTextWrapped = wrapTextWithBrackets(wailaText, WailaHud.getInstance());
        renderBufferedHud(context, WailaHud.getInstance(), () ->
                renderWailaHud(context, client, WailaHud.getInstance(), wailaTextWrapped, wailaIcon, frame));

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
                context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
                context.getMatrices().translate(origin.x, origin.y);
                float iconScale = packDisplay.getRenderHudScale() * packDisplay.getPanelBaseHeight() / PackDisplayHud.ICON_SIZE;
                context.getMatrices().scale(iconScale, iconScale);
                packDisplay.drawPackIcon(context);
                context.getMatrices().popMatrix();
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

        if (lastCallThisFrame) {
            EDITOR.finish(frame);
            if (chatEditing) {
                renderLiveHudEditor(context, client);
                EDITOR.guides.draw(context, screenWidth, screenHeight, inverseGuiScale);
            }
        }
    }

    private static void renderBufferedHud(DrawContext context, RectHudModule module, Runnable renderLogic) {
        HUD.registerInput(module);
        if (!module.isEnabled() || hiddenWhileTyping(module)) return;
        renderBufferedHudInternal(context, module, renderLogic);
    }

    private static boolean prescanBlurStateFlips() {
        boolean anyBlur = false;
        for (HudState state : HUD.panels()) {
            boolean current = state.owner.hasActiveBackgroundBlur();
            if (current && !anyBlur && state.owner.isEnabled()) anyBlur = true;
            if (state.previousBlur != current) {
                state.previousBlur = current;
                BatchedHudBuffer.INSTANCE.invalidate();
                if (isolatedHud == state) {
                    PHAZE_EDITED_HUD_BUFFER.invalidate();
                    editedHudTransform = null;
                }
            }
        }
        return anyBlur;
    }

    static boolean hiddenWhileTyping(RectHudModule module) {
        return typingInChat && !module.showWhileTyping.isValue();
    }

    private static void renderBufferedHudInternal(DrawContext context, RectHudModule module, Runnable renderLogic) {
        HudState state = HUD.state(module);
        if (!PHAZE_HUD_PASS.isBatchPass() || state != isolatedHud) {
            state.valid = false;
            renderLogic.run();
            if (!state.valid) module.setHudLayoutSize(0, 0);
            return;
        }
        boolean blur = module.hasActiveBackgroundBlur();
        int fps = HudRefreshPolicy.edited(HudOptimizer.getInstance().refreshRate.getInt(), blur,
                HudOptimizer.getInstance().blurBackgroundFps.getInt());
        if (!PHAZE_EDITED_HUD_BUFFER.shouldUpdate(fps)) return;

        draw(context);
        state.valid = false;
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
        // The degree readout and bearings extend outside the draggable strip.
        int bleed = owner instanceof DirectionHud d ? Math.max(d.topInset(), d.bottomInset()) : 0;
        return Math.max(4, scale * Math.max(4, bleed + 1));
    }

    private static HudCachedTransform captureEditedHudTransform(MinecraftClient client) {
        HudState state = isolatedHud;
        float scale = state.pixelScale((float) client.getWindow().getScaleFactor());
        int framebufferWidth = client.getWindow().getFramebufferWidth();
        int framebufferHeight = client.getWindow().getFramebufferHeight();
        float padding = state.owner instanceof PaperDoll ? Math.max(framebufferWidth, framebufferHeight)
                : capturePadding(state.owner, scale);
        return HudCachedTransform.capture(state.anchorX(), state.y, state.width, state.height,
                scale, padding, framebufferWidth, framebufferHeight);
    }

    private static void prepareBatchedHudBlit(MinecraftClient client) {
        int width = client.getWindow().getFramebufferWidth(), height = client.getWindow().getFramebufferHeight();
        var coverage = new vorga.phazeclient.api.system.hud.HudBlitRegions(width, height);
        float sx = width / (float) client.getWindow().getWidth(), sy = height / (float) client.getWindow().getHeight();
        float guiScale = (float) client.getWindow().getScaleFactor();
        for (HudState state : HUD.inputOrder()) {
            if (state == isolatedHud || !state.valid || !state.owner.isEnabled()) continue;
            if (state.owner instanceof PaperDoll) {
                coverage.add(0, 0, width, height, 0);
                break;
            }
            float padding = capturePadding(state.owner, state.pixelScale(guiScale)) * Math.max(sx, sy);
            coverage.add(state.x * sx, state.y * sy, state.width * sx, state.height * sy, padding);
        }
        BatchedHudBuffer.INSTANCE.setBlitRegions(coverage.snapshot());
    }

    private static void drawIsolatedHud(MinecraftClient client) {
        HudState state = isolatedHud;
        if (state == null || !state.valid || editedHudTransform == null) return;
        PHAZE_EDITED_HUD_BUFFER.drawCached(editedHudTransform, state.anchorX(), state.y,
                state.pixelScale((float) client.getWindow().getScaleFactor()));
    }

    private static String getCachedHudText(RectHudModule module, Supplier<String> supplier) {
        HudState state = HUD.state(module);
        if (!module.isEnabled()) return "";
        long now = System.currentTimeMillis();
        long interval = HUD_TEXT_THROTTLE_MS;
        if (module instanceof MovementSpeedHud speed && speed.useAverageVelocity.isValue()) {
            interval = Math.min(interval, 1000L / Math.max(1, speed.averagingPeriod.getInt()));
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
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());

        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);

        HudBackground.draw(context, client, state, frame);
        if (module instanceof HudContent content) content.paint(context, client, frame.chatEditing());
        context.getMatrices().popMatrix();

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

        context.getMatrices().popMatrix();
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
        context.getMatrices().popMatrix();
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
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
        context.getMatrices().pushMatrix();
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
        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();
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
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);
        float textX = RectHudModule.textPanelX(baseWidth, client.textRenderer.getWidth(text));
        float textY = textPanelY(baseHeight);
        context.drawText(client.textRenderer, text, Math.round(textX), Math.round(textY), module.textColor.getColor(), module.textShadow.isValue());
        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();
    }

    private static boolean shouldBypassHudBatchingForCurrentScreen(MinecraftClient client) {
        return client != null
                && client.world != null
                && client.currentScreen != null
                && !(client.currentScreen instanceof ChatScreen)
                && !(client.currentScreen instanceof MenuScreen);
    }

    private static void renderKeystrokesHud(
            DrawContext context,
            MinecraftClient client,
            KeystrokesHud module,
            HudFrame frame
    ) {
        if (!module.isEnabled()) {
            return;
        }

        prepareKeys(module);
        if (keyLayout.boxes().isEmpty()) {
            return;
        }
        float baseWidth = keyLayout.width();
        float baseHeight = keyLayout.height();
        HudState origin = renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);

        float x = origin.x;
        float y = origin.y;
        float scale = module.getRenderHudScale();
        int idleColor = module.background.isValue()
                ? origin.backgroundColor
                : 0x00000000;

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);
        renderKeystrokeButtonBlur(context, module, scale);
        if (!PHAZE_HUD_PASS.isBatchPass()) {
            KEY_OVERLAY.draw(context, client, module, keyLayout, idleColor, LEFT_CLICKS.size(), RIGHT_CLICKS.size());
        }
        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();
    }


    private static void renderLiveKeystrokeAnimation(
            DrawContext context,
            MinecraftClient client,
            float inverseGuiScale
    ) {
        KeystrokesHud module = KeystrokesHud.getInstance();
        if (context == null || client == null || module == null || !module.isEnabled() || hiddenWhileTyping(module)) {
            return;
        }

        prepareKeys(module);
        if (keyLayout.boxes().isEmpty()) return;
        HudState origin = HUD.state(module);
        if (!origin.valid) return;
        float x = origin.x;
        float y = origin.y;
        float scale = module.getRenderHudScale();

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);
        KEY_OVERLAY.draw(context, client, module, keyLayout, origin.backgroundColor,
                LEFT_CLICKS.size(), RIGHT_CLICKS.size());
        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();
    }

    private static void renderKeystrokeButtonBlur(DrawContext context, KeystrokesHud module, float scale) {
        if (!module.background.isValue()) {
            return;
        }
        float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
        if (blurRadius <= 0.0f) {
            return;
        }
        float safeScale = Math.max(scale, 1.0f);
        float normalizedBlurRadius = blurRadius;
        float blurQuality = HudBackground.getOptimizedHudBlurQuality(normalizedBlurRadius);
        if (blurQuality <= 0.0f) {
            return;
        }
        long blurStateKey = HudBackground.makeHudBlurStateKey(normalizedBlurRadius, safeScale, 0.0f, 0.0f, keyLayout.width(), keyLayout.height());
        Blur.INSTANCE.registerHudBlurState(HUD.state(module).blurSlot, blurStateKey ^ keyLayoutSignature);
        for (ShapeProperties shape : keyBlurRects) {
            shape.setMatrix(context.getMatrices());
            shape.setQuality(blurQuality);
            shape.getRound().set(getClampedHudCornerRadius(
                    module.cornerRounding.getValue(), shape.getWidth(), shape.getHeight()));
        }
        Blur.INSTANCE.renderCachedBatch(keyBlurRects);
    }

    private static ShapeProperties createKeystrokeBlurRect(float x, float y, float width, float height) {
        return ShapeProperties.create(null, x, y, width, height)
                .round(0.0f)
                .softness(0.0f)
                .color(0xFFFFFFFF)
                .build();
    }

    private static void updateClicksPerSecond(boolean mouseDown, boolean rightMouseDown, boolean gameplayInput, boolean usingItem) {
        if (!gameplayInput) {
            LEFT_CLICKS.clear();
            ACCEPTED_LEFT_CLICKS.clear();
            RIGHT_CLICKS.clear();
            wasLeftMouseDown = false;
            wasRightMouseDown = false;
            return;
        }

        long nowMs = System.currentTimeMillis();
        if (mouseDown && !wasLeftMouseDown) {
            LEFT_CLICKS.addLast(nowMs);
            if (!usingItem) ACCEPTED_LEFT_CLICKS.addLast(nowMs);
        }
        wasLeftMouseDown = mouseDown;

        while (!LEFT_CLICKS.isEmpty() && nowMs - LEFT_CLICKS.peekFirst() > 1000L) {
            LEFT_CLICKS.removeFirst();
        }
        while (!ACCEPTED_LEFT_CLICKS.isEmpty() && nowMs - ACCEPTED_LEFT_CLICKS.peekFirst() > 1000L) {
            ACCEPTED_LEFT_CLICKS.removeFirst();
        }

        if (rightMouseDown && !wasRightMouseDown) {
            RIGHT_CLICKS.addLast(nowMs);
        }
        wasRightMouseDown = rightMouseDown;

        while (!RIGHT_CLICKS.isEmpty() && nowMs - RIGHT_CLICKS.peekFirst() > 1000L) {
            RIGHT_CLICKS.removeFirst();
        }
    }

    static float snapAndAnnounceHudScale(Module module, float rawScale, float minScale, float maxScale) {
        float clamped = MathHelper.clamp(rawScale, minScale, maxScale);
        boolean canReachDefault = minScale <= 1.0F && maxScale >= 1.0F;
        boolean snapped = canReachDefault && clamped >= 0.92F && clamped <= 1.08F;
        float value = snapped ? 1.0F : clamped;
        ScaleSnapOverlay.show(value, snapped, module.getVisibleName() + " Scale");
        return value;
    }

    private static void renderWailaHud(
            DrawContext context,
            MinecraftClient client,
            WailaHud module,
            String text,
            ItemStack icon,
            HudFrame frame
    ) {
        float lineHeight = client.textRenderer.fontHeight + 1;
        float scale = module.getRenderHudScale();
        if (text.isBlank()) {
            if (!frame.chatEditing()) return;
            text = "Waila";
        }
        float padX = module.horizontalPadding.getInt();
        float padY = module.verticalPadding.getInt();
        String[] lines = text.split("\n");
        float maxTextWidth = 0.0f;
        for (String line : lines) {
            if (!line.isEmpty()) {
                maxTextWidth = Math.max(maxTextWidth, getHudTextWidth(client, line, HUD_TEXT_SIZE));
            }
        }

        float totalTextHeight = lines.length * lineHeight - 1;
        boolean showIcon = icon != null && !icon.isEmpty();
        float iconOffset = showIcon ? 19 : 0;
        float baseWidth = padX * 2 + iconOffset + maxTextWidth;
        float baseHeight = padY * 2 + Math.max(totalTextHeight, showIcon ? 16 : 0);

        HudState origin = renderRectHud(context, client, module, "", frame,
                baseWidth, baseHeight);

        float x = origin.x;
        float y = origin.y;

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());

        if (showIcon) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(x, y);
            context.getMatrices().scale(scale, scale);
            context.getMatrices().translate(padX, (baseHeight - 16) * 0.5f);
            context.drawItem(icon, 0, 0);
            draw(context);
            context.getMatrices().popMatrix();
        }

        float verticalOffset = (baseHeight - totalTextHeight) * 0.5f;
        float textXOffset = padX + iconOffset;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            renderScaledHudTextColored(context, client, line, x, y, textXOffset, verticalOffset + (i * lineHeight),
                    HUD_TEXT_SIZE, scale, module.textShadow.isValue(), i == 0 ? module.textColor.getColor() : module.lineColor(line));
        }

        context.getMatrices().popMatrix();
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
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
        context.getMatrices().pushMatrix();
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
        draw(context);
        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();
    }
}
