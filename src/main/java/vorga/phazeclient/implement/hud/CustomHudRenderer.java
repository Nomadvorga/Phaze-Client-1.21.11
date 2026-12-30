package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.cursor.HudCursorRelay;
import vorga.phazeclient.api.system.font.msdf.MsdfBatch;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.ChatAnimationFrameAccess;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;
import vorga.phazeclient.api.system.hud.HudRenderModes;
import vorga.phazeclient.api.system.hud.Render2DState;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.camera.Zoom;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.ScaleSnapOverlay;

import java.util.List;

public final class CustomHudRenderer {
    static final HudLabels LABELS = new HudLabels();
    private static final HudRegistry HUD = new HudRegistry();
    private static final HudEditor EDITOR = new HudEditor(HUD);
    static final HudLayers LAYERS = new HudLayers();
    private static boolean chatOpen;
    static final HudClicks CLICKS = new HudClicks();
    static final KeystrokesRenderer KEYS = new KeystrokesRenderer(CLICKS);

    public static void initializePanels(List<Module> modules) {
        if (lastFrameNanos != -1L) BatchedHudBuffer.INSTANCE.discardContent();
        resetSession();
        HUD.initialize(modules);
    }

    /** Keep module identity, layout settings and manual positions across world switches. */
    public static void releaseWorld() {
        resetSession();
        HudPanelRenderers.releaseWorld();
    }

    private static void resetSession() {
        resetPanels();
        lastHudEditorScreen = null;
        chatOpen = false;
        renderedThisFrame = false;
        PHAZE_HUD_PASS.reset();
        KEYS.reset();
    }

    static boolean registered(RectHudModule module) { return HUD.registered(module); }
    static HudState stateFor(RectHudModule module) { return HUD.state(module); }
    static HudEditor editor() { return EDITOR; }

    public static void tickPanels(MinecraftClient client) {
        List<RectHudModule> panels = HUD.contentPanels();
        for (int i = 0; i < panels.size(); i++) {
            RectHudModule panel = panels.get(i);
            if (panel.isEnabled()) ((HudContent) panel).tickHud(client);
        }
    }

    private static ChatScreen lastHudEditorScreen;
    private static double lastHudGuiScale = -1;
    private static int lastHudFramebufferWidth = -1;
    private static int lastHudFramebufferHeight = -1;
    private static boolean renderedThisFrame = false;
    private static long lastFrameNanos = -1L;
    private static final HudCadence CADENCE = new HudCadence();

    public static void settingsChanged() { CADENCE.settingsChanged(); }
    private static final HudRenderModes PHAZE_HUD_PASS = new HudRenderModes();

    private CustomHudRenderer() {}

    static void draw(DrawContext context) {
        GuiBatch.use(context);
        GuiBatch.flush();
    }

