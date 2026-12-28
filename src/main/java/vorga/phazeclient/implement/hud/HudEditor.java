package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.cursor.HudCursorRelay;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;
import vorga.phazeclient.implement.features.modules.hud.Consumable;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.implement.features.modules.hud.PvpStatsHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;

import static vorga.phazeclient.implement.hud.HudMath.approachExp;
import static vorga.phazeclient.implement.hud.HudMath.isHovered;
import static vorga.phazeclient.implement.hud.HudMath.isNearRect;
import static vorga.phazeclient.implement.hud.HudPaint.drawOuterOutline;
import static vorga.phazeclient.implement.hud.HudPaint.drawOutlineNoOverlap;
import static vorga.phazeclient.implement.hud.HudPaint.withAlpha;
import static vorga.phazeclient.implement.hud.HudStyle.BASE_HOVER_OUTLINE_THICKNESS;
import static vorga.phazeclient.implement.hud.HudStyle.BASE_WIDTH;
import static vorga.phazeclient.implement.hud.HudStyle.HANDLE_COLOR;

/** A single pointer can own one drag or resize. */
final class HudEditor {
    private final HudRegistry registry;
    final HudSnapManager guides = new HudSnapManager();
    private HudState active;
    private boolean resizing;
    private boolean wasMouseDown;
    private float startMouseX, startMouseY, startScale, offsetX, offsetY;

    HudEditor(HudRegistry registry) { this.registry = registry; }

    HudState active() { return active; }
    boolean resizing(HudState state) { return active == state && resizing; }
    boolean dragging(HudState state) { return active == state && !resizing; }

    void reset(boolean mouseDown) {
        active = null;
        wasMouseDown = mouseDown;
        for (HudState state : registry.inputOrder()) state.hover = 0;
        guides.reset();
    }

    void cancel(HudState state) {
        if (active == state) {
            active = null;
            guides.reset();
        }
        state.hover = 0;
    }

    void begin(HudFrame frame) {
        guides.beginFrame();
        if (!frame.chatEditing() || !frame.mouseDown()) active = null;
    }

    void finish(HudFrame frame) {
        if (active != null && !active.valid) cancel(active);
        guides.advance(frame.chatEditing(), frame.deltaSeconds());
        wasMouseDown = frame.mouseDown();
    }

    void updateCached(HudFrame frame) {
        if (!frame.chatEditing()) return;
        // Hit-test the geometry actually visible in the cache. The active resize measures itself below.
        for (HudState state : registry.inputOrder()) {
            if (state.valid) update(state, frame);
        }
    }

    void update(HudState state, HudFrame frame) {
        if (!frame.chatEditing()) return;
        RectHudModule owner = state.owner;
        float mx = (float) frame.mouseX(), my = (float) frame.mouseY();
        boolean hovered = owner instanceof PvpStatsHud stats ? stats.containsPoint(mx - state.x, my - state.y)
                : isHovered(mx, my, state.x, state.y, state.width, state.height);
        state.hover = approachExp(state.hover, hovered ? 1 : 0, 10, frame.deltaSeconds());
        if (active == null && frame.mouseDown() && !wasMouseDown) {
            boolean handle = handle(state, frame.guiScale()).contains(mx, my);
            if (!handle && !hovered) return;
            active = state;
            resizing = handle;
            startMouseX = mx;
            startMouseY = my;
            startScale = owner.getHudScale();
            offsetX = mx - state.x;
            offsetY = my - state.y;
        }
        if (active != state) return;
        if (owner instanceof ScoreboardHud board && !board.isPositionInitialized()
                && mx == startMouseX && my == startMouseY) return;

        float factor = state.coordinateScale(frame.guiScale());
        if (resizing) {
            float delta = (mx - startMouseX + my - startMouseY) * 0.45f;
            float reference = owner instanceof PaperDoll ? PaperDoll.BASE_WIDTH
                    : owner instanceof ArmorHud || owner instanceof Consumable ? BASE_WIDTH : state.baseWidth;
            float baseline = state.pixelScale(frame.guiScale()) / owner.getHudScale();
            float raw = startScale + delta / (reference * baseline);
            owner.setHudScale(CustomHudRenderer.snapAndAnnounceHudScale(owner, raw, owner.getMinHudScale(), owner.getMaxHudScale()));
            state.measure(frame.guiScale());
            state.x = MathHelper.clamp(state.x, 0, frame.maxX(state));
            state.y = MathHelper.clamp(state.y, 0, frame.maxY(state));
            HudCursorRelay.defer(CursorManager.SHAPE_HRESIZE, 4);
        } else {
            state.x = MathHelper.clamp(mx - offsetX, 0, frame.maxX(state));
            state.y = MathHelper.clamp(my - offsetY, 0, frame.maxY(state));
            guides.align(state, registry.inputOrder(), frame);
            HudCursorRelay.defer(CursorManager.SHAPE_MOVE, 3);
        }
        owner.setHudX(state.x / factor);
        owner.setHudY(state.y / factor);
    }

