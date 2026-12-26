package vorga.phazeclient.implement.hud;

import static vorga.phazeclient.implement.hud.HudInfoText.*;
import static vorga.phazeclient.implement.hud.HudMath.*;
import static vorga.phazeclient.implement.hud.HudPaint.*;
import static vorga.phazeclient.implement.hud.HudStyle.*;
import static vorga.phazeclient.implement.hud.HudTextDraw.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.effect.StatusEffectCategory;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.api.system.cursor.HudCursorRelay;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.CoordinatesHud;
import vorga.phazeclient.implement.features.modules.hud.Consumable;
import vorga.phazeclient.implement.features.modules.hud.CpsHud;
import vorga.phazeclient.implement.features.modules.hud.DayCounterHud;
import vorga.phazeclient.implement.features.modules.hud.DirectionHud;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;
import vorga.phazeclient.implement.features.modules.hud.MovementSpeedHud;
import vorga.phazeclient.implement.features.modules.hud.PingHud;
import vorga.phazeclient.implement.features.modules.hud.PotionHud;
import vorga.phazeclient.implement.features.modules.hud.ReachHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.PvpStatsHud;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardSidebarEntry;
import vorga.phazeclient.implement.features.modules.hud.SessionTimeHud;
import vorga.phazeclient.implement.features.modules.hud.SprintHud;
import vorga.phazeclient.implement.features.modules.hud.MemoryHud;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;
import vorga.phazeclient.implement.features.modules.hud.ServerAddressHud;
import vorga.phazeclient.implement.features.modules.hud.WailaHud;
import vorga.phazeclient.implement.features.modules.other.HealthIndicator;
import vorga.phazeclient.implement.features.modules.hud.NametagHud;
import vorga.phazeclient.implement.features.modules.hud.PackDisplayHud;
import vorga.phazeclient.implement.features.modules.hud.TimeHud;
import vorga.phazeclient.implement.features.modules.hud.TpsHud;
import vorga.phazeclient.implement.features.modules.other.Zoom;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCachedTransform;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.hud.HudRenderModes;
import vorga.phazeclient.api.system.hud.HudRefreshPolicy;
import vorga.phazeclient.api.system.hud.Render2DState;
import vorga.phazeclient.api.system.hud.ChatAnimationFrameAccess;
import vorga.phazeclient.api.system.hud.BossBarHudAccess;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.ScaleSnapOverlay;
import vorga.phazeclient.implement.features.modules.other.HudOptimizer;
import vorga.phazeclient.implement.features.modules.other.NickHider;
import vorga.phazeclient.implement.features.modules.other.TrapTimer;
import vorga.phazeclient.implement.features.modules.hud.InventoryHud;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.implement.features.modules.other.StreamerMode;
import vorga.phazeclient.api.feature.module.Module;
import net.minecraft.entity.EquipmentSlot;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