    public static void beginFrame(MinecraftClient client, DrawContext context) {
        renderedThisFrame = false;
        PHAZE_HUD_PASS.reset();
        HudCursorRelay.reset();
        Blur.INSTANCE.beginCachedFrame();
        boolean editing = client != null && client.currentScreen instanceof ChatScreen
                && client.options != null && !client.options.hudHidden;
        ChatScreen editor = editing ? (ChatScreen) client.currentScreen : null;
        setChatOpen(editing);
        if (editor != lastHudEditorScreen) {
            EDITOR.reset(mousePressed(client));
            LAYERS.selectIsolatedHud(null);
            BatchedHudBuffer.INSTANCE.invalidate();
            lastHudEditorScreen = editor;
            ScaleSnapOverlay.hide();
        }
        if (LAYERS.selected() != null && (!editing || !LAYERS.selected().valid)) {
            LAYERS.selectIsolatedHud(null);
        }
        if (client != null && client.getWindow() != null) {
            double guiScale = client.getWindow().getScaleFactor();
            int width = client.getWindow().getFramebufferWidth();
            int height = client.getWindow().getFramebufferHeight();
            if (guiScale != lastHudGuiScale || width != lastHudFramebufferWidth || height != lastHudFramebufferHeight) {
                EDITOR.reset(mousePressed(client));
                LAYERS.selectIsolatedHud(null);
                for (HudState state : HUD.inputOrder()) state.valid = false;
                BatchedHudBuffer.INSTANCE.invalidate();
                LAYERS.invalidateSelection();
                lastHudGuiScale = guiScale;
                lastHudFramebufferWidth = width;
                lastHudFramebufferHeight = height;
                ScaleSnapOverlay.hide();
            }
        }

        ExordiumAnimationBridge.beginHudFrame(context);
        HudPanelRenderers.beginVanillaFrame(client);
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
        MinecraftClient client = MinecraftClient.getInstance();
        boolean hidden = client == null || client.options == null || client.options.hudHidden;
        boolean editing = client != null && client.currentScreen instanceof ChatScreen;
        if ((hidden || !HUD.hasEnabledPanel(editing)) && !editing
                && (hidden || !Zoom.isZoomActive() || !Zoom.getInstance().isShowCurrentZoom())
                && vorga.phazeclient.base.util.PhazeAnnouncements.activeBanners().isEmpty()) {
            try {
                if (!renderedThisFrame) {
                    renderedThisFrame = true;
                    discardPanels();
                }
            } finally {
                try { Blur.INSTANCE.endCachedFrame(); }
                finally { PHAZE_HUD_PASS.reset(); }
            }
            return;
        }
        Render2DState state;
        boolean shared;
        try {
            shared = HudLayers.canShareGuiPass(context);
            if (shared) {
                GuiBatch.use(context);
                MsdfBatch.flush();
            } else draw(context);
            state = Render2DState.capture();
        } catch (RuntimeException | Error failure) {
            PHAZE_HUD_PASS.reset();
            try { Blur.INSTANCE.endCachedFrame(); } catch (RuntimeException | Error cleanup) { if (failure != cleanup) failure.addSuppressed(cleanup); }
            throw failure;
        }
        try (state) {
            boolean complete = false;
            try {
                renderCustomHud(context, shared);
                complete = true;
            } finally {
                try {
                    Blur.INSTANCE.endCachedFrame();
                } finally {
                    PHAZE_HUD_PASS.reset();
                    if (shared && complete && HudLayers.canShareGuiPass(context)) {
                        MsdfBatch.flush();
                        context.createNewRootLayer();
                    } else draw(context);
                }
            }
        }
    }