    private record Handle(float x, float y, float size) {
        boolean contains(double mx, double my) { return isHovered(mx, my, x, y, size, size); }
    }

    private static Handle handle(HudState state, float guiScale) {
        RectHudModule owner = state.owner;
        float scale = owner.getRenderHudScale();
        int handleSize = owner instanceof PaperDoll ? Math.max(4, Math.min(8, Math.round(4 * scale)))
                : Math.max(4, Math.min(10, Math.round(5 * scale)));
        float size = handleSize * state.coordinateScale(guiScale);
        float inset = owner instanceof Consumable ? size : size / 2;
        float extra = owner instanceof PvpStatsHud stats ? stats.listRightInset() * scale : 0;
        return new Handle(state.x + state.width - extra - inset, state.y + state.height - inset, size);
    }

    void draw(DrawContext context, MinecraftClient client) {
        float guiScale = (float) client.getWindow().getScaleFactor();
        double mx = client.mouse.getX(), my = client.mouse.getY();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().scale(1 / guiScale, 1 / guiScale);
            for (HudState state : registry.inputOrder()) {
                RectHudModule owner = state.owner;
                if (!state.valid || !owner.isEnabled()) continue;
                boolean model = owner instanceof PaperDoll;
                float scale = owner.getRenderHudScale();
                if (state.hover > 0.05f) {
                    int alpha = model ? 165 : owner instanceof ArmorHud ? 160 : 175;
                    float line = owner instanceof ArmorHud || owner instanceof Consumable ? 2 : BASE_HOVER_OUTLINE_THICKNESS;
                    int thickness = Math.max(1, Math.round(line / Math.max(1, scale)));
                    drawPanelOutline(context, owner, state.x, state.y, state.width, state.height, scale,
                            thickness, withAlpha(0xFFFFFF, (int) (alpha * state.hover)));
                }
                float near = (model ? Math.max(12, 10 * scale) : Math.max(14, 12 * scale)) * state.coordinateScale(guiScale);
                boolean show = resizing(state) || isNearRect(mx, my, state.x, state.y, state.width, state.height, near);
                // The stats list can move its handle outside the usual bottom-right margin.
                if (!show && !(owner instanceof PvpStatsHud)) continue;
                Handle handle = handle(state, guiScale);
                boolean over = handle.contains(mx, my);
                if (!show && !over) continue;
                int x = Math.round(handle.x()), y = Math.round(handle.y()), size = Math.round(handle.size());
                context.fill(x, y, x + size, y + size, resizing(state) ? 0xFFFFFFFF : HANDLE_COLOR);
                if (over || resizing(state)) drawOutlineNoOverlap(context, x - 1, y - 1, size + 2, size + 2, withAlpha(0xFFFFFF, 220));
            }
        } finally {
            context.getMatrices().popMatrix();
        }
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
}
