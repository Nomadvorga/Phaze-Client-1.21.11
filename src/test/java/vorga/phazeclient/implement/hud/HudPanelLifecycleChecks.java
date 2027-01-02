package vorga.phazeclient.implement.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.system.hud.HudRenderModes;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.util.List;

import static vorga.phazeclient.implement.hud.CustomHudRenderer.*;

/** Exercises the dispatcher and editor without a window or a capture target. */
public final class HudPanelLifecycleChecks {
    private static final HudFrame FRAME = new HudFrame(false, 0, 0, false, .05f, 1, 1280, 720, 720, 1);
    private static final HudFrame PRESS = new HudFrame(true, 600, 340, true, .05f, 1, 1280, 720, 720, 2);

    private static final class Panel extends RectHudModule implements HudContent {
        int ticks;

        Panel() { super("armor_hud", "Test panel", 590, 330, 1); }
        @Override public boolean isEnabled() { return true; }
        @Override public void tickHud(MinecraftClient client) { ticks++; }
        @Override public Bounds measure(MinecraftClient client, boolean editing) { return null; }
        @Override public void paint(DrawContext context, MinecraftClient client, boolean editing) { throw new AssertionError(); }
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        try {
            reloadDuringDrag();
            hiddenRows();
            emptyAndFailedDraws();
            manualAnchorAfterHiddenDraw();
            missingCaptureTarget();
            System.out.println("HUD panel lifecycle checks passed");
        } finally {
            initializePanels(List.of());
        }
    }

    private static void dispatch(Panel panel, Runnable renderer) {
        HudState state = stateFor(panel);
        HudState.Draw bound = state.renderer;
        state.renderer = (context, client, frame) -> renderer.run();
        try {
            renderHudInternal(null, null, FRAME);
        } finally {
            state.renderer = bound;
        }
    }

    private static HudState drawPanel(Panel panel) {
        dispatch(panel, () -> layout(panel, FRAME, 50, 30));
        HudState state = stateFor(panel);
        check(state.valid && state.inputRegistered && state.width == 100 && state.height == 60, "measured panel");
        return state;
    }

    private static void startDrag(HudState state) {
        HudFrame release = new HudFrame(true, 600, 340, false, .05f, 1, 1280, 720, 720, 3);
        for (int click = 0; click < 10; click++) {
            for (HudFrame frame : List.of(PRESS, PRESS, release)) {
                editor().begin(frame);
                editor().updateCached(frame);
                editor().finish(frame);
                check(editor().movingPanel() == null && !editor().guides.visible(), "stationary click keeps shared HUD");
            }
        }
        editor().begin(PRESS);
        editor().updateCached(PRESS);
        editor().finish(PRESS);
        HudFrame move = new HudFrame(true, 601, 340, true, .05f, 1, 1280, 720, 720, 4);
        editor().begin(move);
        editor().updateCached(move);
        editor().finish(move);
        LAYERS.selectIsolatedHud(editor().movingPanel());
        check(editor().dragging(state) && editor().guides.visible() && state.hover > 0, "drag at screen center");
    }

    private static void checkReleased(HudState state) {
        check(!state.valid && !state.animating && state.hover == 0, "stale hit area, animation or hover");
        check(LAYERS.selected() == null && editor().active() == null, "stale capture or gesture");
        editor().guides.advance(true, .05f);
        check(!editor().guides.visible(), "guides survived cancellation");
    }

    private static void reloadDuringDrag() {
        Panel first = new Panel(), replacement = new Panel();
        initializePanels(List.of(first, first));
        tickPanels(null);
        HudState original = drawPanel(first);
        startDrag(original);
        original.animating = true;
        first.showWhileTyping.setValue(true);
        setChatOpen(true);
        initializePanels(List.of(replacement));
        checkReleased(original);
        check(!hiddenInChat(first) && first.getHudLayoutHeight() == 0, "removed row and chat state");
        original.renderer = (context, client, frame) -> { throw new AssertionError("removed widget rendered"); };
        renderHudInternal(null, null, FRAME);
        check(!registered(first) && registered(replacement), "stale input cannot revive removed widgets");
        tickPanels(null);
        check(first.ticks == 1 && replacement.ticks == 1, "only current widgets tick, once per identity");
        HudState fresh = drawPanel(replacement);
        check(fresh.blurSlot == 0 && fresh != original, "replacement owns first slot");
        initializePanels(List.of(replacement));
        check(!fresh.valid && !stateFor(replacement).inputRegistered, "retained module gets fresh input state");
        check(replacement.getHudLayoutHeight() == 60, "retained module keeps its measured extent");
    }