    private static void renderCustomHud(DrawContext context, boolean shared) {
        MinecraftClient client = MinecraftClient.getInstance();
        boolean hudHidden = client == null || client.options == null || client.options.hudHidden;

        vorga.phazeclient.implement.menu.AnnouncementOverlay.render(context);

        if (!renderedThisFrame) {
            renderedThisFrame = true;
            boolean editing = !hudHidden && client.currentScreen instanceof ChatScreen;
            if (hudHidden || !HUD.hasEnabledPanel(editing)) {
                discardPanels();
            } else {
                boolean blurred = prescanBlurStateFlips(editing);
                HudFrame frame = sampleFrame(client);
                if (frame == null) return;
                if (shouldBypassHudBatchingForCurrentScreen(client)) {
                    BatchedHudBuffer.INSTANCE.invalidate();
                    if (blurred) {
                        draw(context);
                        Blur.INSTANCE.captureBaseFrameForBlur(false);
                    }
                    renderHudInternal(context, client, frame);
                    EDITOR.finish(frame);
                } else {
                    updateCachedHudInteractions(frame);
                    EDITOR.finish(frame);
                    boolean world = client.currentScreen == null;
                    boolean events = CADENCE.eventsOnly(world, blurred, frame.nowNs());
                    BatchedHudBuffer.INSTANCE.setEventDriven(events);
                    if (CADENCE.changed(client, LABELS, CLICKS, events)) {
                        BatchedHudBuffer.INSTANCE.invalidate();
                    }
                    if (BatchedHudBuffer.INSTANCE.shouldRefresh(false, frame.nowNs())) {
                        draw(context);
                        PHAZE_HUD_PASS.run(HudRenderModes.Mode.CAPTURE, () -> captureBatch(context, client, frame, blurred));
                    }
                    if (LAYERS.selected() != null && !LAYERS.selected().valid) {
                        EDITOR.cancel(LAYERS.selected());
                        LAYERS.selectIsolatedHud(null);
                    }
                    LAYERS.replay(context, client, frame, shared, KEYS);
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
                if (blurred) Blur.INSTANCE.captureBaseFrameForBlur(LAYERS.selected() == null && client.getOverlay() == null
                        && buffer.hasContent() && (!frame.chatEditing() || !frame.mouseDown()));
                renderHudInternal(context, client, frame);
                LAYERS.prepareBatchedHudBlit(client, HUD);
            } finally {
                draw(context);
            }
            successful = true;
        } finally {
            if (!successful && blurred) Blur.INSTANCE.invalidateHudKawaseCachePublic();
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

    static boolean isBatchPass() { return PHAZE_HUD_PASS.isBatchPass(); }

    static void renderHudInternal(DrawContext context, MinecraftClient client, HudFrame frame) {
        List<HudState> order = HUD.drawOrder();
        for (int i = 0; i < order.size(); i++) {
            HudState state = order.get(i);
            RectHudModule module = state.owner;
            if (!state.inputRegistered) HUD.registerInput(module);
            if (state.editorOnly && !frame.chatEditing()) continue;
            if (!module.isEnabled() || hiddenInChat(module)) continue;
            renderBufferedHudInternal(context, client, frame, state);
        }
    }

    private static void discardPanels() {
        if (lastFrameNanos == -1L && !BatchedHudBuffer.INSTANCE.hasContent() && LAYERS.selected() == null) return;
        resetPanels();
        BatchedHudBuffer.INSTANCE.discardContent();
    }

    private static void resetPanels() {
        EDITOR.reset(false);
        LAYERS.selectIsolatedHud(null);
        for (HudState state : HUD.panels()) {
            state.valid = state.animating = state.previousVisible = state.previousBlur = false;
        }
        HudCursorRelay.reset();
        ScaleSnapOverlay.hide();
        CLICKS.reset();
        lastFrameNanos = -1L;
    }

    static boolean prescanBlurStateFlips(boolean editing) {
        boolean blurred = false;
        CADENCE.begin();
        List<HudState> panels = HUD.panels();
        for (int i = 0; i < panels.size(); i++) {
            HudState state = panels.get(i);
            if (!state.registered) continue;
            RectHudModule module = state.owner;
            boolean enabled = module.isEnabled();
            boolean hidden = enabled && hiddenInChat(module);
            boolean visible = enabled && !hidden && (editing || !state.editorOnly);
            boolean blur = visible && module.hasActiveBackgroundBlur();
            // A saved extent can exist even before the first visible frame.
            if (hidden) state.releaseAnchorSpace();
            if (!visible && (state.valid || state.previousVisible)) cancelPanel(state);
            if (state.previousVisible != visible || state.previousBlur != blur) {
                state.previousVisible = visible;
                state.previousBlur = blur;
                BatchedHudBuffer.INSTANCE.invalidate();
                if (LAYERS.selected() == state) {
                    LAYERS.invalidateSelection();
                }
            }
            blurred |= blur;
            if (visible) CADENCE.include(module, state.animating);
        }
        return blurred;
    }

    static void setChatOpen(boolean open) {
        if (chatOpen == open) return;
        chatOpen = open;
        BatchedHudBuffer.INSTANCE.invalidate();
        LAYERS.invalidateSelection();
    }

    static boolean hiddenInChat(RectHudModule module) {
        return chatOpen && module.showWhileTyping.isValue();
    }

    private static void cancelPanel(HudState state) {
        EDITOR.cancel(state);
        state.valid = state.animating = false;
        if (state == LAYERS.selected()) LAYERS.selectIsolatedHud(null);
    }

    private static void renderBufferedHudInternal(DrawContext context, MinecraftClient client, HudFrame frame, HudState state) {
        state.valid = false;
        state.animating = false;
        boolean complete = false;
        try {
            if (PHAZE_HUD_PASS.isBatchPass() && state == LAYERS.selected()) {
                draw(context);
                LAYERS.openCapture(context, client, frame, state);
            } else {
                state.renderer.draw(context, client, frame);
            }
            complete = state.valid;
        } finally {
            if (!complete) {
                cancelPanel(state);
                state.releaseAnchorSpace();
            }
        }
    }

    private static void updateCachedHudInteractions(HudFrame frame) {
        EDITOR.updateCached(frame);
        LAYERS.selectIsolatedHud(EDITOR.active());
    }

    private static void renderLiveHudEditor(DrawContext context, MinecraftClient client) {
        EDITOR.draw(context, client);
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
}