public final class CustomHudRenderer {
    private static final float GUIDE_SNAP_RADIUS = 3.0f;
    private static final float HUD_TO_HUD_SNAP_RADIUS = 4.0f;
    private static final float GUIDE_FADE_SPEED = 14.0f;
    private static final int GUIDE_MAX_ALPHA = 140;
    private static final long HUD_TEXT_THROTTLE_MS = 50L;
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND
    };
    private static final ItemStack[] PREVIEW_STACKS = new ItemStack[ARMOR_SLOTS.length];
    private static final net.minecraft.item.Item[] EQUIPMENT_PREVIEW = {
            Items.DIAMOND_SWORD, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE,
            Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, Items.SHIELD
    };

    private static final int HUD_FPS = 0;
    private static final int HUD_CPS = 1;
    private static final int HUD_REACH = 2;
    private static final int HUD_SPRINT = 3;
    private static final int HUD_COORDINATES = 4;
    private static final int HUD_PING = 5;
    private static final int HUD_KEYSTROKES = 6;
    private static final int HUD_POTION = 7;
    private static final int HUD_DAY_COUNTER = 8;
    private static final int HUD_TAB = 10;
    private static final int HUD_NAMETAG = 11;
    private static final int HUD_TIME = 12;
    private static final int HUD_SESSION = 13;
    private static final int HUD_SCOREBOARD = 14;
    private static final int HUD_MEMORY = 15;
    private static final int HUD_COMBO = 16;
    private static final int HUD_SERVER_ADDRESS = 17;
    private static final int HUD_MOVEMENT_SPEED = 18;
    private static final int HUD_WAILA = 19;
    private static final int HUD_HEALTH_INDICATOR = 20;
    private static final int HUD_BATTLE_INFO = 21;
    private static final int HUD_CONSUMABLE = 22;
    private static final int HUD_TPS = 23;
    private static final int HUD_PAPER_DOLL = 24;
    private static final int HUD_TRAP_TIMER = 25;
    private static final int HUD_INVENTORY = 26;
    private static final int HUD_PACK_DISPLAY = 27;
    private static final int HUD_BOSS_BAR = 28;
    private static final int FIRST_CONTENT_SLOT = HUD_BOSS_BAR + 1;
    private static final int RECT_HUD_COUNT = 48;
    private static RectHudModule[] contentPanels = new RectHudModule[0];
    private static boolean typingInChat;
    private static final int HUD_ARMOR_BLUR_SLOT = RECT_HUD_COUNT;
    private static final int HUD_SNAP_ARMOR = RECT_HUD_COUNT;
    private static final int HUD_SNAP_COUNT = RECT_HUD_COUNT + 1;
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

    private static final boolean[] RECT_DRAGGING = new boolean[RECT_HUD_COUNT];
    private static final boolean[] RECT_RESIZING = new boolean[RECT_HUD_COUNT];
    private static final float[] RECT_DRAG_OFFSET_X = new float[RECT_HUD_COUNT];
    private static final float[] RECT_DRAG_OFFSET_Y = new float[RECT_HUD_COUNT];
    private static final float[] RECT_RESIZE_START_WIDTH = new float[RECT_HUD_COUNT];
    private static final float[] RECT_RESIZE_START_MOUSE_X = new float[RECT_HUD_COUNT];
    private static final float[] RECT_RESIZE_START_MOUSE_Y = new float[RECT_HUD_COUNT];
    private static final float[] RECT_HOVER_PROGRESS = new float[RECT_HUD_COUNT];
    private static final float[] RECT_POSITION_RATIO_X = new float[RECT_HUD_COUNT];
    private static final float[] RECT_POSITION_RATIO_Y = new float[RECT_HUD_COUNT];
    private static final int[] RECT_LAST_SCREEN_WIDTH = new int[RECT_HUD_COUNT];
    private static final int[] RECT_LAST_SCREEN_HEIGHT = new int[RECT_HUD_COUNT];
    private static final boolean[] RECT_LAYOUT_INITIALIZED = new boolean[RECT_HUD_COUNT];
    private static final int[] RECT_BG_ANIMATED_COLOR = new int[RECT_HUD_COUNT];
    private static final boolean[] RECT_BG_COLOR_INITIALIZED = new boolean[RECT_HUD_COUNT];
    private static final float[] HUD_SNAP_X = new float[HUD_SNAP_COUNT];
    private static final float[] HUD_SNAP_Y = new float[HUD_SNAP_COUNT];
    private static final float[] HUD_SNAP_WIDTH = new float[HUD_SNAP_COUNT];
    private static final float[] HUD_SNAP_HEIGHT = new float[HUD_SNAP_COUNT];
    private static final Module[] HUD_SNAP_OWNER = new Module[HUD_SNAP_COUNT];
    private static final boolean[] HUD_SNAP_VALID = new boolean[HUD_SNAP_COUNT];
    private static final float[] HUD_LAYOUT_BASE_WIDTH = new float[HUD_SNAP_COUNT];
    private static final float[] HUD_LAYOUT_BASE_HEIGHT = new float[HUD_SNAP_COUNT];
    private static final int[] BASE_INPUT_ORDER = {HUD_FPS, HUD_CPS, HUD_REACH, HUD_SNAP_ARMOR, HUD_INVENTORY,
            HUD_SPRINT, HUD_COORDINATES, HUD_PING, HUD_KEYSTROKES, HUD_POTION, HUD_DAY_COUNTER, HUD_TIME,
            HUD_SESSION, HUD_MEMORY, HUD_TPS, HUD_COMBO, HUD_SERVER_ADDRESS, HUD_TRAP_TIMER,
            HUD_MOVEMENT_SPEED, HUD_WAILA, HUD_HEALTH_INDICATOR, HUD_PACK_DISPLAY, HUD_CONSUMABLE,
            HUD_SCOREBOARD, HUD_BOSS_BAR, HUD_PAPER_DOLL};
    private static int[] HUD_INPUT_ORDER = BASE_INPUT_ORDER;

    public static void initializePanels(List<Module> modules) {
        blurPanels = modules.stream().filter(m -> m instanceof RectHudModule || m instanceof ArmorHud).toArray(Module[]::new);
        previousBlur = new boolean[blurPanels.length];
        contentPanels = modules.stream().filter(m -> m instanceof RectHudModule && m instanceof HudContent)
                .map(RectHudModule.class::cast).toArray(RectHudModule[]::new);
        if (FIRST_CONTENT_SLOT + contentPanels.length > RECT_HUD_COUNT) throw new IllegalStateException("HUD slots exhausted");
        HUD_INPUT_ORDER = Arrays.copyOf(BASE_INPUT_ORDER, BASE_INPUT_ORDER.length + contentPanels.length);
        for (int i = 0; i < contentPanels.length; i++) HUD_INPUT_ORDER[BASE_INPUT_ORDER.length + i] = FIRST_CONTENT_SLOT + i;
    }

    public static void tickPanels(MinecraftClient client) {
        for (RectHudModule panel : contentPanels) {
            if (panel.isEnabled()) ((HudContent) panel).tickHud(client);
        }
    }

    private static final HudBuffer PHAZE_EDITED_HUD_BUFFER = new HudBuffer(org.lwjgl.opengl.GL11C.GL_LINEAR);
    private static int isolatedHudIndex = -1;
    private static HudCachedTransform editedHudTransform;
    private static ChatScreen lastHudEditorScreen;
    private static double lastHudGuiScale = -1;
    private static int lastHudFramebufferWidth = -1;
    private static int lastHudFramebufferHeight = -1;
    private static final String[] HUD_TEXT_CACHE = new String[RECT_HUD_COUNT];
    private static final long[] HUD_TEXT_CACHE_TIME_MS = new long[RECT_HUD_COUNT];
    private static final List<ItemStack> armorStacksCache = new ArrayList<>(6);
    private static final EquipmentLayout.Slots EQUIPMENT_LAYOUT = new EquipmentLayout.Slots();
    private static final List<String> armorDurabilityTextsCache = new ArrayList<>(6);
    private static final List<String> armorNamesCache = new ArrayList<>(6);
    private static long potionSampleCycle = Long.MIN_VALUE;
    private static int potionSampleIndex;
    private static final Random POTION_PREVIEW_RANDOM = new Random();
    private static final class PotionPreview {
        static final StatusEffectInstance[] SAMPLES = {
                new StatusEffectInstance(StatusEffects.SPEED, 108 * 20, 1),
                new StatusEffectInstance(StatusEffects.STRENGTH, 151 * 20),
                new StatusEffectInstance(StatusEffects.REGENERATION, 45 * 20, 1),
                new StatusEffectInstance(StatusEffects.INVISIBILITY, 134 * 20),
                new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 252 * 20),
                new StatusEffectInstance(StatusEffects.NIGHT_VISION, 186 * 20)
        };
    }

    private static boolean armorDragging = false;
    private static boolean armorResizing = false;
    private static float armorDragOffsetX = 0.0f;
    private static float armorDragOffsetY = 0.0f;
    private static float armorResizeStartScale = 1.0f;
    private static float armorResizeStartMouseX = 0.0f;
    private static float armorResizeStartMouseY = 0.0f;
    private static float armorHoverProgress = 0.0f;
    private static float armorPositionRatioX = 0.0f;
    private static float armorPositionRatioY = 0.0f;
    private static int armorLastScreenWidth = -1;
    private static int armorLastScreenHeight = -1;
    private static boolean armorLayoutInitialized = false;
    private static int armorAnimatedBackgroundColor = 0;
    private static boolean armorBackgroundColorInitialized = false;
    private static int scoreboardAnimatedTitleColor = 0;
    private static int scoreboardAnimatedRowColor = 0;
    private static boolean scoreboardBackgroundColorsInitialized = false;

    private static final Deque<Long> LEFT_CLICKS = new ArrayDeque<>();
    private static final Deque<Long> ACCEPTED_LEFT_CLICKS = new ArrayDeque<>();
    private static final Deque<Long> RIGHT_CLICKS = new ArrayDeque<>();
    private static boolean renderedThisFrame = false;
    private static boolean wasMouseDown = false;
    private static boolean wasLeftMouseDown = false;
    private static boolean wasRightMouseDown = false;
    private static long lastFrameNanos = -1L;
    private static float cachedFrameDeltaSeconds = 0.0f;
    private static float verticalGuideProgress = 0.0f;
    private static float horizontalGuideProgress = 0.0f;
    private static boolean showVerticalGuideThisFrame = false;
    private static boolean showHorizontalGuideThisFrame = false;
    private static float hudVerticalGuideProgress = 0.0f;
    private static float hudHorizontalGuideProgress = 0.0f;
    private static boolean showHudVerticalGuideThisFrame = false;
    private static boolean showHudHorizontalGuideThisFrame = false;
    private static float hudVerticalGuideX = 0.0f;
    private static float hudVerticalGuideTop = 0.0f;
    private static float hudVerticalGuideBottom = 0.0f;
    private static float hudHorizontalGuideY = 0.0f;
    private static float hudHorizontalGuideLeft = 0.0f;
    private static float hudHorizontalGuideRight = 0.0f;
    private static final HudRenderModes PHAZE_HUD_PASS = new HudRenderModes();
    private static boolean hasActiveHudBlurThisFrame = false;
    private static Module[] blurPanels = new Module[0];
    private static boolean[] previousBlur = new boolean[0];

    public static void resetGuiRenderState() {
    }

    private CustomHudRenderer() {}

    private static void draw(DrawContext context) {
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
            for (int index = 0; index < HUD_SNAP_COUNT; index++) clearHudInteraction(index);
            selectIsolatedHud(-1);
            BatchedHudBuffer.INSTANCE.invalidate();
            lastHudEditorScreen = editor;
            ScaleSnapOverlay.hide();
            if (client != null && client.getWindow() != null) {
                wasMouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
                pmWasMouseDown = wasMouseDown;
            }
        }
        for (int index = 0; index < HUD_SNAP_COUNT; index++) {
            Module owner = HUD_SNAP_OWNER[index];
            boolean hidden = owner == null || !owner.isEnabled() || hiddenWhileTyping(owner);
            if (!editing || !HUD_SNAP_VALID[index] || hidden) {
                clearHudInteraction(index);
                if (index == HUD_SNAP_ARMOR) armorHoverProgress = 0;
                else RECT_HOVER_PROGRESS[index] = 0;
            }
            if (hidden && HUD_SNAP_VALID[index]) {
                HUD_SNAP_VALID[index] = false;
                BatchedHudBuffer.INSTANCE.invalidate();
            }
        }
        if (isolatedHudIndex >= 0 && !HUD_SNAP_VALID[isolatedHudIndex]) selectIsolatedHud(-1);
        if (!editing || !HudOptimizer.getInstance().isEnabled()) selectIsolatedHud(-1);
        if (client != null && client.getWindow() != null) {
            double guiScale = client.getWindow().getScaleFactor();
            int width = client.getWindow().getFramebufferWidth();
            int height = client.getWindow().getFramebufferHeight();
            if (guiScale != lastHudGuiScale || width != lastHudFramebufferWidth || height != lastHudFramebufferHeight) {
                for (int index = 0; index < HUD_SNAP_COUNT; index++) clearHudInteraction(index);
                selectIsolatedHud(-1);
                Arrays.fill(HUD_SNAP_VALID, false);
                BatchedHudBuffer.INSTANCE.invalidate();
                PHAZE_EDITED_HUD_BUFFER.invalidate();
                editedHudTransform = null;
                lastHudGuiScale = guiScale;
                lastHudFramebufferWidth = width;
                lastHudFramebufferHeight = height;
                ScaleSnapOverlay.hide();
                wasMouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
                pmWasMouseDown = wasMouseDown;
            }
            if (!editing) {
                wasMouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
                pmWasMouseDown = wasMouseDown;
            }
        }

        ExordiumAnimationBridge.beginHudFrame(context);
        if (client != null && client.inGameHud != null) {
            if (BossBarHud.getInstance().isEnabled()) {
                ((BossBarHudAccess) client.inGameHud.getBossBarHud()).phaze$updateLayout();
            }
            BossBarHud.getInstance().beginFrame(System.nanoTime());
            if (!BossBarHud.getInstance().isEnabled() || !(client.currentScreen instanceof ChatScreen)) {
                RECT_DRAGGING[HUD_BOSS_BAR] = false;
                RECT_RESIZING[HUD_BOSS_BAR] = false;
                RECT_HOVER_PROGRESS[HUD_BOSS_BAR] = 0.0F;
            }
        }
        if (client != null && client.inGameHud != null
                && client.inGameHud.getChatHud() instanceof ChatAnimationFrameAccess access) {
            access.phaze$tickAnimationFrame();
        }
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
            if (!hudHidden) prescanBlurStateFlips();
            if (!hudHidden && hasActiveHudBlurThisFrame) {
                draw(context);
                Blur.INSTANCE.captureBaseFrameForBlur();
            }

            if (hudHidden || !hasAnyHudEnabled()) {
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
                    boolean keepIsolatedBounds = isolatedHudIndex >= 0 && HUD_SNAP_VALID[isolatedHudIndex];
                    Arrays.fill(HUD_SNAP_VALID, false);
                    if (keepIsolatedBounds) HUD_SNAP_VALID[isolatedHudIndex] = true;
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
                if (isolatedHudIndex >= 0 && !HUD_SNAP_VALID[isolatedHudIndex]) {
                    clearHudInteraction(isolatedHudIndex);
                    selectIsolatedHud(-1);
                }
                BatchedHudBuffer.INSTANCE.blit();
                drawIsolatedHud(client);
                float inverseGuiScale = 1.0F / Math.max(1.0F, (float) client.getWindow().getScaleFactor());
                renderLiveKeystrokeAnimation(context, client, inverseGuiScale);
                if (client.currentScreen instanceof ChatScreen) {
                    renderLiveHudEditor(context, client);
                    renderHudGuides(context, client.getWindow().getWidth(), client.getWindow().getHeight(), inverseGuiScale);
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
        float screenCenterX = screenWidth * 0.5f;
        float screenCenterY = screenHeight * 0.5f;

        boolean chatEditing = client.currentScreen instanceof ChatScreen;
        double mouseX = client.mouse.getX();
        double mouseY = client.mouse.getY();
        boolean mouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean rightMouseDown = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        boolean gameplayInput = client.currentScreen == null && client.player != null && client.world != null;
        if (firstCallThisFrame) {
            updateClicksPerSecond(mouseDown, rightMouseDown, gameplayInput, gameplayInput && client.player.isUsingItem());
            KEY_OVERLAY.advance(client, mouseDown, rightMouseDown, lastFrameNanos);
            showVerticalGuideThisFrame = false;
            showHorizontalGuideThisFrame = false;
            showHudVerticalGuideThisFrame = false;
            showHudHorizontalGuideThisFrame = false;
        }
        if (PHAZE_HUD_PASS.isLogicOnlyPass()) {
            updateCachedHudInteractions(client, chatEditing, mouseX, mouseY, mouseDown, deltaSeconds);
            if (chatEditing) {
                verticalGuideProgress = approachExp(verticalGuideProgress, showVerticalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                horizontalGuideProgress = approachExp(horizontalGuideProgress, showHorizontalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                hudVerticalGuideProgress = approachExp(hudVerticalGuideProgress, showHudVerticalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                hudHorizontalGuideProgress = approachExp(hudHorizontalGuideProgress, showHudHorizontalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
            } else {
                verticalGuideProgress = 0.0f;
                horizontalGuideProgress = 0.0f;
                hudVerticalGuideProgress = 0.0f;
                hudHorizontalGuideProgress = 0.0f;
            }
            wasMouseDown = mouseDown;
            pmWasMouseDown = mouseDown;
            return;
        }

        String fpsText = getCachedHudText(FpsHud.getInstance(), HUD_FPS, chatEditing, () -> {
            int fps = client.getCurrentFps();
            return FpsHud.getInstance().reverseOrder.isValue() ? fps + " FPS" : "FPS: " + fps;
        });
        final String fpsTextWrapped = wrapTextWithBrackets(fpsText, FpsHud.getInstance());
        renderBufferedHud(context, FpsHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, FpsHud.getInstance(), fpsTextWrapped, HUD_FPS,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(FpsHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        String cpsText = getCachedHudText(CpsHud.getInstance(), HUD_CPS, chatEditing, () -> {
            CpsHud cpsHud = CpsHud.getInstance();
            int left = (cpsHud.ignoreCancelledClicks.isValue() ? ACCEPTED_LEFT_CLICKS : LEFT_CLICKS).size();
            return cpsHud.formatCounts(left, RIGHT_CLICKS.size());
        });
        final String cpsTextWrapped = wrapTextWithBrackets(cpsText, CpsHud.getInstance());
        renderBufferedHud(context, CpsHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, CpsHud.getInstance(), cpsTextWrapped, HUD_CPS,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(CpsHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        ReachHud reach = ReachHud.getInstance();
        renderBufferedHud(context, reach, chatEditing, () -> {
            String reachText = reach.getFormattedReach(chatEditing);
            if (reachText.isEmpty()) {
                reach.setHudLayoutSize(0, 0);
                return;
            }
            renderRectHud(context, client, reach, wrapTextWithBrackets(reachText, reach), HUD_REACH,
                    chatEditing, mouseX, mouseY, mouseDown, getHudDelta(reach, chatEditing, deltaSeconds), inverseGuiScale,
                    screenWidth, screenHeight, screenCenterX, screenCenterY);
        });
        renderBufferedHud(context, ArmorHud.getInstance(), chatEditing, () ->
                renderArmorHud(context, client, ArmorHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown, getHudDelta(ArmorHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        renderBufferedHud(context, InventoryHud.getInstance(), chatEditing, () ->
                renderInventoryHud(context, client, InventoryHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(InventoryHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale,
                        screenWidth, screenHeight, screenCenterX, screenCenterY));
        String sprintText = getCachedHudText(SprintHud.getInstance(), HUD_SPRINT, chatEditing, () -> getSprintHudText(client));
        final String sprintTextWrapped = wrapTextWithBrackets(sprintText, SprintHud.getInstance());
        renderBufferedHud(context, SprintHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, SprintHud.getInstance(), sprintTextWrapped, HUD_SPRINT,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(SprintHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        renderBufferedHud(context, CoordinatesHud.getInstance(), chatEditing, () ->
                renderCoordinatesHud(context, client, CoordinatesHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown, getHudDelta(CoordinatesHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        renderBufferedHud(context, PingHud.getInstance(), chatEditing, () ->
                renderPingHud(context, client, PingHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown, getHudDelta(PingHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        renderBufferedHud(context, KeystrokesHud.getInstance(), chatEditing, () ->
                renderKeystrokesHud(context, client, KeystrokesHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown, getHudDelta(KeystrokesHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        renderBufferedHud(context, PotionHud.getInstance(), chatEditing, () ->
                renderPotionHud(context, client, PotionHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown, getHudDelta(PotionHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        String dayText = getCachedHudText(DayCounterHud.getInstance(), HUD_DAY_COUNTER, chatEditing, () -> getDayCounterText(client));
        final String dayTextWrapped = wrapTextWithBrackets(dayText, DayCounterHud.getInstance());
        renderBufferedHud(context, DayCounterHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, DayCounterHud.getInstance(), dayTextWrapped, HUD_DAY_COUNTER,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(DayCounterHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        String timeText = getTimeHudText(TimeHud.getInstance(), client);
        final String timeTextWrapped = wrapTextWithBrackets(timeText, TimeHud.getInstance());
        renderBufferedHud(context, TimeHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, TimeHud.getInstance(), timeTextWrapped, HUD_TIME, chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(TimeHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));
        String sessionText = getSessionText(SessionTimeHud.getInstance());
        final String sessionTextWrapped = wrapTextWithBrackets(sessionText, SessionTimeHud.getInstance());
        renderBufferedHud(context, SessionTimeHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, SessionTimeHud.getInstance(), sessionTextWrapped, HUD_SESSION, chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(SessionTimeHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        String memoryText = MemoryHud.getInstance().getMemoryText();
        final String memoryTextWrapped = wrapTextWithBrackets(memoryText, MemoryHud.getInstance());
        renderBufferedHud(context, MemoryHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, MemoryHud.getInstance(), memoryTextWrapped, HUD_MEMORY, chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(MemoryHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        String tpsText = TpsHud.getInstance().getFormattedText();
        final String tpsTextWrapped = wrapTextWithBrackets(tpsText, TpsHud.getInstance());
        renderBufferedHud(context, TpsHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, TpsHud.getInstance(), tpsTextWrapped, HUD_TPS, chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(TpsHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        String comboText = ComboCounterHud.getInstance().getComboText();
        final String comboTextWrapped = wrapTextWithBrackets(comboText, ComboCounterHud.getInstance());
        renderBufferedHud(context, ComboCounterHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, ComboCounterHud.getInstance(), comboTextWrapped, HUD_COMBO, chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(ComboCounterHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        String serverAddressText = ServerAddressHud.getInstance().getServerAddress();
        final String serverAddressTextWrapped = wrapTextWithBrackets(serverAddressText, ServerAddressHud.getInstance());
        renderBufferedHud(context, ServerAddressHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, ServerAddressHud.getInstance(), serverAddressTextWrapped, HUD_SERVER_ADDRESS, chatEditing, mouseX, mouseY, mouseDown,
                        getHudDelta(ServerAddressHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        final TrapTimer trapTimer = TrapTimer.getInstance();
        renderBufferedHud(context, trapTimer, chatEditing, () -> {
            Text trapText = trapTimer.getDisplayText(chatEditing);
            if (trapText == null || trapText.getString().isEmpty()) {
                return;
            }
            renderTrapTimerHud(context, client, trapTimer, trapText, HUD_TRAP_TIMER,
                    chatEditing, mouseX, mouseY, mouseDown, getHudDelta(trapTimer, chatEditing, deltaSeconds),
                    inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY);
        });

        String speedText = getCachedHudText(MovementSpeedHud.getInstance(), HUD_MOVEMENT_SPEED, chatEditing, () -> {
            if (client.player == null) return "0.00 m/s";
            
            MovementSpeedHud module = MovementSpeedHud.getInstance();
            
            double speed = Math.sqrt(client.player.squaredDistanceTo(new Vec3d(client.player.lastX, client.player.lastY, client.player.lastZ))) * 20.0;
            
            if (module.onlyUseGroundSpeed.isValue()) {
                double dx = client.player.getX() - client.player.lastX;
                double dz = client.player.getZ() - client.player.lastZ;
                speed = Math.sqrt(dx * dx + dz * dz) * 20.0;
            }
            
            if (speed < 0.01) speed = 0.0;
            
            String value = module.getSpeedText(speed) + " m/s";
            return module.reverseOrder.isValue() ? "Speed: " + value : value;
        });
        final String speedTextWrapped = wrapTextWithBrackets(speedText, MovementSpeedHud.getInstance());
        renderBufferedHud(context, MovementSpeedHud.getInstance(), chatEditing, () ->
                renderRectHud(context, client, MovementSpeedHud.getInstance(), speedTextWrapped, HUD_MOVEMENT_SPEED,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(MovementSpeedHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        ItemStack wailaIcon = WailaHud.getInstance().isEnabled() ? getWailaIcon(client) : null;
        String wailaText = getCachedHudText(WailaHud.getInstance(), HUD_WAILA, chatEditing, () -> {
            if (client.player == null) return "";
            return getWailaText(client);
        });
        final String wailaTextWrapped = wrapTextWithBrackets(wailaText, WailaHud.getInstance());
        renderBufferedHud(context, WailaHud.getInstance(), chatEditing, () ->
                renderWailaHud(context, client, WailaHud.getInstance(), wailaTextWrapped, wailaIcon, HUD_WAILA,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(WailaHud.getInstance(), chatEditing, deltaSeconds), inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        final HealthIndicator healthIndicator = HealthIndicator.getInstance();
        renderBufferedHud(context, healthIndicator, chatEditing, () -> {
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
            renderRectHud(context, client, healthIndicator, wrappedHpText, HUD_HEALTH_INDICATOR,
                    chatEditing, mouseX, mouseY, mouseDown, getHudDelta(healthIndicator, chatEditing, deltaSeconds),
                    inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY);
        });

        final PackDisplayHud packDisplay = PackDisplayHud.getInstance();
        renderBufferedHud(context, packDisplay, chatEditing, () -> {
            net.minecraft.util.Identifier packIcon = packDisplay.getPackIcon(client);
            String packText = packDisplay.getDisplayText(client);
            if (packText.isEmpty()) return;
            renderRectHud(context, client, packDisplay, packText, HUD_PACK_DISPLAY,
                    chatEditing, mouseX, mouseY, mouseDown, getHudDelta(packDisplay, chatEditing, deltaSeconds),
                    inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY,
                    packDisplay.getPanelBaseWidth(client), packDisplay.getPanelBaseHeight());
            if (packIcon != null) {
                context.getMatrices().pushMatrix();
                context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
                var origin = packDisplay.hudPosition();
                context.getMatrices().translate(origin.x(), origin.y());
                float iconScale = packDisplay.getRenderHudScale() * packDisplay.getPanelBaseHeight() / PackDisplayHud.ICON_SIZE;
                context.getMatrices().scale(iconScale, iconScale);
                packDisplay.drawPackIcon(context);
                context.getMatrices().popMatrix();
            }
        });


        final vorga.phazeclient.implement.features.modules.hud.Consumable consumable =
                vorga.phazeclient.implement.features.modules.hud.Consumable.getInstance();
        renderBufferedHud(context, consumable, chatEditing, () ->
                renderConsumableHud(context, client, consumable, HUD_CONSUMABLE,
                        chatEditing, mouseX, mouseY, mouseDown, getHudDelta(consumable, chatEditing, deltaSeconds),
                        inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        renderBufferedHud(context, ScoreboardHud.getInstance(), chatEditing, () ->
                renderScoreboardHud(context, client, ScoreboardHud.getInstance(), chatEditing, mouseX, mouseY, mouseDown,
                        deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY));

        if (chatEditing) {
            BossBarHud bossBar = BossBarHud.getInstance();
            renderBufferedHud(context, bossBar, true, () ->
                    renderRectHud(context, client, bossBar, "", HUD_BOSS_BAR, true, mouseX, mouseY, mouseDown,
                            deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY,
                            bossBar.getBaseWidth(), bossBar.getBaseHeight()));
        }

        renderBufferedHud(context, PaperDoll.getInstance(), chatEditing, () -> renderPaperDollHud(context));
        for (int i = 0; i < contentPanels.length; i++) {
            RectHudModule panel = contentPanels[i];
            if (!panel.isEnabled()) continue;
            int slot = FIRST_CONTENT_SLOT + i;
            renderBufferedHud(context, panel, chatEditing, () -> {
                HudContent.Bounds bounds = ((HudContent) panel).measure(client, chatEditing);
                if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
                    HUD_SNAP_VALID[slot] = false;
                    panel.setHudLayoutSize(0, 0);
                    return;
                }
                renderRectHud(context, client, panel, "", slot, chatEditing, mouseX, mouseY, mouseDown,
                        deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY,
                        bounds.width(), bounds.height());
            });
        }

        if (lastCallThisFrame) {
            if (chatEditing) {
                verticalGuideProgress = approachExp(verticalGuideProgress, showVerticalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                horizontalGuideProgress = approachExp(horizontalGuideProgress, showHorizontalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                hudVerticalGuideProgress = approachExp(hudVerticalGuideProgress, showHudVerticalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                hudHorizontalGuideProgress = approachExp(hudHorizontalGuideProgress, showHudHorizontalGuideThisFrame ? 1.0f : 0.0f, GUIDE_FADE_SPEED, deltaSeconds);
                renderHudGuides(context, screenWidth, screenHeight, inverseGuiScale);
            } else {
                verticalGuideProgress = 0.0f;
                horizontalGuideProgress = 0.0f;
                hudVerticalGuideProgress = 0.0f;
                hudHorizontalGuideProgress = 0.0f;
            }
            wasMouseDown = mouseDown;
        }
    }

    private static void renderBufferedHud(DrawContext context, RectHudModule module, boolean chatEditing, Runnable renderLogic) {
        if (PHAZE_HUD_PASS.isLogicOnlyPass()) return;
        renderBufferedHudInternal(context, module, renderLogic);
    }

    private static void invalidateHudContent(Object module) {
        BatchedHudBuffer.INSTANCE.invalidate();
        if (isolatedHudIndex >= 0 && HUD_SNAP_OWNER[isolatedHudIndex] == module) {
            PHAZE_EDITED_HUD_BUFFER.invalidate();
            editedHudTransform = null;
        }
    }

    private static void prescanBlurStateFlips() {
        boolean anyActualBlur = false;
        for (int i = 0; i < blurPanels.length; i++) {
            Module module = blurPanels[i];
            boolean current = module instanceof RectHudModule rect ? rect.hasActiveBackgroundBlur()
                    : ((ArmorHud) module).hasActiveBackgroundBlur();
            if (current && !anyActualBlur && module.isEnabled()) anyActualBlur = true;
            if (previousBlur[i] != current) {
                previousBlur[i] = current;
                invalidateHudContent(module);
            }
        }
        hasActiveHudBlurThisFrame = anyActualBlur;
    }

    private static void renderBufferedHud(DrawContext context, ArmorHud module, boolean chatEditing, Runnable renderLogic) {
        if (PHAZE_HUD_PASS.isLogicOnlyPass()) return;
        renderBufferedHudInternal(context, module, renderLogic);
    }

    private static float getHudDelta(RectHudModule module, boolean chatEditing, float deltaSeconds) {
        return deltaSeconds;
    }

    private static float getHudDelta(ArmorHud module, boolean chatEditing, float deltaSeconds) {
        return deltaSeconds;
    }

    private static boolean hiddenWhileTyping(Module module) {
        if (!typingInChat) return false;
        if (module instanceof ArmorHud armor) return !armor.showWhileTyping.isValue();
        return module instanceof RectHudModule panel && !panel.showWhileTyping.isValue();
    }

    private static void renderBufferedHudInternal(DrawContext context, Module module, Runnable renderLogic) {
        if (!module.isEnabled() || hiddenWhileTyping(module)) return;
        if (!PHAZE_HUD_PASS.isBatchPass() || isolatedHudIndex < 0
                || HUD_SNAP_OWNER[isolatedHudIndex] != module) {
            renderLogic.run();
            return;
        }
        boolean blur = module instanceof RectHudModule rect ? rect.hasActiveBackgroundBlur()
                : ((ArmorHud) module).hasActiveBackgroundBlur();
        int fps = HudRefreshPolicy.edited(HudOptimizer.getInstance().refreshRate.getInt(), blur,
                HudOptimizer.getInstance().blurBackgroundFps.getInt());
        if (!PHAZE_EDITED_HUD_BUFFER.shouldUpdate(fps)) return;

        draw(context);
        HUD_SNAP_VALID[isolatedHudIndex] = false;
        openCapture(PHAZE_EDITED_HUD_BUFFER, context, renderLogic);
        editedHudTransform = HUD_SNAP_VALID[isolatedHudIndex]
                ? captureEditedHudTransform(MinecraftClient.getInstance()) : null;
    }

    private static void clearHudInteraction(int index) {
        if (index == HUD_SNAP_ARMOR) {
            armorDragging = false;
            armorResizing = false;
        } else if (index >= 0 && index < RECT_HUD_COUNT) {
            RECT_DRAGGING[index] = false;
            RECT_RESIZING[index] = false;
        }
    }

    private static void selectIsolatedHud(int index) {
        if (index == isolatedHudIndex) return;
        isolatedHudIndex = index;
        editedHudTransform = null;
        PHAZE_EDITED_HUD_BUFFER.invalidate();
        BatchedHudBuffer.INSTANCE.invalidate();
    }

    private static float hudPixelScale(Module owner, MinecraftClient client) {
        float scale = owner instanceof RectHudModule rect ? rect.getRenderHudScale() : ((ArmorHud) owner).getRenderHudScale();
        return owner instanceof PaperDoll ? scale * (float) client.getWindow().getScaleFactor() : scale;
    }

    private static void updateCachedHudInteractions(MinecraftClient client, boolean editing,
                                                         double mouseX, double mouseY, boolean mouseDown, float deltaSeconds) {
        int active = -1;
        for (int index : HUD_INPUT_ORDER) {
            Module owner = HUD_SNAP_OWNER[index];
            if (!HUD_SNAP_VALID[index] || owner == null || !owner.isEnabled()) {
                clearHudInteraction(index);
                continue;
            }
            boolean armor = index == HUD_SNAP_ARMOR;
            float coordinateScale = index == HUD_PAPER_DOLL ? (float) client.getWindow().getScaleFactor() : 1;
            float pixelScale = hudPixelScale(owner, client);
            float width = HUD_LAYOUT_BASE_WIDTH[index] * pixelScale;
            if (index == HUD_PAPER_DOLL) width = PaperDoll.panelWidth(pixelScale / coordinateScale) * coordinateScale;
            float height = HUD_LAYOUT_BASE_HEIGHT[index] * pixelScale;
            if (width <= 0 || height <= 0) {
                clearHudInteraction(index);
                continue;
            }
            HUD_SNAP_X[index] = (armor ? ((ArmorHud) owner).getHudX() : ((RectHudModule) owner).getHudX()) * coordinateScale;
            HUD_SNAP_Y[index] = (armor ? ((ArmorHud) owner).getHudY() : ((RectHudModule) owner).getHudY()) * coordinateScale;
            HUD_SNAP_WIDTH[index] = width;
            HUD_SNAP_HEIGHT[index] = height;
            if (!editing || !mouseDown) clearHudInteraction(index);
            if (armor ? armorDragging || armorResizing : RECT_DRAGGING[index] || RECT_RESIZING[index]) active = index;
        }

        if (editing) {
            for (int index : HUD_INPUT_ORDER) {
                Module owner = HUD_SNAP_OWNER[index];
                if (!HUD_SNAP_VALID[index] || owner == null || !owner.isEnabled()
                        || HUD_LAYOUT_BASE_WIDTH[index] <= 0 || HUD_LAYOUT_BASE_HEIGHT[index] <= 0) continue;
                boolean armor = index == HUD_SNAP_ARMOR;
                boolean model = index == HUD_PAPER_DOLL;
                float coordinateScale = model ? (float) client.getWindow().getScaleFactor() : 1;
                float mx = (float) mouseX / coordinateScale, my = (float) mouseY / coordinateScale;
                float scale = hudPixelScale(owner, client) / coordinateScale;
                float x = HUD_SNAP_X[index] / coordinateScale, y = HUD_SNAP_Y[index] / coordinateScale;
                float width = HUD_SNAP_WIDTH[index] / coordinateScale, height = HUD_SNAP_HEIGHT[index] / coordinateScale;
                int handleSize = model ? Math.max(4, Math.min(8, Math.round(4 * scale)))
                        : Math.max(4, Math.min(10, Math.round(5 * scale)));
                float handleInset = index == HUD_CONSUMABLE ? handleSize : handleSize / 2.0F;
                float insetX = owner instanceof PvpStatsHud stats ? stats.listRightInset() * scale : 0;
                boolean hovered = owner instanceof PvpStatsHud stats ? stats.containsPoint(mx - x, my - y)
                        : isHovered(mx, my, x, y, width, height);
                boolean handle = isHovered(mx, my, x + width - insetX - handleInset, y + height - handleInset, handleSize, handleSize);
                if (armor) armorHoverProgress = approachExp(armorHoverProgress, hovered ? 1 : 0, 10, deltaSeconds);
                else RECT_HOVER_PROGRESS[index] = approachExp(RECT_HOVER_PROGRESS[index], hovered ? 1 : 0, 10, deltaSeconds);

                if (mouseDown && !wasMouseDown && active < 0 && (handle || hovered)) {
                    active = index;
                    if (armor) {
                        armorResizing = handle;
                        armorDragging = !handle;
                        armorResizeStartScale = scale;
                        armorResizeStartMouseX = mx;
                        armorResizeStartMouseY = my;
                        armorDragOffsetX = mx - x;
                        armorDragOffsetY = my - y;
                    } else {
                        RECT_RESIZING[index] = handle;
                        RECT_DRAGGING[index] = !handle;
                        RECT_RESIZE_START_WIDTH[index] = model || index == HUD_CONSUMABLE ? scale : width;
                        RECT_RESIZE_START_MOUSE_X[index] = mx;
                        RECT_RESIZE_START_MOUSE_Y[index] = my;
                        RECT_DRAG_OFFSET_X[index] = mx - x;
                        RECT_DRAG_OFFSET_Y[index] = my - y;
                    }
                }
                if (active != index) continue;
                if (index == HUD_SCOREBOARD && !ScoreboardHud.getInstance().isPositionInitialized()
                        && mx == RECT_RESIZE_START_MOUSE_X[index] && my == RECT_RESIZE_START_MOUSE_Y[index]) continue;

                float screenWidth = client.getWindow().getWidth() / coordinateScale;
                float screenHeight = model ? client.getWindow().getScaledHeight() : client.getWindow().getHeight();
                float maxX = Math.max(0, screenWidth - width), maxY = Math.max(0, screenHeight - height);
                boolean dragging = armor ? armorDragging : RECT_DRAGGING[index];
                if (dragging) {
                    x = MathHelper.clamp(mx - (armor ? armorDragOffsetX : RECT_DRAG_OFFSET_X[index]), 0, maxX);
                    y = MathHelper.clamp(my - (armor ? armorDragOffsetY : RECT_DRAG_OFFSET_Y[index]), 0, maxY);
                    if (Math.abs(x + width * 0.5F - screenWidth * 0.5F) <= GUIDE_SNAP_RADIUS) {
                        x = MathHelper.clamp((screenWidth - width) * 0.5F, 0, maxX);
                        showVerticalGuideThisFrame = true;
                    } else x = snapHudAlignmentX(index, x, y, width, height, maxX, coordinateScale);
                    if (Math.abs(y + height * 0.5F - screenHeight * 0.5F) <= GUIDE_SNAP_RADIUS) {
                        y = MathHelper.clamp((screenHeight - height) * 0.5F, 0, maxY);
                        showHorizontalGuideThisFrame = true;
                    } else y = snapHudAlignmentY(index, x, y, width, height, maxY, coordinateScale);
                    HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_MOVE, 3);
                } else {
                    float dx = mx - (armor ? armorResizeStartMouseX : RECT_RESIZE_START_MOUSE_X[index]);
                    float dy = my - (armor ? armorResizeStartMouseY : RECT_RESIZE_START_MOUSE_Y[index]);
                    float delta = (dx + dy) * 0.5F * 0.9F;
                    float min = armor ? ((ArmorHud) owner).getMinHudScale() : ((RectHudModule) owner).getMinHudScale();
                    float max = armor ? ((ArmorHud) owner).getMaxHudScale() : ((RectHudModule) owner).getMaxHudScale();
                    float raw;
                    if (armor || model || index == HUD_CONSUMABLE) {
                        float start = armor ? armorResizeStartScale : RECT_RESIZE_START_WIDTH[index];
                        float reference = model ? PaperDoll.BASE_WIDTH : BASE_WIDTH;
                        raw = (start + delta / reference) / 2;
                    } else {
                        float baseline = scale / ((RectHudModule) owner).getHudScale();
                        raw = (RECT_RESIZE_START_WIDTH[index] + delta) / HUD_LAYOUT_BASE_WIDTH[index] / baseline;
                    }
                    float value = snapAndAnnounceHudScale(owner, raw, min, max);
                    if (armor) ((ArmorHud) owner).setHudScale(value);
                    else ((RectHudModule) owner).setHudScale(value);
                    scale = hudPixelScale(owner, client) / coordinateScale;
                    width = model ? PaperDoll.panelWidth(scale) : HUD_LAYOUT_BASE_WIDTH[index] * scale;
                    height = HUD_LAYOUT_BASE_HEIGHT[index] * scale;
                    x = MathHelper.clamp(x, 0, Math.max(0, screenWidth - width));
                    y = MathHelper.clamp(y, 0, Math.max(0, screenHeight - height));
                    HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_HRESIZE, 4);
                }
                if (armor) {
                    ArmorHud module = (ArmorHud) owner;
                    module.setHudX(x);
                    module.setHudY(y);
                    module.setHudLayoutSize(width, height);
                } else {
                    RectHudModule module = (RectHudModule) owner;
                    module.setHudX(x);
                    module.setHudY(y);
                    module.setHudLayoutSize(width, height);
                }
                HUD_SNAP_X[index] = x * coordinateScale;
                HUD_SNAP_Y[index] = y * coordinateScale;
                HUD_SNAP_WIDTH[index] = width * coordinateScale;
                HUD_SNAP_HEIGHT[index] = height * coordinateScale;
            }
        }
        selectIsolatedHud(active);
    }


    private static float editedHudAnchorX(int index) {
        return HUD_SNAP_X[index] + (index == HUD_PAPER_DOLL ? HUD_SNAP_WIDTH[index] * 0.5F : 0);
    }

    private static float capturePadding(Module owner, float scale) {
        // The degree readout and bearings extend outside the draggable strip.
        int bleed = owner instanceof DirectionHud d ? Math.max(d.topInset(), d.bottomInset()) : 0;
        return Math.max(4, scale * Math.max(4, bleed + 1));
    }

    private static HudCachedTransform captureEditedHudTransform(MinecraftClient client) {
        int index = isolatedHudIndex;
        float scale = hudPixelScale(HUD_SNAP_OWNER[index], client);
        int framebufferWidth = client.getWindow().getFramebufferWidth();
        int framebufferHeight = client.getWindow().getFramebufferHeight();
        float padding = index == HUD_PAPER_DOLL ? Math.max(framebufferWidth, framebufferHeight) : capturePadding(HUD_SNAP_OWNER[index], scale);
        return HudCachedTransform.capture(editedHudAnchorX(index), HUD_SNAP_Y[index], HUD_SNAP_WIDTH[index], HUD_SNAP_HEIGHT[index],
                scale, padding, framebufferWidth, framebufferHeight);
    }

    private static void prepareBatchedHudBlit(MinecraftClient client) {
        int width = client.getWindow().getFramebufferWidth(), height = client.getWindow().getFramebufferHeight();
        var coverage = new vorga.phazeclient.api.system.hud.HudBlitRegions(width, height);
        float sx = width / (float) client.getWindow().getWidth(), sy = height / (float) client.getWindow().getHeight();
        for (int index = 0; index < HUD_SNAP_COUNT; index++) {
            if (index == isolatedHudIndex || !HUD_SNAP_VALID[index]) continue;
            Module owner = HUD_SNAP_OWNER[index];
            if (owner == null || !owner.isEnabled()) continue;
            if (index == HUD_PAPER_DOLL) {
                coverage.add(0, 0, width, height, 0);
                break;
            }
            float padding = capturePadding(owner, hudPixelScale(owner, client)) * Math.max(sx, sy);
            coverage.add(HUD_SNAP_X[index] * sx, HUD_SNAP_Y[index] * sy,
                    HUD_SNAP_WIDTH[index] * sx, HUD_SNAP_HEIGHT[index] * sy, padding);
        }
        BatchedHudBuffer.INSTANCE.setBlitRegions(coverage.snapshot());
    }

    private static void drawIsolatedHud(MinecraftClient client) {
        int index = isolatedHudIndex;
        if (index < 0 || !HUD_SNAP_VALID[index] || editedHudTransform == null) return;
        PHAZE_EDITED_HUD_BUFFER.drawCached(editedHudTransform, editedHudAnchorX(index), HUD_SNAP_Y[index],
                hudPixelScale(HUD_SNAP_OWNER[index], client));
    }

    private static void renderLiveHudEditor(DrawContext context, MinecraftClient client) {
        float guiScale = (float) client.getWindow().getScaleFactor();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(1 / guiScale, 1 / guiScale);
            for (int index : HUD_INPUT_ORDER) {
                Module owner = HUD_SNAP_OWNER[index];
                if (!HUD_SNAP_VALID[index] || owner == null || !owner.isEnabled()) continue;
                boolean armor = index == HUD_SNAP_ARMOR, model = index == HUD_PAPER_DOLL;
                float coordinateScale = model ? guiScale : 1;
                float scale = hudPixelScale(owner, client) / coordinateScale;
                float x = HUD_SNAP_X[index], y = HUD_SNAP_Y[index];
                float width = HUD_SNAP_WIDTH[index], height = HUD_SNAP_HEIGHT[index];
                float hover = armor ? armorHoverProgress : RECT_HOVER_PROGRESS[index];
                if (hover > 0.05F) {
                    int alpha = model ? 165 : armor ? 160 : 175;
                    int thickness = Math.max(1, Math.round((armor || index == HUD_CONSUMABLE ? 2 : 1) / Math.max(1, scale)));
                    drawPanelOutline(context, owner, x, y, width, height, scale, thickness, withAlpha(0xFFFFFF, (int) (alpha * hover)));
                }
                boolean resizing = armor ? armorResizing : RECT_RESIZING[index];
                int handleSize = model ? Math.max(4, Math.min(8, Math.round(4 * scale)))
                        : Math.max(4, Math.min(10, Math.round(5 * scale)));
                float size = handleSize * coordinateScale;
                float inset = index == HUD_CONSUMABLE ? size : size / 2;
                float insetX = owner instanceof PvpStatsHud stats ? stats.listRightInset() * scale : 0;
                float handleX = x + width - insetX - inset, handleY = y + height - inset;
                boolean handle = isHovered(client.mouse.getX(), client.mouse.getY(), handleX, handleY, size, size);
                float near = (model ? Math.max(12, 10 * scale) : Math.max(14, 12 * scale)) * coordinateScale;
                if (!resizing && !handle && !isNearRect(client.mouse.getX(), client.mouse.getY(), x, y, width, height, near)) continue;
                context.getMatrices().pushMatrix();
                try {
                    context.getMatrices().translate(0, 0);
                    int hx = Math.round(handleX), hy = Math.round(handleY), pixels = Math.round(size);
                    context.fill(hx, hy, hx + pixels, hy + pixels, resizing ? 0xFFFFFFFF : HANDLE_COLOR);
                    if (handle || resizing) drawOutlineNoOverlap(context, hx - 1, hy - 1, pixels + 2, pixels + 2, withAlpha(0xFFFFFF, 220));
                } finally {
                    context.getMatrices().popMatrix();
                }
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    private static String getCachedHudText(RectHudModule module, int hudIndex, boolean chatEditing, Supplier<String> supplier) {
        if (!module.isEnabled()) return "";
        long now = System.currentTimeMillis();
        long interval = HUD_TEXT_THROTTLE_MS;
        if (module instanceof MovementSpeedHud speed && speed.useAverageVelocity.isValue()) {
            interval = Math.min(interval, 1000L / Math.max(1, speed.averagingPeriod.getInt()));
        }
        boolean throttledDue = now - HUD_TEXT_CACHE_TIME_MS[hudIndex] >= interval;
        if (HUD_TEXT_CACHE[hudIndex] == null || throttledDue) {
            HUD_TEXT_CACHE[hudIndex] = supplier.get();
            HUD_TEXT_CACHE_TIME_MS[hudIndex] = now;
        }
        return HUD_TEXT_CACHE[hudIndex];
    }

    private static void renderRectHud(
            DrawContext context,
            MinecraftClient client,
            RectHudModule module,
            String text,
            int hudIndex,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        float height = module.textPanelHeight(client.textRenderer.fontHeight);
        float width = module.textPanelWidth(getHudTextWidth(client, text, HUD_TEXT_SIZE) + PanelContent.iconSpace(module));
        if (hasServerIcon(module)) width += height;
        renderRectHud(context, client, module, text, hudIndex, chatEditing, mouseX, mouseY, mouseDown,
                deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY, width, height);
        if (module instanceof ServerAddressHud address && address.displayServerIcon.isValue()) {
            address.renderServerIcon(context, module.getHudX(), module.getHudY(), height * module.getRenderHudScale(), inverseGuiScale);
        }
    }

    private static boolean hasServerIcon(RectHudModule module) {
        return module instanceof ServerAddressHud address && address.displayServerIcon.isValue() && address.getServerInfo() != null;
    }

    private static void renderRectHud(
            DrawContext context,
            MinecraftClient client,
            RectHudModule module,
            String text,
            int hudIndex,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY,
            float baseWidth,
            float baseHeight
    ) {
        if (!module.isEnabled()) {
            return;
        }

        module.setHudScale(MathHelper.clamp(module.getHudScale(), module.getMinHudScale(), module.getMaxHudScale()));
        float scale = module.getRenderHudScale();

        float hudWidth = baseWidth * scale;
        float hudHeight = baseHeight * scale;
        float maxX = Math.max(0.0f, screenWidth - hudWidth);
        float maxY = Math.max(0.0f, screenHeight - hudHeight);
        int currentScreenWidth = Math.round(screenWidth);
        int currentScreenHeight = Math.round(screenHeight);
        module.setHudLayoutSize(hudWidth, hudHeight);
        var origin = module.hudPosition();
        float x = origin.x();
        float y = origin.y();
        boolean resized = RECT_LAYOUT_INITIALIZED[hudIndex]
                && (RECT_LAST_SCREEN_WIDTH[hudIndex] != currentScreenWidth
                || RECT_LAST_SCREEN_HEIGHT[hudIndex] != currentScreenHeight);
        x = MathHelper.clamp(x, 0.0f, maxX);
        y = MathHelper.clamp(y, 0.0f, maxY);
        if (x != origin.x()) module.setHudX(x);
        if (y != origin.y()) module.setHudY(y);
        RECT_POSITION_RATIO_X[hudIndex] = maxX <= 0.0f ? 0.0f : x / maxX;
        RECT_POSITION_RATIO_Y[hudIndex] = maxY <= 0.0f ? 0.0f : y / maxY;
        RECT_LAST_SCREEN_WIDTH[hudIndex] = currentScreenWidth;
        RECT_LAST_SCREEN_HEIGHT[hudIndex] = currentScreenHeight;
        RECT_LAYOUT_INITIALIZED[hudIndex] = true;

        PvpStatsHud stats = module instanceof PvpStatsHud panel ? panel : null;
        int tile = stats == null ? 0 : stats.attachedIconSize();
        int tileX = tile == 0 ? 0 : stats.iconX();
        int listX = tile == 0 ? 0 : stats.listX();
        float listWidth = baseWidth - tile;
        int handleSize = Math.max(4, Math.min(10, Math.round(5.0f * scale)));
        float handleX = x + (listX + listWidth) * scale - handleSize / 2.0f;
        float handleY = y + hudHeight - handleSize / 2.0f;

        boolean hoveredHud = false;
        boolean hoveredHandle = false;
        boolean nearHud = false;
        boolean handleInput = !PHAZE_HUD_PASS.isBatchPass();

        if (!chatEditing && handleInput) {
            RECT_DRAGGING[hudIndex] = false;
            RECT_RESIZING[hudIndex] = false;
            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], 0.0f, 10.0f, deltaSeconds);
        } else if (chatEditing && handleInput) {
            hoveredHud = stats == null ? isHovered(mouseX, mouseY, x, y, hudWidth, hudHeight)
                    : stats.containsPoint(mouseX - x, mouseY - y);
            hoveredHandle = isHovered(mouseX, mouseY, handleX, handleY, handleSize, handleSize);
            nearHud = isNearRect(mouseX, mouseY, x, y, hudWidth, hudHeight, Math.max(14.0f, 12.0f * scale));
            if (!mouseDown) {
                RECT_DRAGGING[hudIndex] = false;
                RECT_RESIZING[hudIndex] = false;
            } else if (!wasMouseDown && !isAnyHudInteractionActive()) {
                if (hoveredHandle) {
                    RECT_RESIZING[hudIndex] = true;
                    RECT_RESIZE_START_WIDTH[hudIndex] = hudWidth;
                    RECT_RESIZE_START_MOUSE_X[hudIndex] = (float) mouseX;
                    RECT_RESIZE_START_MOUSE_Y[hudIndex] = (float) mouseY;
                } else if (hoveredHud) {
                    RECT_DRAGGING[hudIndex] = true;
                    RECT_RESIZE_START_MOUSE_X[hudIndex] = (float) mouseX;
                    RECT_RESIZE_START_MOUSE_Y[hudIndex] = (float) mouseY;
                    RECT_DRAG_OFFSET_X[hudIndex] = (float) mouseX - x;
                    RECT_DRAG_OFFSET_Y[hudIndex] = (float) mouseY - y;
                }
            }

            if (mouseDown) {
                if (RECT_DRAGGING[hudIndex]) {
                    float newX = MathHelper.clamp((float) mouseX - RECT_DRAG_OFFSET_X[hudIndex], 0.0f, maxX);
                    float newY = MathHelper.clamp((float) mouseY - RECT_DRAG_OFFSET_Y[hudIndex], 0.0f, maxY);
                    float centerX = newX + hudWidth * 0.5f;
                    float centerY = newY + hudHeight * 0.5f;
                    boolean snappedToScreenX = false;
                    boolean snappedToScreenY = false;

                    if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                        newX = MathHelper.clamp(screenCenterX - hudWidth * 0.5f, 0.0f, maxX);
                        showVerticalGuideThisFrame = true;
                        snappedToScreenX = true;
                    }
                    if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                        newY = MathHelper.clamp(screenCenterY - hudHeight * 0.5f, 0.0f, maxY);
                        showHorizontalGuideThisFrame = true;
                        snappedToScreenY = true;
                    }
                    if (!snappedToScreenX) {
                        newX = snapHudAlignmentX(hudIndex, newX, newY, hudWidth, hudHeight, maxX, 1.0f);
                    }
                    if (!snappedToScreenY) {
                        newY = snapHudAlignmentY(hudIndex, newX, newY, hudWidth, hudHeight, maxY, 1.0f);
                    }

                    module.setHudX(newX);
                    module.setHudY(newY);
                    x = newX;
                    y = newY;
                    RECT_POSITION_RATIO_X[hudIndex] = maxX <= 0.0f ? 0.0f : x / maxX;
                    RECT_POSITION_RATIO_Y[hudIndex] = maxY <= 0.0f ? 0.0f : y / maxY;
                    handleX = x + (listX + listWidth) * scale - handleSize / 2.0f;
                    handleY = y + hudHeight - handleSize / 2.0f;
                } else if (RECT_RESIZING[hudIndex]) {
                    float deltaX = (float) mouseX - RECT_RESIZE_START_MOUSE_X[hudIndex];
                    float deltaY = (float) mouseY - RECT_RESIZE_START_MOUSE_Y[hudIndex];
                    float delta = (deltaX + deltaY) * 0.5f;

                    float scaleBaseline = scale / module.getHudScale();
                    float minWidth = baseWidth * module.getMinHudScale() * scaleBaseline;
                    float maxWidth = baseWidth * module.getMaxHudScale() * scaleBaseline;
                    float newWidth = MathHelper.clamp(RECT_RESIZE_START_WIDTH[hudIndex] + delta * 0.9f, minWidth, maxWidth);
                    float newScale = snapAndAnnounceHudScale(
                            module, newWidth / baseWidth / scaleBaseline,
                            module.getMinHudScale(), module.getMaxHudScale());

                    module.setHudScale(newScale);
                    scale = module.getRenderHudScale();
                    hudWidth = baseWidth * scale;
                    hudHeight = baseHeight * scale;
                    maxX = Math.max(0.0f, screenWidth - hudWidth);
                    maxY = Math.max(0.0f, screenHeight - hudHeight);
                    x = MathHelper.clamp(module.getHudX(), 0.0f, maxX);
                    y = MathHelper.clamp(module.getHudY(), 0.0f, maxY);
                    module.setHudX(x);
                    module.setHudY(y);
                    RECT_POSITION_RATIO_X[hudIndex] = maxX <= 0.0f ? 0.0f : x / maxX;
                    RECT_POSITION_RATIO_Y[hudIndex] = maxY <= 0.0f ? 0.0f : y / maxY;
                    handleSize = Math.max(4, Math.min(10, Math.round(5.0f * scale)));
                    handleX = x + (listX + listWidth) * scale - handleSize / 2.0f;
                    handleY = y + hudHeight - handleSize / 2.0f;
                }
            }

            if (RECT_DRAGGING[hudIndex]) {
                float centerX = x + hudWidth * 0.5f;
                float centerY = y + hudHeight * 0.5f;
                if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                    showVerticalGuideThisFrame = true;
                }
                if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                    showHorizontalGuideThisFrame = true;
                }
            }

            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], hoveredHud ? 1.0f : 0.0f, 10.0f, deltaSeconds);
        }

        rememberHudSnapBounds(hudIndex, module, x, y, hudWidth, hudHeight);

        if (chatEditing && handleInput) {
            if (RECT_RESIZING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_HRESIZE, 4);
            } else if (RECT_DRAGGING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_MOVE, 3);
            }
        }

        if (hudIndex == HUD_BOSS_BAR && chatEditing && !BossBarHud.getInstance().hasLiveBars()) {
            ((BossBarHudAccess) client.inGameHud.getBossBarHud()).phaze$renderPreview(context);
        }

        float textY = textPanelY(baseHeight);
        int hoverOutlineThickness = Math.max(1, Math.round(BASE_HOVER_OUTLINE_THICKNESS / Math.max(1.0f, scale)));

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);

        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);

        boolean standardBackground = hudIndex != HUD_SCOREBOARD && module.drawsBackground();
        if (standardBackground && hudIndex != HUD_KEYSTROKES) {
            float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
            if (blurRadius > 0.0f) {
                float safeScale = Math.max(scale, 1.0f);
                float normalizedBlurRadius = blurRadius;
                float blurQuality = getOptimizedHudBlurQuality(normalizedBlurRadius);
                long blurStateKey = makeHudBlurStateKey(normalizedBlurRadius, safeScale, listX, 0, listWidth, baseHeight);
                if (tile > 0) blurStateKey ^= makeHudBlurStateKey(normalizedBlurRadius, safeScale, tileX, 0, tile, tile);
                Blur.INSTANCE.registerHudBlurState(hudIndex, blurStateKey);

                if (blurQuality > 0.0f && listWidth > 1.5f && baseHeight > 1.5f) {
                    blurPanel(context, module, listX, listWidth, baseHeight, blurQuality);
                    if (tile > 0) blurPanel(context, module, tileX, tile, tile, blurQuality);
                }
            }
        }

        if (standardBackground) {
            int targetBgColor = module.getResolvedBackgroundColor(client);
            if (!RECT_BG_COLOR_INITIALIZED[hudIndex]) {
                RECT_BG_ANIMATED_COLOR[hudIndex] = targetBgColor;
                RECT_BG_COLOR_INITIALIZED[hudIndex] = true;
            } else {
                RECT_BG_ANIMATED_COLOR[hudIndex] = approachColorExp(RECT_BG_ANIMATED_COLOR[hudIndex], targetBgColor, 12.0f, deltaSeconds);
            }

            int bgColor = RECT_BG_ANIMATED_COLOR[hudIndex];
            if (chatEditing) {
                int hoverFill = withAlpha(0xFFFFFF, (int) (30.0f * RECT_HOVER_PROGRESS[hudIndex]));
                bgColor = blendARGB(bgColor, hoverFill);
            }
            if (hudIndex != HUD_KEYSTROKES) {
                renderSolidHudBackground(context, listX, 0, listWidth, baseHeight, bgColor, module.cornerRounding.getValue());
                HudPaint.drawBorder(context, module, listX, 0, listWidth, baseHeight);
                if (tile > 0) {
                    renderSolidHudBackground(context, tileX, 0, tile, tile, bgColor, module.cornerRounding.getValue());
                    HudPaint.drawBorder(context, module, tileX, 0, tile, tile);
                }
            }
        }

        if (module instanceof HudContent content) content.paint(context, client, chatEditing);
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
        } else if (!text.isEmpty() && hudIndex != HUD_BOSS_BAR) {
            float textX = RectHudModule.textPanelX(baseWidth + (hasServerIcon(module) ? baseHeight : 0),
                    getHudTextWidth(client, text, HUD_TEXT_SIZE) + PanelContent.iconSpace(module));
            PanelContent.draw(context, client, module, text, x, y, scale, textX, textY, textColor);
        }

        if (chatEditing && handleInput && RECT_HOVER_PROGRESS[hudIndex] > 0.05f) {
            int borderColor = withAlpha(0xFFFFFF, (int) (175.0f * RECT_HOVER_PROGRESS[hudIndex]));
            drawPanelOutline(context, module, x, y, hudWidth, hudHeight, scale, hoverOutlineThickness, borderColor);
        }

        boolean showResizeHandle = chatEditing && handleInput && (RECT_RESIZING[hudIndex] || hoveredHandle || hoveredHud || nearHud);
        if (showResizeHandle) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(0.0f, 0.0f);
            int hX = Math.round(handleX);
            int hY = Math.round(handleY);
            int handleColor = RECT_RESIZING[hudIndex] ? withAlpha(0xFFFFFF, 255) : HANDLE_COLOR;
            context.fill(hX, hY, hX + handleSize, hY + handleSize, handleColor);

            if (hoveredHandle || RECT_RESIZING[hudIndex]) {
                int borderColor = withAlpha(0xFFFFFF, 220);
                drawOutlineNoOverlap(context, hX - 1, hY - 1, handleSize + 2, handleSize + 2, borderColor);
            }
            context.getMatrices().popMatrix();
        }

        context.getMatrices().popMatrix();
    }

    private static void drawPanelOutline(DrawContext context, Module owner, float x, float y, float width,
                                         float height, float scale, int thickness, int color) {
        if (owner instanceof PvpStatsHud panel && panel.attachedIconSize() > 0) {
            float size = panel.attachedIconSize() * scale;
            drawOuterOutline(context, x + panel.iconX() * scale, y, size, size, thickness, color);
            x += panel.listX() * scale;
            width -= size;
        }
        drawOuterOutline(context, x, y, width, height, thickness, color);
    }

    private static void blurPanel(DrawContext context, RectHudModule module, float x, float width, float height, float quality) {
        Blur.INSTANCE.renderCached(ShapeProperties.create(context.getMatrices(), x, 0, width, height)
                .round(getClampedHudCornerRadius(module.cornerRounding.getValue(), width, height))
                .softness(0).quality(quality).color(0xFFFFFFFF).build());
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

    private static void renderArmorHud(
            DrawContext context,
            MinecraftClient client,
            ArmorHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        armorStacksCache.clear();
        armorDurabilityTextsCache.clear();
        armorNamesCache.clear();
        boolean names = module.itemNames.isValue();
        boolean twoLines = false;

        int maxTextWidth = 0;
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot slot = ARMOR_SLOTS[i];
            if (slot == EquipmentSlot.MAINHAND && !module.mainHand.isValue()) continue;
            if (slot == EquipmentSlot.OFFHAND && !module.offHand.isValue()) continue;
            ItemStack stack = client.player.getEquippedStack(slot);
            if (stack.isEmpty()) {
                if (!chatEditing) continue;
                if (PREVIEW_STACKS[i] == null) PREVIEW_STACKS[i] = new ItemStack(EQUIPMENT_PREVIEW[i]);
                stack = PREVIEW_STACKS[i];
            }
            String label = module.durabilityLabel(slot, stack);
            int labelWidth = (int) Math.ceil(getHudTextWidth(client, label, HUD_TEXT_SIZE));
            if (names) {
                String name = stack.getName().getString();
                armorNamesCache.add(name);
                labelWidth = Math.max(labelWidth, (int) Math.ceil(getHudTextWidth(client, name, HUD_TEXT_SIZE)));
                twoLines |= !label.isEmpty();
            }
            EQUIPMENT_LAYOUT.include(armorStacksCache.size(), labelWidth);
            armorStacksCache.add(stack);
            armorDurabilityTextsCache.add(label);
            maxTextWidth = Math.max(maxTextWidth, labelWidth);
        }
        List<ItemStack> stacks = armorStacksCache;
        List<String> durabilityTexts = armorDurabilityTextsCache;
        if (stacks.isEmpty() && !module.showProtection.isValue()) return;

        EquipmentLayout.Slots layout = EQUIPMENT_LAYOUT;
        layout.measure(client, module, stacks.size(), maxTextWidth, twoLines);
        float scale = module.getRenderHudScale();
        float baseWidth = layout.width();
        float baseHeight = layout.height();
        float hudWidth = baseWidth * scale;
        float hudHeight = baseHeight * scale;

        float maxX = Math.max(0.0f, screenWidth - hudWidth);
        float maxY = Math.max(0.0f, screenHeight - hudHeight);
        module.setHudLayoutSize(hudWidth, hudHeight);
        var origin = module.hudPosition();
        float x = origin.x();
        float y = origin.y();
        int currentScreenWidth = Math.round(screenWidth);
        int currentScreenHeight = Math.round(screenHeight);
        boolean resized = armorLayoutInitialized
                && (armorLastScreenWidth != currentScreenWidth || armorLastScreenHeight != currentScreenHeight);
        x = MathHelper.clamp(x, 0.0f, maxX);
        y = MathHelper.clamp(y, 0.0f, maxY);
        if (x != origin.x()) module.setHudX(x);
        if (y != origin.y()) module.setHudY(y);
        armorPositionRatioX = maxX <= 0.0f ? 0.0f : x / maxX;
        armorPositionRatioY = maxY <= 0.0f ? 0.0f : y / maxY;
        armorLastScreenWidth = currentScreenWidth;
        armorLastScreenHeight = currentScreenHeight;
        armorLayoutInitialized = true;

        int handleSize = Math.max(4, Math.min(10, Math.round(5.0f * scale)));
        float handleX = x + hudWidth - handleSize / 2.0f;
        float handleY = y + hudHeight - handleSize / 2.0f;
        boolean hovered = false;
        boolean hoveredHandle = false;
        boolean nearHud = false;
        boolean handleInput = !PHAZE_HUD_PASS.isBatchPass();

        if (!chatEditing && handleInput) {
            armorDragging = false;
            armorResizing = false;
            armorHoverProgress = approachExp(armorHoverProgress, 0.0f, 10.0f, deltaSeconds);
        } else if (chatEditing && handleInput) {
            hovered = isHovered(mouseX, mouseY, x, y, hudWidth, hudHeight);
            hoveredHandle = isHovered(mouseX, mouseY, handleX, handleY, handleSize, handleSize);
            nearHud = isNearRect(mouseX, mouseY, x, y, hudWidth, hudHeight, Math.max(14.0f, 12.0f * scale));
            if (!mouseDown) {
                armorDragging = false;
                armorResizing = false;
            } else if (!wasMouseDown && !isAnyHudInteractionActive()) {
                if (hoveredHandle) {
                    armorResizing = true;
                    armorResizeStartScale = scale;
                    armorResizeStartMouseX = (float) mouseX;
                    armorResizeStartMouseY = (float) mouseY;
                } else if (hovered) {
                    armorDragging = true;
                    armorDragOffsetX = (float) mouseX - x;
                    armorDragOffsetY = (float) mouseY - y;
                }
            }

            if (mouseDown) {
                if (armorDragging) {
                    float newX = MathHelper.clamp((float) mouseX - armorDragOffsetX, 0.0f, maxX);
                    float newY = MathHelper.clamp((float) mouseY - armorDragOffsetY, 0.0f, maxY);
                    float centerX = newX + hudWidth * 0.5f;
                    float centerY = newY + hudHeight * 0.5f;
                    boolean snappedToScreenX = false;
                    boolean snappedToScreenY = false;

                    if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                        newX = MathHelper.clamp(screenCenterX - hudWidth * 0.5f, 0.0f, maxX);
                        showVerticalGuideThisFrame = true;
                        snappedToScreenX = true;
                    }
                    if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                        newY = MathHelper.clamp(screenCenterY - hudHeight * 0.5f, 0.0f, maxY);
                        showHorizontalGuideThisFrame = true;
                        snappedToScreenY = true;
                    }
                    if (!snappedToScreenX) {
                        newX = snapHudAlignmentX(HUD_SNAP_ARMOR, newX, newY, hudWidth, hudHeight, maxX, 1.0f);
                    }
                    if (!snappedToScreenY) {
                        newY = snapHudAlignmentY(HUD_SNAP_ARMOR, newX, newY, hudWidth, hudHeight, maxY, 1.0f);
                    }

                    module.setHudX(newX);
                    module.setHudY(newY);
                    x = newX;
                    y = newY;
                    armorPositionRatioX = maxX <= 0.0f ? 0.0f : x / maxX;
                    armorPositionRatioY = maxY <= 0.0f ? 0.0f : y / maxY;
                    handleX = x + hudWidth - handleSize / 2.0f;
                    handleY = y + hudHeight - handleSize / 2.0f;
                } else if (armorResizing) {
                    float deltaX = (float) mouseX - armorResizeStartMouseX;
                    float deltaY = (float) mouseY - armorResizeStartMouseY;
                    float delta = (deltaX + deltaY) * 0.5f;
                    float newScale = (armorResizeStartScale + (delta * 0.9f) / BASE_WIDTH) / 2.0F;
                    newScale = snapAndAnnounceHudScale(
                            module, newScale, module.getMinHudScale(), module.getMaxHudScale());
                    module.setHudScale(newScale);
                    scale = module.getRenderHudScale();
                    hudWidth = baseWidth * scale;
                    hudHeight = baseHeight * scale;
                    maxX = Math.max(0.0f, screenWidth - hudWidth);
                    maxY = Math.max(0.0f, screenHeight - hudHeight);
                    x = MathHelper.clamp(module.getHudX(), 0.0f, maxX);
                    y = MathHelper.clamp(module.getHudY(), 0.0f, maxY);
                    module.setHudX(x);
                    module.setHudY(y);
                    armorPositionRatioX = maxX <= 0.0f ? 0.0f : x / maxX;
                    armorPositionRatioY = maxY <= 0.0f ? 0.0f : y / maxY;
                    handleSize = Math.max(4, Math.min(10, Math.round(5.0f * scale)));
                    handleX = x + hudWidth - handleSize / 2.0f;
                    handleY = y + hudHeight - handleSize / 2.0f;
                }
            }

            if (armorDragging) {
                float centerX = x + hudWidth * 0.5f;
                float centerY = y + hudHeight * 0.5f;
                if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                    showVerticalGuideThisFrame = true;
                }
                if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                    showHorizontalGuideThisFrame = true;
                }
            }

            armorHoverProgress = approachExp(armorHoverProgress, hovered ? 1.0f : 0.0f, 10.0f, deltaSeconds);
        }

        rememberHudSnapBounds(HUD_SNAP_ARMOR, module, x, y, hudWidth, hudHeight);

        if (chatEditing && handleInput) {
            if (armorResizing) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_HRESIZE, 4);
            } else if (armorDragging) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_MOVE, 3);
            }
        }

        boolean rightHalf = x + hudWidth * 0.5f > screenCenterX;
        int hoverOutlineThickness = Math.max(1, Math.round(2.0f / Math.max(1.0f, scale)));

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);

        if (module.background.isValue()) {
            float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
            if (blurRadius > 0.0f) {
                float safeScale = Math.max(scale, 1.0f);
                float normalizedBlurRadius = blurRadius;
                float blurX = 0.0f;
                float blurY = 0.0f;
                float blurWidth = baseWidth;
                float blurHeight = baseHeight;
                float blurQuality = getOptimizedHudBlurQuality(normalizedBlurRadius);
                long blurStateKey = makeHudBlurStateKey(normalizedBlurRadius, safeScale, blurX, blurY, blurWidth, blurHeight);
                Blur.INSTANCE.registerHudBlurState(HUD_ARMOR_BLUR_SLOT, blurStateKey);

                if (blurQuality > 0.0f && blurWidth > 1.5f && blurHeight > 1.5f) {
                    Blur.INSTANCE.renderCached(ShapeProperties.create(context.getMatrices(), blurX, blurY, blurWidth, blurHeight)
                            .round(getClampedHudCornerRadius(module.cornerRounding.getValue(), blurWidth, blurHeight))
                            .softness(0.0f)
                            .quality(blurQuality)
                            .color(0xFFFFFFFF)
                            .build());
                }
            }
        }

        if (module.background.isValue()) {
            int targetBgColor = module.getResolvedBackgroundColor(client);
            if (!armorBackgroundColorInitialized) {
                armorAnimatedBackgroundColor = targetBgColor;
                armorBackgroundColorInitialized = true;
            } else {
                armorAnimatedBackgroundColor = approachColorExp(armorAnimatedBackgroundColor, targetBgColor, 12.0f, deltaSeconds);
            }

            int bgColor = armorAnimatedBackgroundColor;
            if (chatEditing) {
                int hoverFill = withAlpha(0xFFFFFF, (int) (30.0f * armorHoverProgress));
                bgColor = blendARGB(bgColor, hoverFill);
            }
            renderSolidHudBackground(context, 0.0F, 0.0F, baseWidth, baseHeight, bgColor,
                    module.cornerRounding.getValue());
            HudPaint.drawBorder(context, module, 0, 0, baseWidth, baseHeight);
        }

        for (int i = 0; i < stacks.size(); i++) {
            ItemStack stack = stacks.get(i);
            int iconX = layout.iconX(i, rightHalf);
            int iconY = layout.iconY(i);
            context.drawItem(stack, iconX, iconY);
            EquipmentLayout.drawOverlay(context, client, module, stack, iconX, iconY);
        }
        layout.drawProtection(context, client, module);
        context.getMatrices().popMatrix();

        for (int i = 0; i < stacks.size(); i++) {
            String durabilityText = durabilityTexts.get(i);
            if (names) {
                String name = armorNamesCache.get(i);
                float nameX = layout.labelX(i, rightHalf, getHudTextWidth(client, name, HUD_TEXT_SIZE));
                float nameY = layout.labelY(i) + (twoLines && durabilityText.isEmpty() ? 4 : 0);
                renderScaledHudTextColored(context, client, name, x, y, nameX, nameY, HUD_TEXT_SIZE, scale, module.textShadow.isValue(), module.textColor.getColor());
            }
            if (durabilityText.isEmpty()) continue;
            ItemStack stackForColor = stacks.get(i);
            float textWidth = getHudTextWidth(client, durabilityText, HUD_TEXT_SIZE);
            float textX = layout.labelX(i, rightHalf, textWidth);
            float textY = layout.labelY(i) + (twoLines ? 9 : 0);

            int stackMax = stackForColor.getMaxDamage();
            int stackRemaining = Math.max(0, stackMax - stackForColor.getDamage());
            int textColor = module.colorForDurability(stackRemaining, stackMax);

            renderScaledHudTextColored(context, client, durabilityText, x, y, textX, textY, HUD_TEXT_SIZE, scale, module.textShadow.isValue(), textColor);
        }

        if (chatEditing && handleInput && armorHoverProgress > 0.05f) {
            int borderColor = withAlpha(0xFFFFFF, (int) (160.0f * armorHoverProgress));
            drawOuterOutline(context, x, y, hudWidth, hudHeight, hoverOutlineThickness, borderColor);
        }

        boolean showResizeHandle = chatEditing && handleInput && (armorResizing || hoveredHandle || hovered || nearHud);
        if (showResizeHandle) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(0.0f, 0.0f);
            int hX = Math.round(handleX);
            int hY = Math.round(handleY);
            int handleColor = armorResizing ? withAlpha(0xFFFFFF, 255) : HANDLE_COLOR;
            context.fill(hX, hY, hX + handleSize, hY + handleSize, handleColor);

            if (hoveredHandle || armorResizing) {
                int borderColor = withAlpha(0xFFFFFF, 220);
                drawOutlineNoOverlap(context, hX - 1, hY - 1, handleSize + 2, handleSize + 2, borderColor);
            }
            context.getMatrices().popMatrix();
        }

        context.getMatrices().popMatrix();
    }

    private static void renderConsumableHud(
            DrawContext context,
            MinecraftClient client,
            vorga.phazeclient.implement.features.modules.hud.Consumable module,
            int hudIndex,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        vorga.phazeclient.implement.features.modules.hud.Consumable.Layout layout = module.computeLayout(chatEditing);
        if (layout.entries().isEmpty()) {
            return;
        }

        float baseWidth = layout.baseWidth();
        float baseHeight = layout.baseHeight();

        module.setHudScale(MathHelper.clamp(module.getHudScale(), module.getMinHudScale(), module.getMaxHudScale()));
        float scale = module.getRenderHudScale();
        float hudWidth = baseWidth * scale;
        float hudHeight = baseHeight * scale;

        float maxX = Math.max(0.0f, screenWidth - hudWidth);
        float maxY = Math.max(0.0f, screenHeight - hudHeight);
        module.setHudLayoutSize(hudWidth, hudHeight);
        var origin = module.hudPosition();
        float x = MathHelper.clamp(origin.x(), 0.0f, maxX);
        float y = MathHelper.clamp(origin.y(), 0.0f, maxY);
        if (x != origin.x()) module.setHudX(x);
        if (y != origin.y()) module.setHudY(y);

        int handleSize = Math.max(4, Math.min(10, Math.round(5.0f * scale)));
        float handleX = x + hudWidth - handleSize;
        float handleY = y + hudHeight - handleSize;
        boolean hovered = false;
        boolean hoveredHandle = false;
        boolean nearHud = false;
        boolean handleInput = !PHAZE_HUD_PASS.isBatchPass();

        if (!chatEditing && handleInput) {
            RECT_DRAGGING[hudIndex] = false;
            RECT_RESIZING[hudIndex] = false;
            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], 0.0f, 10.0f, deltaSeconds);
        } else if (chatEditing && handleInput) {
            hovered = isHovered(mouseX, mouseY, x, y, hudWidth, hudHeight);
            hoveredHandle = isHovered(mouseX, mouseY, handleX, handleY, handleSize, handleSize);
            nearHud = isNearRect(mouseX, mouseY, x, y, hudWidth, hudHeight, Math.max(14.0f, 12.0f * scale));
            if (!mouseDown) {
                RECT_DRAGGING[hudIndex] = false;
                RECT_RESIZING[hudIndex] = false;
            } else if (!wasMouseDown && !isAnyHudInteractionActive()) {
                if (hoveredHandle) {
                    RECT_RESIZING[hudIndex] = true;
                    RECT_RESIZE_START_WIDTH[hudIndex] = scale;
                    RECT_RESIZE_START_MOUSE_X[hudIndex] = (float) mouseX;
                    RECT_RESIZE_START_MOUSE_Y[hudIndex] = (float) mouseY;
                } else if (hovered) {
                    RECT_DRAGGING[hudIndex] = true;
                    RECT_DRAG_OFFSET_X[hudIndex] = (float) mouseX - x;
                    RECT_DRAG_OFFSET_Y[hudIndex] = (float) mouseY - y;
                }
            }

            if (mouseDown) {
                if (RECT_DRAGGING[hudIndex]) {
                    float newX = MathHelper.clamp((float) mouseX - RECT_DRAG_OFFSET_X[hudIndex], 0.0f, maxX);
                    float newY = MathHelper.clamp((float) mouseY - RECT_DRAG_OFFSET_Y[hudIndex], 0.0f, maxY);
                    float centerX = newX + hudWidth * 0.5f;
                    float centerY = newY + hudHeight * 0.5f;
                    boolean snappedToScreenX = false;
                    boolean snappedToScreenY = false;
                    if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                        newX = MathHelper.clamp(screenCenterX - hudWidth * 0.5f, 0.0f, maxX);
                        showVerticalGuideThisFrame = true;
                        snappedToScreenX = true;
                    }
                    if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                        newY = MathHelper.clamp(screenCenterY - hudHeight * 0.5f, 0.0f, maxY);
                        showHorizontalGuideThisFrame = true;
                        snappedToScreenY = true;
                    }
                    if (!snappedToScreenX) {
                        newX = snapHudAlignmentX(hudIndex, newX, newY, hudWidth, hudHeight, maxX, 1.0f);
                    }
                    if (!snappedToScreenY) {
                        newY = snapHudAlignmentY(hudIndex, newX, newY, hudWidth, hudHeight, maxY, 1.0f);
                    }
                    module.setHudX(newX);
                    module.setHudY(newY);
                    x = newX;
                    y = newY;
                    handleX = x + hudWidth - handleSize;
                    handleY = y + hudHeight - handleSize;
                } else if (RECT_RESIZING[hudIndex]) {
                    float deltaX = (float) mouseX - RECT_RESIZE_START_MOUSE_X[hudIndex];
                    float deltaY = (float) mouseY - RECT_RESIZE_START_MOUSE_Y[hudIndex];
                    float delta = (deltaX + deltaY) * 0.5f;
                    float newScale =
                            (RECT_RESIZE_START_WIDTH[hudIndex] + (delta * 0.9f) / BASE_WIDTH) / 2.0F;
                    newScale = snapAndAnnounceHudScale(
                            module, newScale, module.getMinHudScale(), module.getMaxHudScale());
                    module.setHudScale(newScale);
                    scale = module.getRenderHudScale();
                    hudWidth = baseWidth * scale;
                    hudHeight = baseHeight * scale;
                    maxX = Math.max(0.0f, screenWidth - hudWidth);
                    maxY = Math.max(0.0f, screenHeight - hudHeight);
                    x = MathHelper.clamp(module.getHudX(), 0.0f, maxX);
                    y = MathHelper.clamp(module.getHudY(), 0.0f, maxY);
                    module.setHudX(x);
                    module.setHudY(y);
                    handleSize = Math.max(4, Math.min(10, Math.round(5.0f * scale)));
                    handleX = x + hudWidth - handleSize;
                    handleY = y + hudHeight - handleSize;
                }
            }

            if (RECT_DRAGGING[hudIndex]) {
                float centerX = x + hudWidth * 0.5f;
                float centerY = y + hudHeight * 0.5f;
                if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                    showVerticalGuideThisFrame = true;
                }
                if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                    showHorizontalGuideThisFrame = true;
                }
            }

            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], hovered ? 1.0f : 0.0f, 10.0f, deltaSeconds);
        }

        rememberHudSnapBounds(hudIndex, module, x, y, hudWidth, hudHeight);

        if (chatEditing && handleInput) {
            if (RECT_RESIZING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_HRESIZE, 4);
            } else if (RECT_DRAGGING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_MOVE, 3);
            }
        }

        int hoverOutlineThickness = Math.max(1, Math.round(2.0f / Math.max(1.0f, scale)));

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);

        if (module.background.isValue() && module.grouped.isValue()) {
            float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
            if (blurRadius > 0.0f) {
                float safeScale = Math.max(scale, 1.0f);
                float normalizedBlurRadius = blurRadius;
                float blurX = 0.0f;
                float blurY = 0.0f;
                float blurWidth = baseWidth;
                float blurHeight = baseHeight;
                float blurQuality = getOptimizedHudBlurQuality(normalizedBlurRadius);
                long blurStateKey = makeHudBlurStateKey(normalizedBlurRadius, safeScale, blurX, blurY, blurWidth, blurHeight);
                Blur.INSTANCE.registerHudBlurState(hudIndex, blurStateKey);

                if (blurQuality > 0.0f && blurWidth > 1.5f && blurHeight > 1.5f) {
                    Blur.INSTANCE.renderCached(ShapeProperties.create(context.getMatrices(), blurX, blurY, blurWidth, blurHeight)
                            .round(getClampedHudCornerRadius(module.cornerRounding.getValue(), blurWidth, blurHeight))
                            .softness(0.0f)
                            .quality(blurQuality)
                            .color(0xFFFFFFFF)
                            .build());
                }
            }
        }

        if (module.background.isValue() && module.grouped.isValue()) {
            int targetBgColor = module.getResolvedBackgroundColor(client);
            if (!RECT_BG_COLOR_INITIALIZED[hudIndex]) {
                RECT_BG_ANIMATED_COLOR[hudIndex] = targetBgColor;
                RECT_BG_COLOR_INITIALIZED[hudIndex] = true;
            } else {
                RECT_BG_ANIMATED_COLOR[hudIndex] = approachColorExp(RECT_BG_ANIMATED_COLOR[hudIndex], targetBgColor, 12.0f, deltaSeconds);
            }
            int bgColor = RECT_BG_ANIMATED_COLOR[hudIndex];
            if (chatEditing) {
                int hoverFill = withAlpha(0xFFFFFF, (int) (30.0f * RECT_HOVER_PROGRESS[hudIndex]));
                bgColor = blendARGB(bgColor, hoverFill);
            }
            renderSolidHudBackground(context, 0.0F, 0.0F, baseWidth, baseHeight, bgColor,
                    module.cornerRounding.getValue());
            HudPaint.drawBorder(context, module, 0, 0, baseWidth, baseHeight);
        }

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

        if (chatEditing && handleInput && RECT_HOVER_PROGRESS[hudIndex] > 0.05f) {
            int borderColor = withAlpha(0xFFFFFF, (int) (160.0f * RECT_HOVER_PROGRESS[hudIndex]));
            drawOuterOutline(context, x, y, hudWidth, hudHeight, hoverOutlineThickness, borderColor);
        }

        boolean showResizeHandle = chatEditing && handleInput && (RECT_RESIZING[hudIndex] || hoveredHandle || hovered || nearHud);
        if (showResizeHandle) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(0.0f, 0.0f);
            int hX = Math.round(handleX);
            int hY = Math.round(handleY);
            int handleColor = RECT_RESIZING[hudIndex] ? withAlpha(0xFFFFFF, 255) : HANDLE_COLOR;
            context.fill(hX, hY, hX + handleSize, hY + handleSize, handleColor);
            if (hoveredHandle || RECT_RESIZING[hudIndex]) {
                int borderColor = withAlpha(0xFFFFFF, 220);
                drawOutlineNoOverlap(context, hX - 1, hY - 1, handleSize + 2, handleSize + 2, borderColor);
            }
            context.getMatrices().popMatrix();
        }

        context.getMatrices().popMatrix();
    }

    private static void renderCoordinatesHud(
            DrawContext context,
            MinecraftClient client,
            CoordinatesHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (!module.isEnabled() || client.player == null || client.world == null) {
            return;
        }

        BlockPos pos = client.player.getBlockPos();
        boolean hidden = StreamerMode.getInstance().isHideCoordinatesEnabled();
        boolean horizontal = module.horizontal.isValue();
        boolean signs = module.showDirection.isValue() && module.showAxisSigns.isValue();
        String facing = getFacing8Point(client.player.getYaw(0.0f));
        String eastWest = signs ? getDirectionXSign(facing) : "";
        String northSouth = signs ? getDirectionZSign(facing) : "";
        var lines = COORDINATE_LINES;
        lines.clear();
        if (!hidden && module.showX.isValue()) addCoordinate(lines, module, "X", module.coordinate(client.player.getX()), module.valueColorFor("X"));
        if (!hidden && module.showY.isValue()) addCoordinate(lines, module, "Y", module.coordinate(client.player.getY()), module.valueColorFor("Y"));
        if (!hidden && module.showZ.isValue()) addCoordinate(lines, module, "Z", module.coordinate(client.player.getZ()), module.valueColorFor("Z"));
        if (!hidden && module.showChunk.isValue()) addCoordinate(lines, module, "C", ChunkSectionPos.getLocalCoord(pos.getX()) + "/"
                + ChunkSectionPos.getLocalCoord(pos.getZ()), module.valueColorFor("C"));
        if (module.showBiome.isValue()) {
            String path = client.world.getBiome(pos).getKey().map(key -> key.getValue().getPath()).orElse("Unknown");
            if (!path.equals(lastBiomePath)) {
                lastBiomePath = path;
                lastBiomeName = toTitleCase(path);
                lastBiomeColor = getBiomeColor(path);
            }
            addCoordinate(lines, module, "Biome", lastBiomeName,
                    module.presetBiomeColor.isValue() ? lastBiomeColor : module.valueColorFor("Biome"));
        }
        if (horizontal && module.showDirection.isValue()) {
            var title = Text.literal(facing).withColor(module.valueColorFor("Facing") & 0xFFFFFF);
            if (!eastWest.isEmpty()) title.append(Text.literal(" " + eastWest).withColor(module.xSignColor.getColor() & 0xFFFFFF));
            if (!northSouth.isEmpty()) title.append(Text.literal(" " + northSouth).withColor(module.zSignColor.getColor() & 0xFFFFFF));
            lines.add(new CoordinateLine("Facing", title));
        }
        if (lines.isEmpty() && !module.showDirection.isValue()) {
            if (!chatEditing) return;
            lines.add(new CoordinateLine("X", Text.literal("Coordinates")));
        }

        int padding = module.background.isValue() ? 5 : 0;
        int lineHeight = client.textRenderer.fontHeight + 2;
        int width = 0, height = 0, cursor = 0;
        for (var line : lines) {
            line.x = module.offsetX(line.row) + (horizontal ? cursor : 0);
            line.y = module.offsetY(line.row) + (horizontal ? 0 : cursor);
            int rowWidth = line.x + client.textRenderer.getWidth(line.text);
            int rowHeight = line.y + lineHeight;
            width = Math.max(width, rowWidth);
            height = Math.max(height, rowHeight);
            cursor = horizontal ? rowWidth + 6 : cursor + lineHeight;
        }
        boolean column = module.showDirection.isValue() && !horizontal;
        int facingX = width + module.offsetX("Facing") + 10;
        int facingY = module.offsetY("Facing") + (signs ? lineHeight : Math.max(0, (height - lineHeight) / 2));
        if (column) {
            width = facingX + 10;
            height = Math.max(height, facingY + (signs ? 2 : 1) * lineHeight);
        }
        renderRectHud(context, client, module, "", HUD_COORDINATES, chatEditing, mouseX, mouseY, mouseDown,
                deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY,
                width + 2 * padding, height + (padding == 0 ? 0 : padding + 2));

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
            var origin = module.hudPosition();
            context.getMatrices().translate(origin.x(), origin.y());
            context.getMatrices().scale(module.getRenderHudScale(), module.getRenderHudScale());
            context.getMatrices().translate(padding, padding);
            boolean shadow = module.textShadow.isValue();
            for (var line : lines) {
                context.drawText(client.textRenderer, line.text, line.x, line.y, module.textColor.getColor(), shadow);
            }
            if (column) {
                context.drawText(client.textRenderer, facing, facingX - client.textRenderer.getWidth(facing) / 2, facingY,
                        module.valueColorFor("Facing"), shadow);
                if (!eastWest.isEmpty()) context.drawText(client.textRenderer, eastWest, facingX - client.textRenderer.getWidth(eastWest) / 2,
                        facingY - lineHeight, module.xSignColor.getColor(), shadow);
                if (!northSouth.isEmpty()) context.drawText(client.textRenderer, northSouth, facingX - client.textRenderer.getWidth(northSouth) / 2,
                        facingY + lineHeight, module.zSignColor.getColor(), shadow);
            }
        } finally {
            context.getMatrices().popMatrix();
        }
    }

    // One immutable text tree per active row. Width is measured with the current font every frame.
    private static final java.util.ArrayList<CoordinateLine> COORDINATE_LINES = new java.util.ArrayList<>(6);
    private static final java.util.Map<String, CoordinateLine> COORDINATE_CACHE = new java.util.HashMap<>();
    private static String lastBiomePath, lastBiomeName;
    private static int lastBiomeColor;

    private static final class CoordinateLine {
        final String row;
        Text text;
        String value;
        int label, brackets, color, x, y;

        CoordinateLine(String row, Text text) {
            this.row = row;
            this.text = text;
        }
    }

    private static void addCoordinate(java.util.List<CoordinateLine> lines, CoordinatesHud module, String row, String value, int color) {
        int brackets = !module.background.isValue() && module.showBrackets.isValue() ? module.bracketColor.getColor() & 0xFFFFFF : -1;
        int label = module.labels.isSelected(row) ? module.labelColorFor(row) & 0xFFFFFF : -1;
        var cached = COORDINATE_CACHE.computeIfAbsent(row, key -> new CoordinateLine(key, null));
        if (!value.equals(cached.value) || cached.color != color || cached.label != label || cached.brackets != brackets) {
            var line = Text.empty();
            if (brackets >= 0) line.append(Text.literal("[").withColor(brackets));
            if (label >= 0) line.append(Text.literal(row + ": ").withColor(label));
            line.append(Text.literal(value).withColor(color & 0xFFFFFF));
            if (brackets >= 0) line.append(Text.literal("]").withColor(brackets));
            cached.value = value;
            cached.color = color;
            cached.label = label;
            cached.brackets = brackets;
            cached.text = line;
        }
        lines.add(cached);
    }

    private static void renderPingHud(
            DrawContext context,
            MinecraftClient client,
            PingHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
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
        renderRectHud(context, client, module, "", HUD_PING, chatEditing, mouseX, mouseY, mouseDown,
                deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY, baseWidth, baseHeight);

        float scale = module.getRenderHudScale();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
            var origin = module.hudPosition();
            context.getMatrices().translate(origin.x(), origin.y());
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
            int hudIndex,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        float baseWidth = module.textPanelWidth(client.textRenderer.getWidth(text));
        float baseHeight = module.textPanelHeight(client.textRenderer.fontHeight);
        module.ensureDefaultHudPosition(screenWidth, screenHeight, baseWidth, baseHeight);

        renderRectHud(context, client, module, "", hudIndex, chatEditing, mouseX, mouseY, mouseDown,
                deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY, baseWidth, baseHeight);
        var origin = module.hudPosition();
        float x = origin.x();
        float y = origin.y();
        float scale = module.getRenderHudScale();

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);
        float textX = RectHudModule.textPanelX(baseWidth, client.textRenderer.getWidth(text));
        float textY = textPanelY(baseHeight);
        context.drawText(client.textRenderer, text, Math.round(textX), Math.round(textY), module.textColor.getColor(), module.textShadow.isValue());
        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();
    }

    private static void renderScoreboardHud(
            DrawContext context,
            MinecraftClient client,
            ScoreboardHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (!module.isEnabled() || client.world == null || client.player == null) {
            return;
        }

        if (module.hideScoreboard.isValue() && !chatEditing) return;
        var scoreboard = client.world.getScoreboard();
        var playerTeam = client.player == null ? null : scoreboard.getScoreHolderTeam(client.player.getNameForScoreboard());
        var teamSlot = playerTeam == null ? null : ScoreboardDisplaySlot.fromFormatting(playerTeam.getColor());
        var objective = teamSlot == null ? null : scoreboard.getObjectiveForSlot(teamSlot);
        if (objective == null) objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null && !chatEditing) return;

        var entries = objective == null ? java.util.List.<net.minecraft.scoreboard.ScoreboardEntry>of()
                : scoreboard.getScoreboardEntries(objective);
        var filteredEntries = entries.stream()
                .filter(entry -> !entry.hidden())
                .sorted((a, b) -> {
                    int byValue = Integer.compare(b.value(), a.value());
                    if (byValue != 0) return byValue;
                    return String.CASE_INSENSITIVE_ORDER.compare(a.owner(), b.owner());
                })
                .limit(15)
                .toList();
        boolean preview = filteredEntries.isEmpty();
        if (preview && !chatEditing) return;

        NickHider nickHider = NickHider.getInstance();
        boolean shouldHideNick = nickHider != null && nickHider.isEnabled();

        var numberFormat = objective == null ? net.minecraft.scoreboard.number.StyledNumberFormat.RED
                : objective.getNumberFormatOr(net.minecraft.scoreboard.number.StyledNumberFormat.RED);
        var sidebarEntries = new java.util.ArrayList<ScoreboardSidebarEntry>();
        for (var entry : filteredEntries) {
            var team = scoreboard.getScoreHolderTeam(entry.owner());
            var name = entry.name();
            net.minecraft.text.Text decoratedName = net.minecraft.scoreboard.Team.decorateName(team, name);
            if (shouldHideNick) {
                decoratedName = nickHider.rewrite(decoratedName);
            }
            var formattedScore = entry.formatted(numberFormat);
            int scoreWidth = client.textRenderer.getWidth(formattedScore);
            boolean hasScore = module.showNumbers.isValue() && scoreWidth > 0;

            sidebarEntries.add(new ScoreboardSidebarEntry(decoratedName, formattedScore, hasScore, scoreWidth));
        }

        if (preview) {
            String[] names = {"Quartz", "Birch", "Copper", "Amethyst"};
            for (int i = 0; i < names.length; i++) {
                Text score = Text.literal(Integer.toString(names.length - i - 1)).withColor(0xFF5555);
                sidebarEntries.add(new ScoreboardSidebarEntry(Text.literal(names[i]), score, module.showNumbers.isValue(),
                        client.textRenderer.getWidth(score)));
            }
        }
        Text title = preview ? Text.literal("Phaze Client") : objective.getDisplayName();
        if (shouldHideNick) {
            title = nickHider.rewrite(title);
        }
        int titleWidth = client.textRenderer.getWidth(title);
        int maxContentWidth = module.showTitle.isValue() ? titleWidth : 0;
        int scoreGap = client.textRenderer.getWidth(": ");
        int entryCount = sidebarEntries.size();

        for (var sidebarEntry : sidebarEntries) {
            int textWidth = client.textRenderer.getWidth(sidebarEntry.name());
            boolean hideZeroScore = sidebarEntry.hasScore()
                    && module.showNumbers.isValue()
                    && !module.showZeros.isValue()
                    && isZeroScoreText(sidebarEntry.score());
            int scoreWidth = (sidebarEntry.hasScore() && !hideZeroScore) ? sidebarEntry.scoreWidth() : 0;
            if (scoreWidth > 0) {
                maxContentWidth = Math.max(maxContentWidth, textWidth + scoreWidth + scoreGap);
            } else {
                maxContentWidth = Math.max(maxContentWidth, textWidth);
            }
        }

        float baseWidth = maxContentWidth + 2;
        int topInset = module.showTitle.isValue() ? 10 : 1;
        float baseHeight = entryCount * 9.0f + topInset;

        boolean automatic = !module.isPositionInitialized();
        if (automatic) {
            float scale = module.getRenderHudScale();
            module.setSidebarWidth(baseWidth * scale);
            module.setHudX(Math.max(0, screenWidth - baseWidth * scale));
            module.setHudY(Math.max(0, (screenHeight - baseHeight * scale) * 0.5f));
            module.setPositionInitialized(false);
        }

        try {
            renderRectHud(context, client, module, "", HUD_SCOREBOARD, chatEditing, mouseX, mouseY, mouseDown,
                    deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY, baseWidth, baseHeight);
        } finally {
            if (automatic && ((!RECT_DRAGGING[HUD_SCOREBOARD] && !RECT_RESIZING[HUD_SCOREBOARD])
                    || ((float) mouseX == RECT_RESIZE_START_MOUSE_X[HUD_SCOREBOARD]
                    && (float) mouseY == RECT_RESIZE_START_MOUSE_Y[HUD_SCOREBOARD]))) {
                module.setPositionInitialized(false);
            }
        }

        var origin = module.hudPosition();
        float hudX = origin.x();
        float hudY = origin.y();
        float hudScale = module.getRenderHudScale();

        int rightEdgeLocal = Math.round(baseWidth);
        int textLeftLocal = 2;
        int verticalPosLocal = entryCount * 9;

        int targetTitleBgColor = module.headerColor.getColor();
        int targetRowBgColor = module.shouldUseVanillaColors()
                ? 0x50000000 : module.getResolvedBackgroundColor(client);

        int titleBgColor;
        int rowBgColor;
        if (!scoreboardBackgroundColorsInitialized) {
            scoreboardAnimatedTitleColor = targetTitleBgColor;
            scoreboardAnimatedRowColor = targetRowBgColor;
            scoreboardBackgroundColorsInitialized = true;
        } else {
            scoreboardAnimatedTitleColor = approachColorExp(scoreboardAnimatedTitleColor, targetTitleBgColor, 12.0f, deltaSeconds);
            scoreboardAnimatedRowColor = approachColorExp(scoreboardAnimatedRowColor, targetRowBgColor, 12.0f, deltaSeconds);
        }
        titleBgColor = scoreboardAnimatedTitleColor;
        rowBgColor = scoreboardAnimatedRowColor;

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(hudX, hudY);
        context.getMatrices().scale(hudScale, hudScale);
        context.getMatrices().translate(0.0f, topInset);

        if (module.background.isValue()) {
            int backgroundTopLocal = -topInset;
            int backgroundBottomLocal = verticalPosLocal;

            float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
            if (blurRadius > 0.0f) {
                float safeScale = Math.max(hudScale, 1.0f);
                float normalizedBlurRadius = blurRadius;
                float blurQuality = getOptimizedHudBlurQuality(normalizedBlurRadius);
                float blurWidth = rightEdgeLocal;
                float blurHeight = backgroundBottomLocal - backgroundTopLocal;
                long blurStateKey = makeHudBlurStateKey(
                        normalizedBlurRadius,
                        safeScale,
                        0.0f,
                        backgroundTopLocal,
                        blurWidth,
                        blurHeight
                );
                Blur.INSTANCE.registerHudBlurState(HUD_SCOREBOARD, blurStateKey);
                draw(context);
                if (blurQuality > 0.0f && blurWidth > 1.5f && blurHeight > 1.5f) {
                    Blur.INSTANCE.renderCached(ShapeProperties.create(context.getMatrices(),
                                    0.0f, backgroundTopLocal, blurWidth, blurHeight)
                            .round(0.0F)
                            .softness(0.0f)
                            .quality(blurQuality)
                            .color(0xFFFFFFFF)
                            .build());
                }
                renderScoreboardBackground(module, context, topInset, rightEdgeLocal, verticalPosLocal,
                        titleBgColor, rowBgColor);
            } else {
                renderScoreboardBackground(module, context, topInset, rightEdgeLocal, verticalPosLocal,
                        titleBgColor, rowBgColor);
            }
        }

        if (module.showTitle.isValue()) {
            int titleX = (rightEdgeLocal - titleWidth) / 2;
            var textRenderer = client.textRenderer;
            context.drawText(textRenderer, title, titleX, -topInset + 1, module.textColor.getColor(), module.textShadow.isValue());
        }

        for (int i = 0; i < entryCount; i++) {
            var sidebarEntry = sidebarEntries.get(i);
            int rowY = verticalPosLocal - (entryCount - i) * 9;

            var textRenderer = client.textRenderer;
            context.drawText(textRenderer, sidebarEntry.name(), textLeftLocal, rowY, module.textColor.getColor(), module.textShadow.isValue());

            if (module.showNumbers.isValue() && sidebarEntry.hasScore()) {
                if (!module.showZeros.isValue() && isZeroScoreText(sidebarEntry.score())) {
                    continue;
                }
                float scoreWidth = sidebarEntry.scoreWidth();
                float scoreX = rightEdgeLocal - scoreWidth;
                context.drawText(textRenderer, sidebarEntry.score(), (int) scoreX, rowY, module.textColor.getColor(), module.textShadow.isValue());
            }
        }

        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();

    }

    private static void renderScoreboardBackground(
            ScoreboardHud module,
            DrawContext context,
            int topInset,
            int rightEdgeLocal,
            int verticalPosLocal,
            int titleBgColor,
            int rowBgColor
    ) {
        if (module.showTitle.isValue()) {
            context.fill(0, -topInset, rightEdgeLocal, -1, titleBgColor);
        }
        context.fill(0, -1, rightEdgeLocal, verticalPosLocal, rowBgColor);
        HudPaint.drawBorder(context, module, 0, -topInset, rightEdgeLocal, topInset + verticalPosLocal);
    }

    private static boolean shouldBypassHudBatchingForCurrentScreen(MinecraftClient client) {
        return client != null
                && client.world != null
                && client.currentScreen != null
                && !(client.currentScreen instanceof ChatScreen)
                && !(client.currentScreen instanceof MenuScreen);
    }

    private static boolean isZeroScoreText(Text scoreText) {
        if (scoreText == null) {
            return false;
        }
        String raw = scoreText.getString();
        if (raw == null || raw.isEmpty()) {
            return false;
        }

        boolean sawDigit = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (Character.isDigit(c)) {
                sawDigit = true;
                if (c != '0') {
                    return false;
                }
                continue;
            }
            return false;
        }
        return sawDigit;
    }

    private static void renderKeystrokesHud(
            DrawContext context,
            MinecraftClient client,
            KeystrokesHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (!module.isEnabled()) {
            return;
        }

        prepareKeys(module);
        if (keyLayout.boxes().isEmpty()) {
            HUD_SNAP_VALID[HUD_KEYSTROKES] = false;
            return;
        }
        float baseWidth = keyLayout.width();
        float baseHeight = keyLayout.height();
        renderRectHud(context, client, module, "", HUD_KEYSTROKES, chatEditing, mouseX, mouseY, mouseDown,
                deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY, baseWidth, baseHeight);

        var origin = module.hudPosition();
        float x = origin.x();
        float y = origin.y();
        float scale = module.getRenderHudScale();
        int idleColor = module.background.isValue()
                ? RECT_BG_ANIMATED_COLOR[HUD_KEYSTROKES]
                : 0x00000000;

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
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

    private static void renderPotionHud(
            DrawContext context,
            MinecraftClient client,
            PotionHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (!module.isEnabled() || client.player == null) {
            return;
        }

        List<StatusEffectInstance> effects = new ArrayList<>(client.player.getStatusEffects());
        effects.removeIf(module::excluded);
        boolean sample = chatEditing && effects.isEmpty();
        if (sample) {
            long cycle = System.currentTimeMillis() / 3_000L;
            if (cycle != potionSampleCycle) {
                potionSampleCycle = cycle;
                potionSampleIndex = POTION_PREVIEW_RANDOM.nextInt(PotionPreview.SAMPLES.length);
            }
            effects.add(PotionPreview.SAMPLES[potionSampleIndex]);
        } else if (effects.isEmpty()) return;
        else effects.sort(Comparator.comparing(effect -> effect.getEffectType().value().getName().getString()));

        boolean minimal = module.minimal.isValue();
        boolean names = !minimal && module.showNames.isValue();
        boolean reverse = module.reversed.isValue();
        int count = effects.size();
        String[] labels = new String[count], times = new String[count];
        float maxWidth = 0;
        for (int i = 0; i < count; i++) {
            StatusEffectInstance effect = effects.get(i);
            if (names) {
                String label = getEffectName(effect);
                labels[i] = module.uppercase.isValue() ? label.toUpperCase(java.util.Locale.ROOT) : label;
                maxWidth = Math.max(maxWidth, getHudTextWidth(client, labels[i], HUD_TEXT_SIZE));
            }
            times[i] = module.formatted.isValue() ? module.formattedTime(effect) : formatEffectDuration(effect);
            maxWidth = Math.max(maxWidth, getHudTextWidth(client, times[i], HUD_TEXT_SIZE));
        }

        boolean horizontal = module.horizontal.isValue();
        int columns = horizontal ? Math.min(4, count) : (count + 3) / 4;
        int rows = horizontal ? (count + 3) / 4 : Math.min(4, count);
        float cellWidth = Math.max(41, maxWidth + 6);
        float baseWidth = minimal ? (cellWidth + 3) * columns - 3 : maxWidth + 27;
        float baseHeight = minimal ? 44 * rows - 3 : 2 + count * 22;
        renderRectHud(context, client, module, "", HUD_POTION, chatEditing, mouseX, mouseY, mouseDown,
                deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY, baseWidth, baseHeight);

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
            var origin = module.hudPosition();
            context.getMatrices().translate(origin.x(), origin.y());
            context.getMatrices().scale(module.getRenderHudScale(), module.getRenderHudScale());
            for (int i = 0; i < count; i++) {
                StatusEffectInstance effect = effects.get(i);
                float centerX = (horizontal ? i % 4 : i / 4) * (cellWidth + 3) + cellWidth / 2;
                float rowY = minimal ? (horizontal ? i / 4 : i % 4) * 44 : 3 + 22 * i;
                float iconX = minimal ? centerX - 9 : reverse ? baseWidth - 21 : 3;
                context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, InGameHud.getEffectTexture(effect.getEffectType()),
                        Math.round(iconX), Math.round(rowY + (minimal ? 7 : 0)), 18, 18);
                if (names) {
                    int color = module.textColor.getColor();
                    if (module.effectColors.isValue()) color = effect.getEffectType().value().getColor();
                    else if (module.colorByType.isValue()) {
                        StatusEffectCategory category = effect.getEffectType().value().getCategory();
                        if (category == StatusEffectCategory.BENEFICIAL) color = 0xFF55FF55;
                        else if (category == StatusEffectCategory.HARMFUL) color = 0xFFFF5555;
                    }
                    float left = reverse ? baseWidth - 23 - getHudTextWidth(client, labels[i], HUD_TEXT_SIZE) : 23;
                    renderHudTextColored(context, client, labels[i], left, rowY, HUD_TEXT_SIZE, module.textShadow.isValue(), color);
                }
                int alpha = 255;
                if (!sample && module.flashOnExpiry.isValue() && !effect.isInfinite()
                        && effect.getDuration() <= 20 * module.blinkDuration.getInt()) {
                    alpha = (int) (162 + 93 * Math.sin(System.nanoTime() / 160_000_000.0));
                }
                float timeWidth = getHudTextWidth(client, times[i], HUD_TEXT_SIZE);
                float left = minimal ? centerX - timeWidth / 2 : reverse ? baseWidth - 23 - timeWidth : 23;
                renderHudTextColoredWithAlpha(context, client, times[i], left, rowY + (minimal ? 28 : names ? 10 : 5),
                        HUD_TEXT_SIZE, module.textShadow.isValue(), module.durationColor.getColor(), alpha);
            }
        } finally {
            context.getMatrices().popMatrix();
        }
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
        var origin = module.hudPosition();
        float x = origin.x();
        float y = origin.y();
        float scale = module.getRenderHudScale();

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(scale, scale);
        KEY_OVERLAY.draw(context, client, module, keyLayout, RECT_BG_ANIMATED_COLOR[HUD_KEYSTROKES],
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
        float blurQuality = getOptimizedHudBlurQuality(normalizedBlurRadius);
        if (blurQuality <= 0.0f) {
            return;
        }
        long blurStateKey = makeHudBlurStateKey(normalizedBlurRadius, safeScale, 0.0f, 0.0f, keyLayout.width(), keyLayout.height());
        Blur.INSTANCE.registerHudBlurState(HUD_KEYSTROKES, blurStateKey ^ keyLayoutSignature);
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

    private static float getOptimizedHudBlurQuality(float normalizedBlurRadius) {
        float radius = Math.max(0.0f, normalizedBlurRadius);
        if (radius <= 0.001f) {
            return 0.0f;
        }

        float t = MathHelper.clamp(radius / 32.0f, 0.0f, 1.0f);
        float strength = MathHelper.lerp(t, 0.14f, 0.34f);
        return radius * strength;
    }

    private static long makeHudBlurStateKey(float normalizedRadius, float safeScale, float x, float y, float width, float height) {
        long h = 0x9E3779B97F4A7C15L;
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(normalizedRadius, 100.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(safeScale, 100.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(x, 1000.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(y, 1000.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(width, 1000.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(height, 1000.0f);
        return h;
    }

    private static long quantizeBlurKeyPart(float value, float precision) {
        return Math.round(value * precision);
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

    private static boolean hasAnyHudEnabled() {
        for (RectHudModule panel : contentPanels) if (panel.isEnabled()) return true;
        return FpsHud.getInstance().isEnabled()
                || CpsHud.getInstance().isEnabled()
                || ReachHud.getInstance().isEnabled()
                || ArmorHud.getInstance().isEnabled()
                || SprintHud.getInstance().isEnabled()
                || CoordinatesHud.getInstance().isEnabled()
                || PingHud.getInstance().isEnabled()
                || KeystrokesHud.getInstance().isEnabled()
                || PotionHud.getInstance().isEnabled()
                || DayCounterHud.getInstance().isEnabled()
                || NametagHud.getInstance().isEnabled()
                || TimeHud.getInstance().isEnabled()
                || SessionTimeHud.getInstance().isEnabled()
                || MemoryHud.getInstance().isEnabled()
                || TpsHud.getInstance().isEnabled()
                || ComboCounterHud.getInstance().isEnabled()
                || ServerAddressHud.getInstance().isEnabled()
                || MovementSpeedHud.getInstance().isEnabled()
                || WailaHud.getInstance().isEnabled()
                || HealthIndicator.getInstance().isEnabled()
                || TrapTimer.getInstance().isEnabled()
                || vorga.phazeclient.implement.features.modules.hud.Consumable.getInstance().isEnabled()
                || PaperDoll.getInstance().isEnabled()
                || InventoryHud.getInstance().isEnabled()
                || PackDisplayHud.getInstance().isEnabled()
                || ScoreboardHud.getInstance().isEnabled()
                || BossBarHud.getInstance().isEnabled() && MinecraftClient.getInstance().currentScreen instanceof ChatScreen;
    }

    private static boolean isAnyHudInteractionActive() {
        for (int index = 0; index < RECT_HUD_COUNT; index++) {
            if (RECT_DRAGGING[index] || RECT_RESIZING[index]) return true;
        }
        return armorDragging || armorResizing;
    }

    private static float snapAndAnnounceHudScale(Module module, float rawScale, float minScale, float maxScale) {
        float clamped = MathHelper.clamp(rawScale, minScale, maxScale);
        boolean canReachDefault = minScale <= 1.0F && maxScale >= 1.0F;
        boolean snapped = canReachDefault && clamped >= 0.92F && clamped <= 1.08F;
        float value = snapped ? 1.0F : clamped;
        ScaleSnapOverlay.show(value, snapped, module.getVisibleName() + " Scale");
        return value;
    }

    private static void renderHudGuides(DrawContext context, float screenWidth, float screenHeight, float inverseGuiScale) {
        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);

        if (verticalGuideProgress > 0.01f) {
            int alpha = MathHelper.clamp(Math.round(GUIDE_MAX_ALPHA * verticalGuideProgress), 0, 255);
            int x = Math.round(screenWidth * 0.5f);
            context.fill(x, 0, x + 1, Math.round(screenHeight), withAlpha(0xFFFFFF, alpha));
        }

        if (horizontalGuideProgress > 0.01f) {
            int alpha = MathHelper.clamp(Math.round(GUIDE_MAX_ALPHA * horizontalGuideProgress), 0, 255);
            int y = Math.round(screenHeight * 0.5f);
            context.fill(0, y, Math.round(screenWidth), y + 1, withAlpha(0xFFFFFF, alpha));
        }

        if (hudVerticalGuideProgress > 0.01f && hudVerticalGuideBottom > hudVerticalGuideTop) {
            int alpha = MathHelper.clamp(Math.round(GUIDE_MAX_ALPHA * hudVerticalGuideProgress), 0, 255);
            int x = Math.round(hudVerticalGuideX);
            int top = MathHelper.floor(hudVerticalGuideTop);
            int bottom = MathHelper.ceil(hudVerticalGuideBottom);
            context.fill(x, top, x + 1, bottom, withAlpha(0xFFFFFF, alpha));
        }

        if (hudHorizontalGuideProgress > 0.01f && hudHorizontalGuideRight > hudHorizontalGuideLeft) {
            int alpha = MathHelper.clamp(Math.round(GUIDE_MAX_ALPHA * hudHorizontalGuideProgress), 0, 255);
            int y = Math.round(hudHorizontalGuideY);
            int left = MathHelper.floor(hudHorizontalGuideLeft);
            int right = MathHelper.ceil(hudHorizontalGuideRight);
            context.fill(left, y, right, y + 1, withAlpha(0xFFFFFF, alpha));
        }

        context.getMatrices().popMatrix();
    }

    private static void rememberHudSnapBounds(
            int hudIndex,
            Module owner,
            float x,
            float y,
            float width,
            float height
    ) {
        if (hudIndex < 0 || hudIndex >= HUD_SNAP_COUNT || owner == null || width <= 0.0f || height <= 0.0f) {
            return;
        }
        HUD_SNAP_X[hudIndex] = x;
        HUD_SNAP_Y[hudIndex] = y;
        HUD_SNAP_WIDTH[hudIndex] = width;
        HUD_SNAP_HEIGHT[hudIndex] = height;
        HUD_SNAP_OWNER[hudIndex] = owner;
        HUD_SNAP_VALID[hudIndex] = true;
        MinecraftClient client = MinecraftClient.getInstance();
        float pixelScale = hudPixelScale(owner, client);
        HUD_LAYOUT_BASE_WIDTH[hudIndex] = width / pixelScale;
        HUD_LAYOUT_BASE_HEIGHT[hudIndex] = height / pixelScale;
        float coordinateScale = owner instanceof PaperDoll ? (float) client.getWindow().getScaleFactor() : 1;
        if (owner instanceof RectHudModule rect) rect.setHudLayoutSize(width / coordinateScale, height / coordinateScale);
        else ((ArmorHud) owner).setHudLayoutSize(width, height);
    }

    private static float snapHudAlignmentX(
            int movingIndex,
            float x,
            float y,
            float width,
            float height,
            float maxX,
            float coordinateScale
    ) {
        float safeCoordinateScale = Math.max(0.001f, coordinateScale);
        float bestDistance = Float.MAX_VALUE;
        int bestIndex = -1;
        float bestTargetAnchor = 0.0f;
        float bestMovingAnchorOffset = 0.0f;

        for (int index = 0; index < HUD_SNAP_COUNT; index++) {
            Module owner = HUD_SNAP_OWNER[index];
            if (index == movingIndex || !HUD_SNAP_VALID[index] || owner == null || !owner.isEnabled()) {
                continue;
            }
            float targetLeft = HUD_SNAP_X[index] / safeCoordinateScale;
            float targetCenterX = (HUD_SNAP_X[index] + HUD_SNAP_WIDTH[index] * 0.5f) / safeCoordinateScale;
            float targetRight = (HUD_SNAP_X[index] + HUD_SNAP_WIDTH[index]) / safeCoordinateScale;

            float distance = Math.abs((x + width * 0.5f) - targetCenterX);
            if (distance <= HUD_TO_HUD_SNAP_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                bestIndex = index;
                bestTargetAnchor = targetCenterX;
                bestMovingAnchorOffset = width * 0.5f;
            }

            distance = Math.abs(x - targetLeft);
            if (distance <= HUD_TO_HUD_SNAP_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                bestIndex = index;
                bestTargetAnchor = targetLeft;
                bestMovingAnchorOffset = 0.0f;
            }

            distance = Math.abs((x + width) - targetRight);
            if (distance <= HUD_TO_HUD_SNAP_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                bestIndex = index;
                bestTargetAnchor = targetRight;
                bestMovingAnchorOffset = width;
            }
        }

        if (bestIndex < 0) {
            return x;
        }

        float snappedX = MathHelper.clamp(bestTargetAnchor - bestMovingAnchorOffset, 0.0f, maxX);
        if (Math.abs((snappedX + bestMovingAnchorOffset) - bestTargetAnchor) > 0.01f) {
            return x;
        }
        showHudVerticalGuideThisFrame = true;
        hudVerticalGuideX = bestTargetAnchor * safeCoordinateScale;
        hudVerticalGuideTop = Math.min(y * safeCoordinateScale, HUD_SNAP_Y[bestIndex]);
        hudVerticalGuideBottom = Math.max(
                (y + height) * safeCoordinateScale,
                HUD_SNAP_Y[bestIndex] + HUD_SNAP_HEIGHT[bestIndex]
        );
        return snappedX;
    }

    private static float snapHudAlignmentY(
            int movingIndex,
            float x,
            float y,
            float width,
            float height,
            float maxY,
            float coordinateScale
    ) {
        float safeCoordinateScale = Math.max(0.001f, coordinateScale);
        float bestDistance = Float.MAX_VALUE;
        int bestIndex = -1;
        float bestTargetAnchor = 0.0f;
        float bestMovingAnchorOffset = 0.0f;

        for (int index = 0; index < HUD_SNAP_COUNT; index++) {
            Module owner = HUD_SNAP_OWNER[index];
            if (index == movingIndex || !HUD_SNAP_VALID[index] || owner == null || !owner.isEnabled()) {
                continue;
            }
            float targetTop = HUD_SNAP_Y[index] / safeCoordinateScale;
            float targetCenterY = (HUD_SNAP_Y[index] + HUD_SNAP_HEIGHT[index] * 0.5f) / safeCoordinateScale;
            float targetBottom = (HUD_SNAP_Y[index] + HUD_SNAP_HEIGHT[index]) / safeCoordinateScale;

            float distance = Math.abs((y + height * 0.5f) - targetCenterY);
            if (distance <= HUD_TO_HUD_SNAP_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                bestIndex = index;
                bestTargetAnchor = targetCenterY;
                bestMovingAnchorOffset = height * 0.5f;
            }

            distance = Math.abs(y - targetTop);
            if (distance <= HUD_TO_HUD_SNAP_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                bestIndex = index;
                bestTargetAnchor = targetTop;
                bestMovingAnchorOffset = 0.0f;
            }

            distance = Math.abs((y + height) - targetBottom);
            if (distance <= HUD_TO_HUD_SNAP_RADIUS && distance < bestDistance) {
                bestDistance = distance;
                bestIndex = index;
                bestTargetAnchor = targetBottom;
                bestMovingAnchorOffset = height;
            }
        }

        if (bestIndex < 0) {
            return y;
        }

        float snappedY = MathHelper.clamp(bestTargetAnchor - bestMovingAnchorOffset, 0.0f, maxY);
        if (Math.abs((snappedY + bestMovingAnchorOffset) - bestTargetAnchor) > 0.01f) {
            return y;
        }
        showHudHorizontalGuideThisFrame = true;
        hudHorizontalGuideY = bestTargetAnchor * safeCoordinateScale;
        hudHorizontalGuideLeft = Math.min(x * safeCoordinateScale, HUD_SNAP_X[bestIndex]);
        hudHorizontalGuideRight = Math.max(
                (x + width) * safeCoordinateScale,
                HUD_SNAP_X[bestIndex] + HUD_SNAP_WIDTH[bestIndex]
        );
        return snappedY;
    }

    private static void renderWailaHud(
            DrawContext context,
            MinecraftClient client,
            WailaHud module,
            String text,
            ItemStack icon,
            int hudIndex,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        float lineHeight = client.textRenderer.fontHeight + 1;
        float scale = module.getRenderHudScale();
        if (text.isBlank()) {
            if (!chatEditing) return;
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

        renderRectHud(context, client, module, "", hudIndex,
                chatEditing, mouseX, mouseY, mouseDown, deltaSeconds, inverseGuiScale, screenWidth, screenHeight, screenCenterX, screenCenterY,
                baseWidth, baseHeight);

        var origin = module.hudPosition();
        float x = origin.x();
        float y = origin.y();

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);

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

    private static boolean pmWasMouseDown = false;

    private static final int PHAZE_INV_SLOT = 18;
    private static final int PHAZE_INV_ICON = 16;
    private static final int PHAZE_INV_BORDER = 7;
    private static final Identifier PHAZE_INV_PANEL_SPRITE = Identifier.of("phaze", "shulker_box_tooltip");


    private static void renderPaperDollHud(DrawContext context) {
        PaperDoll module = PaperDoll.getInstance();
        if (module == null || !module.isEnabled()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null || mc.options == null) return;
        if (mc.options.hudHidden) return;

        boolean chatEditing = mc.currentScreen instanceof ChatScreen;
        Entity subject = PaperDollRenderer.subject(mc);
        if (subject == null || !chatEditing && PaperDollRenderer.isHidden(mc, module, subject)) return;

        final int hudIndex = HUD_PAPER_DOLL;
        module.setHudScale(MathHelper.clamp(module.getHudScale(), module.getMinHudScale(), module.getMaxHudScale()));
        float scale = module.getRenderHudScale();
        float panelW = PaperDoll.panelWidth(scale);
        float panelH = PaperDoll.BASE_HEIGHT * scale;

        boolean mouseDown = chatEditing && GLFW.glfwGetMouseButton(
                mc.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        double scaleFactor = mc.getWindow().getScaleFactor();
        if (scaleFactor <= 0.0) scaleFactor = 1.0;
        float mouseX = (float) (mc.mouse.getX() / scaleFactor);
        float mouseY = (float) (mc.mouse.getY() / scaleFactor);

        float scaledScreenW = mc.getWindow().getWidth() / (float) scaleFactor;
        int scaledScreenH = mc.getWindow().getScaledHeight();
        float maxX = Math.max(0.0F, scaledScreenW - panelW);
        float maxY = Math.max(0.0F, scaledScreenH - panelH);

        float panelX = MathHelper.clamp(module.getHudX(), 0.0F, maxX);
        float panelY = MathHelper.clamp(module.getHudY(), 0.0F, maxY);
        module.setHudLayoutSize(panelW, panelH);
        module.setHudX(panelX);
        module.setHudY(panelY);

        int handleSize = Math.max(4, Math.min(8, Math.round(4.0F * scale)));
        float handleX = panelX + panelW - handleSize / 2.0F;
        float handleY = panelY + panelH - handleSize / 2.0F;
        boolean hoveredHud = false;
        boolean hoveredHandle = false;
        boolean nearHud = false;
        boolean handleInput = !PHAZE_HUD_PASS.isBatchPass();

        if (chatEditing && handleInput) {
            hoveredHud = isHovered(mouseX, mouseY, panelX, panelY, panelW, panelH);
            hoveredHandle = isHovered(mouseX, mouseY, handleX, handleY, handleSize, handleSize);
            nearHud = isNearRect(mouseX, mouseY, panelX, panelY, panelW, panelH, Math.max(12.0F, 10.0F * scale));

            if (!mouseDown) {
                RECT_DRAGGING[hudIndex] = false;
                RECT_RESIZING[hudIndex] = false;
            } else if (!pmWasMouseDown && !isAnyHudInteractionActive()) {
                if (hoveredHandle) {
                    RECT_RESIZING[hudIndex] = true;
                    RECT_RESIZE_START_WIDTH[hudIndex] = scale;
                    RECT_RESIZE_START_MOUSE_X[hudIndex] = mouseX;
                    RECT_RESIZE_START_MOUSE_Y[hudIndex] = mouseY;
                } else if (hoveredHud) {
                    RECT_DRAGGING[hudIndex] = true;
                    RECT_DRAG_OFFSET_X[hudIndex] = mouseX - panelX;
                    RECT_DRAG_OFFSET_Y[hudIndex] = mouseY - panelY;
                }
            }

            if (mouseDown) {
                if (RECT_DRAGGING[hudIndex]) {
                    float newX = MathHelper.clamp(mouseX - RECT_DRAG_OFFSET_X[hudIndex], 0.0F, maxX);
                    float newY = MathHelper.clamp(mouseY - RECT_DRAG_OFFSET_Y[hudIndex], 0.0F, maxY);
                    float dragCenterX = newX + panelW * 0.5F;
                    float dragCenterY = newY + panelH * 0.5F;
                    boolean snappedToScreenX = false;
                    boolean snappedToScreenY = false;

                    if (Math.abs(dragCenterX - scaledScreenW * 0.5F) <= GUIDE_SNAP_RADIUS) {
                        newX = MathHelper.clamp(scaledScreenW * 0.5F - panelW * 0.5F, 0.0F, maxX);
                        showVerticalGuideThisFrame = true;
                        snappedToScreenX = true;
                    }
                    if (Math.abs(dragCenterY - scaledScreenH * 0.5F) <= GUIDE_SNAP_RADIUS) {
                        newY = MathHelper.clamp(scaledScreenH * 0.5F - panelH * 0.5F, 0.0F, maxY);
                        showHorizontalGuideThisFrame = true;
                        snappedToScreenY = true;
                    }
                    if (!snappedToScreenX) {
                        newX = snapHudAlignmentX(
                                hudIndex, newX, newY, panelW, panelH, maxX, (float) scaleFactor
                        );
                    }
                    if (!snappedToScreenY) {
                        newY = snapHudAlignmentY(
                                hudIndex, newX, newY, panelW, panelH, maxY, (float) scaleFactor
                        );
                    }

                    panelX = newX;
                    panelY = newY;
                    module.setHudX(panelX);
                    module.setHudY(panelY);
                    handleX = panelX + panelW - handleSize / 2.0F;
                    handleY = panelY + panelH - handleSize / 2.0F;
                } else if (RECT_RESIZING[hudIndex]) {
                    float deltaX = mouseX - RECT_RESIZE_START_MOUSE_X[hudIndex];
                    float deltaY = mouseY - RECT_RESIZE_START_MOUSE_Y[hudIndex];
                    float delta = (deltaX + deltaY) * 0.5F;
                    float newScale = (
                            RECT_RESIZE_START_WIDTH[hudIndex]
                                    + (delta * 0.9F) / PaperDoll.BASE_WIDTH
                    ) / 2.0F;
                    newScale = snapAndAnnounceHudScale(
                            module, newScale, module.getMinHudScale(), module.getMaxHudScale());
                    module.setHudScale(newScale);
                    scale = module.getRenderHudScale();
                    panelW = PaperDoll.panelWidth(scale);
                    panelH = PaperDoll.BASE_HEIGHT * scale;
                    maxX = Math.max(0.0F, scaledScreenW - panelW);
                    maxY = Math.max(0.0F, scaledScreenH - panelH);
                    panelX = MathHelper.clamp(module.getHudX(), 0.0F, maxX);
                    panelY = MathHelper.clamp(module.getHudY(), 0.0F, maxY);
                    module.setHudX(panelX);
                    module.setHudY(panelY);
                    handleSize = Math.max(4, Math.min(8, Math.round(4.0F * scale)));
                    handleX = panelX + panelW - handleSize / 2.0F;
                    handleY = panelY + panelH - handleSize / 2.0F;
                }
            }
        } else if (handleInput) {
            RECT_DRAGGING[hudIndex] = false;
            RECT_RESIZING[hudIndex] = false;
        }

        if (handleInput && RECT_DRAGGING[hudIndex]) {
            float dragCenterX = panelX + panelW * 0.5F;
            float dragCenterY = panelY + panelH * 0.5F;
            if (Math.abs(dragCenterX - scaledScreenW * 0.5F) <= GUIDE_SNAP_RADIUS) {
                showVerticalGuideThisFrame = true;
            }
            if (Math.abs(dragCenterY - scaledScreenH * 0.5F) <= GUIDE_SNAP_RADIUS) {
                showHorizontalGuideThisFrame = true;
            }
        }

        if (handleInput) {
            float hoverTarget = chatEditing && hoveredHud ? 1.0F : 0.0F;
            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], hoverTarget, 10.0F, cachedFrameDeltaSeconds);
            pmWasMouseDown = mouseDown;
        }

        rememberHudSnapBounds(
                hudIndex,
                module,
                panelX * (float) scaleFactor,
                panelY * (float) scaleFactor,
                panelW * (float) scaleFactor,
                panelH * (float) scaleFactor
        );

        if (chatEditing && handleInput) {
            if (RECT_RESIZING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_HRESIZE, 4);
            } else if (RECT_DRAGGING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_MOVE, 3);
            }
        }

        PaperDollRenderer.draw(context, module, subject,
                panelX + panelW * 0.5F, panelY + PaperDoll.FEET_Y * scale,
                PaperDoll.BASE_DOLL_SIZE * scale, mc.getRenderTickCounter().getTickProgress(true));

        if (chatEditing && handleInput && RECT_HOVER_PROGRESS[hudIndex] > 0.05F) {
            int outlineColor = withAlpha(0xFFFFFF, (int) (165.0F * RECT_HOVER_PROGRESS[hudIndex]));
            float gui = (float) scaleFactor;
            context.getMatrices().pushMatrix();
            context.getMatrices().scale(1 / gui, 1 / gui);
            drawOuterOutline(context, panelX * gui, panelY * gui, panelW * gui, panelH * gui, 1, outlineColor);
            context.getMatrices().popMatrix();
        }

        boolean showResizeHandle = chatEditing && handleInput && (RECT_RESIZING[hudIndex] || hoveredHandle || hoveredHud || nearHud);
        if (showResizeHandle) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(0.0F, 0.0F);
            int hX = Math.round(handleX);
            int hY = Math.round(handleY);
            int handleColor = RECT_RESIZING[hudIndex] ? withAlpha(0xFFFFFF, 255) : HANDLE_COLOR;
            context.fill(hX, hY, hX + handleSize, hY + handleSize, handleColor);
            if (hoveredHandle || RECT_RESIZING[hudIndex]) {
                drawOutlineNoOverlap(context, hX - 1, hY - 1, handleSize + 2, handleSize + 2, withAlpha(0xFFFFFF, 220));
            }
            context.getMatrices().popMatrix();
        }
    }


    private static void renderInventoryHud(
            DrawContext context,
            MinecraftClient client,
            InventoryHud module,
            boolean chatEditing,
            double mouseX,
            double mouseY,
            boolean mouseDown,
            float deltaSeconds,
            float inverseGuiScale,
            float screenWidth,
            float screenHeight,
            float screenCenterX,
            float screenCenterY
    ) {
        if (module == null || !module.isEnabled() || client == null || client.player == null || client.options == null) {
            return;
        }
        if (client.options.hudHidden) {
            return;
        }

        if (!module.visible(client, chatEditing)) return;
        final int hudIndex = HUD_INVENTORY;
        module.setHudScale(MathHelper.clamp(module.getHudScale(), module.getMinHudScale(), module.getMaxHudScale()));
        float scale = module.getRenderHudScale();

        int border = module.compact.isValue() ? 0 : PHAZE_INV_BORDER;
        float baseWidth = border * 2.0F + PHAZE_INV_SLOT * 9.0F;
        float baseHeight = border * 2.0F + PHAZE_INV_SLOT * 3.0F;
        float hudWidth = baseWidth * scale;
        float hudHeight = baseHeight * scale;
        float maxX = Math.max(0.0F, screenWidth - hudWidth);
        float maxY = Math.max(0.0F, screenHeight - hudHeight);
        int currentScreenWidth = Math.round(screenWidth);
        int currentScreenHeight = Math.round(screenHeight);
        module.setHudLayoutSize(hudWidth, hudHeight);
        var origin = module.hudPosition();
        float panelX = origin.x();
        float panelY = origin.y();
        boolean resized = RECT_LAYOUT_INITIALIZED[hudIndex]
                && (RECT_LAST_SCREEN_WIDTH[hudIndex] != currentScreenWidth
                || RECT_LAST_SCREEN_HEIGHT[hudIndex] != currentScreenHeight);

        panelX = MathHelper.clamp(panelX, 0.0F, maxX);
        panelY = MathHelper.clamp(panelY, 0.0F, maxY);
        if (panelX != origin.x()) module.setHudX(panelX);
        if (panelY != origin.y()) module.setHudY(panelY);
        RECT_POSITION_RATIO_X[hudIndex] = maxX <= 0.0F ? 0.0F : panelX / maxX;
        RECT_POSITION_RATIO_Y[hudIndex] = maxY <= 0.0F ? 0.0F : panelY / maxY;
        RECT_LAST_SCREEN_WIDTH[hudIndex] = currentScreenWidth;
        RECT_LAST_SCREEN_HEIGHT[hudIndex] = currentScreenHeight;
        RECT_LAYOUT_INITIALIZED[hudIndex] = true;

        int handleSize = Math.max(4, Math.min(10, Math.round(5.0F * scale)));
        float handleX = panelX + hudWidth - handleSize / 2.0F;
        float handleY = panelY + hudHeight - handleSize / 2.0F;
        boolean hoveredHud = false;
        boolean hoveredHandle = false;
        boolean nearHud = false;
        boolean handleInput = !PHAZE_HUD_PASS.isBatchPass();

        if (!chatEditing && handleInput) {
            RECT_DRAGGING[hudIndex] = false;
            RECT_RESIZING[hudIndex] = false;
            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], 0.0F, 10.0F, deltaSeconds);
        } else if (chatEditing && handleInput) {
            hoveredHud = isHovered(mouseX, mouseY, panelX, panelY, hudWidth, hudHeight);
            hoveredHandle = isHovered(mouseX, mouseY, handleX, handleY, handleSize, handleSize);
            nearHud = isNearRect(mouseX, mouseY, panelX, panelY, hudWidth, hudHeight, Math.max(14.0F, 12.0F * scale));

            if (!mouseDown) {
                RECT_DRAGGING[hudIndex] = false;
                RECT_RESIZING[hudIndex] = false;
            } else if (!wasMouseDown && !isAnyHudInteractionActive()) {
                if (hoveredHandle) {
                    RECT_RESIZING[hudIndex] = true;
                    RECT_RESIZE_START_WIDTH[hudIndex] = hudWidth;
                    RECT_RESIZE_START_MOUSE_X[hudIndex] = (float) mouseX;
                    RECT_RESIZE_START_MOUSE_Y[hudIndex] = (float) mouseY;
                } else if (hoveredHud) {
                    RECT_DRAGGING[hudIndex] = true;
                    RECT_DRAG_OFFSET_X[hudIndex] = (float) mouseX - panelX;
                    RECT_DRAG_OFFSET_Y[hudIndex] = (float) mouseY - panelY;
                }
            }

            if (mouseDown) {
                if (RECT_DRAGGING[hudIndex]) {
                    float newX = MathHelper.clamp((float) mouseX - RECT_DRAG_OFFSET_X[hudIndex], 0.0F, maxX);
                    float newY = MathHelper.clamp((float) mouseY - RECT_DRAG_OFFSET_Y[hudIndex], 0.0F, maxY);
                    float centerX = newX + hudWidth * 0.5F;
                    float centerY = newY + hudHeight * 0.5F;
                    boolean snappedToScreenX = false;
                    boolean snappedToScreenY = false;

                    if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                        newX = MathHelper.clamp(screenCenterX - hudWidth * 0.5F, 0.0F, maxX);
                        showVerticalGuideThisFrame = true;
                        snappedToScreenX = true;
                    }
                    if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                        newY = MathHelper.clamp(screenCenterY - hudHeight * 0.5F, 0.0F, maxY);
                        showHorizontalGuideThisFrame = true;
                        snappedToScreenY = true;
                    }
                    if (!snappedToScreenX) {
                        newX = snapHudAlignmentX(hudIndex, newX, newY, hudWidth, hudHeight, maxX, 1.0F);
                    }
                    if (!snappedToScreenY) {
                        newY = snapHudAlignmentY(hudIndex, newX, newY, hudWidth, hudHeight, maxY, 1.0F);
                    }

                    panelX = newX;
                    panelY = newY;
                    module.setHudX(panelX);
                    module.setHudY(panelY);
                    RECT_POSITION_RATIO_X[hudIndex] = maxX <= 0.0F ? 0.0F : panelX / maxX;
                    RECT_POSITION_RATIO_Y[hudIndex] = maxY <= 0.0F ? 0.0F : panelY / maxY;
                    handleX = panelX + hudWidth - handleSize / 2.0F;
                    handleY = panelY + hudHeight - handleSize / 2.0F;
                } else if (RECT_RESIZING[hudIndex]) {
                    float deltaX = (float) mouseX - RECT_RESIZE_START_MOUSE_X[hudIndex];
                    float deltaY = (float) mouseY - RECT_RESIZE_START_MOUSE_Y[hudIndex];
                    float delta = (deltaX + deltaY) * 0.5F;

                    float minWidth = baseWidth * module.getMinHudScale() * 2.0F;
                    float maxWidth = baseWidth * module.getMaxHudScale() * 2.0F;
                    float newWidth = MathHelper.clamp(RECT_RESIZE_START_WIDTH[hudIndex] + delta * 0.9F, minWidth, maxWidth);
                    float newScale = snapAndAnnounceHudScale(
                            module, newWidth / baseWidth / 2.0F,
                            module.getMinHudScale(), module.getMaxHudScale());

                    module.setHudScale(newScale);
                    scale = module.getRenderHudScale();
                    hudWidth = baseWidth * scale;
                    hudHeight = baseHeight * scale;
                    maxX = Math.max(0.0F, screenWidth - hudWidth);
                    maxY = Math.max(0.0F, screenHeight - hudHeight);
                    panelX = MathHelper.clamp(module.getHudX(), 0.0F, maxX);
                    panelY = MathHelper.clamp(module.getHudY(), 0.0F, maxY);
                    module.setHudX(panelX);
                    module.setHudY(panelY);
                    RECT_POSITION_RATIO_X[hudIndex] = maxX <= 0.0F ? 0.0F : panelX / maxX;
                    RECT_POSITION_RATIO_Y[hudIndex] = maxY <= 0.0F ? 0.0F : panelY / maxY;
                    handleSize = Math.max(4, Math.min(10, Math.round(5.0F * scale)));
                    handleX = panelX + hudWidth - handleSize / 2.0F;
                    handleY = panelY + hudHeight - handleSize / 2.0F;
                }
            }

            if (RECT_DRAGGING[hudIndex]) {
                float centerX = panelX + hudWidth * 0.5F;
                float centerY = panelY + hudHeight * 0.5F;
                if (Math.abs(centerX - screenCenterX) <= GUIDE_SNAP_RADIUS) {
                    showVerticalGuideThisFrame = true;
                }
                if (Math.abs(centerY - screenCenterY) <= GUIDE_SNAP_RADIUS) {
                    showHorizontalGuideThisFrame = true;
                }
            }

            RECT_HOVER_PROGRESS[hudIndex] = approachExp(RECT_HOVER_PROGRESS[hudIndex], hoveredHud ? 1.0F : 0.0F, 10.0F, deltaSeconds);
        }

        rememberHudSnapBounds(hudIndex, module, panelX, panelY, hudWidth, hudHeight);

        if (chatEditing && handleInput) {
            if (RECT_RESIZING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_HRESIZE, 4);
            } else if (RECT_DRAGGING[hudIndex]) {
                HudCursorRelay.defer(vorga.phazeclient.api.system.cursor.CursorManager.SHAPE_MOVE, 3);
            }
        }

        int hoverOutlineThickness = Math.max(1, Math.round(BASE_HOVER_OUTLINE_THICKNESS / Math.max(1.0F, scale)));

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(inverseGuiScale, inverseGuiScale);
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

        if (chatEditing && handleInput && RECT_HOVER_PROGRESS[hudIndex] > 0.05F) {
            int outlineColor = withAlpha(0xFFFFFF, (int) (175.0F * RECT_HOVER_PROGRESS[hudIndex]));
            drawOuterOutline(context, panelX, panelY, hudWidth, hudHeight, hoverOutlineThickness, outlineColor);
        }

        boolean showResizeHandle = chatEditing && handleInput && (RECT_RESIZING[hudIndex] || hoveredHandle || hoveredHud || nearHud);
        if (showResizeHandle) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(0.0F, 0.0F);
            int hX = Math.round(handleX);
            int hY = Math.round(handleY);
            int handleColor = RECT_RESIZING[hudIndex] ? withAlpha(0xFFFFFF, 255) : HANDLE_COLOR;
            context.fill(hX, hY, hX + handleSize, hY + handleSize, handleColor);
            if (hoveredHandle || RECT_RESIZING[hudIndex]) {
                drawOutlineNoOverlap(context, hX - 1, hY - 1, handleSize + 2, handleSize + 2, withAlpha(0xFFFFFF, 220));
            }
            context.getMatrices().popMatrix();
        }

        context.getMatrices().popMatrix();
    }
}