    private static void hiddenRows() {
        Panel auto = new Panel(), manual = new Panel();
        manual.setHudPosition(210, 120, 1280, 720);
        auto.showWhileTyping.setValue(true);
        check(!hiddenInChat(auto), "closed chat never hides the panel");
        setChatOpen(true);
        check(hiddenInChat(auto) && !hiddenInChat(manual), "empty chat respects each panel setting");
        setChatOpen(false);
        check(!hiddenInChat(auto), "closing chat restores the panel");
        manual.showWhileTyping.setValue(true);
        initializePanels(List.of(auto, manual));
        drawPanel(manual);
        auto.setHudLayoutSize(100, 60);
        setChatOpen(true);
        prescanBlurStateFlips(true);
        check(auto.followsHudAnchor() && auto.getHudLayoutHeight() == 0 && auto.getHudLayoutWidth() == 0,
                "saved extent cannot reserve a hidden row before its first draw");
        check(!stateFor(manual).valid && manual.getHudLayoutWidth() == 100 && manual.getHudLayoutHeight() == 60
                && manual.getHudX() == 210 && manual.getHudY() == 120 && !manual.followsHudAnchor(), "manual transform");
        setChatOpen(false);
        prescanBlurStateFlips(true);
        HudState state = drawPanel(auto);
        startDrag(state);
        setChatOpen(true);
        prescanBlurStateFlips(true);
        checkReleased(state);
        check(auto.getHudLayoutHeight() == 0, "opening chat releases the row immediately");
    }

    private static void emptyAndFailedDraws() {
        Panel panel = new Panel();
        initializePanels(List.of(panel));
        HudState state = drawPanel(panel);
        startDrag(state);
        RuntimeException failure = new IllegalStateException("after layout");
        try {
            dispatch(panel, () -> {
                layout(panel, FRAME, 80, 40);
                state.animating = true;
                throw failure;
            });
            throw new AssertionError("draw failure swallowed");
        } catch (RuntimeException caught) {
            check(caught == failure, "original failure propagated");
        }
        checkReleased(state);
        check(panel.getHudLayoutHeight() == 0, "failed draw released layout");
        drawPanel(panel);
        dispatch(panel, () -> {});
        checkReleased(state);
        check(panel.getHudLayoutWidth() == 0, "empty draw released layout");
        check(drawPanel(panel) == state, "successful retry reuses the registered state");
    }

    private static void manualAnchorAfterHiddenDraw() {
        Panel panel = new Panel();
        panel.setHudPosition(590, 330, 1280, 720);
        initializePanels(List.of(panel));
        HudState state = drawPanel(panel);
        dispatch(panel, () -> layout(panel, FRAME, 20, 10));
        check(state.x == 650 && state.y == 370, "Live content shares the preview's bottom right corner");
        dispatch(panel, () -> {});
        checkReleased(state);
        check(panel.getHudLayoutWidth() == 40 && panel.getHudLayoutHeight() == 20,
                "Invisible manual HUD retains its anchor extent without a hit area");
        drawPanel(panel);
        check(state.x == 590 && state.y == 330, "Preview returns to its original position after disappearing");
    }

    private static void missingCaptureTarget() throws ReflectiveOperationException {
        if (!RenderSystem.isOnRenderThread()) RenderSystem.initRenderThread();
        Panel panel = new Panel();
        initializePanels(List.of(panel));
        HudState state = drawPanel(panel);
        startDrag(state);
        var field = CustomHudRenderer.class.getDeclaredField("PHAZE_HUD_PASS");
        field.setAccessible(true);
        var modes = (HudRenderModes) field.get(null);
        modes.run(HudRenderModes.Mode.CAPTURE, () -> dispatch(panel, () -> {
            throw new AssertionError("no target for isolated drawing");
        }));
        checkReleased(state);
        check(panel.getHudLayoutHeight() == 0 && LAYERS.transform() == null, "no stale isolated layout");
        drawPanel(panel);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
