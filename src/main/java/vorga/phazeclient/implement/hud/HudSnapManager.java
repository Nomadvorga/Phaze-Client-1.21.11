package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;

import java.util.List;

import static vorga.phazeclient.implement.hud.HudMath.approachExp;
import static vorga.phazeclient.implement.hud.HudPaint.withAlpha;

/** Snap and draw in window pixels. The snap radius scales with the moving widget's coordinate system. */
final class HudSnapManager {
    private static final float GUIDE_SNAP_RADIUS = 3.0f;
    private static final float HUD_TO_HUD_SNAP_RADIUS = 4.0f;
    private static final float GUIDE_FADE_SPEED = 14.0f;
    private static final int GUIDE_MAX_ALPHA = 140;
    private static final float[] ANCHORS = {0.5f, 0, 1};
    private float verticalGuideProgress = 0.0f;
    private float horizontalGuideProgress = 0.0f;
    private boolean showVerticalGuideThisFrame = false;
    private boolean showHorizontalGuideThisFrame = false;
    private float hudVerticalGuideProgress = 0.0f;
    private float hudHorizontalGuideProgress = 0.0f;
    private boolean showHudVerticalGuideThisFrame = false;
    private boolean showHudHorizontalGuideThisFrame = false;
    private float hudVerticalGuideX = 0.0f;
    private float hudVerticalGuideTop = 0.0f;
    private float hudVerticalGuideBottom = 0.0f;
    private float hudHorizontalGuideY = 0.0f;
    private float hudHorizontalGuideLeft = 0.0f;
    private float hudHorizontalGuideRight = 0.0f;

    void reset() {
        beginFrame();
        advance(false, 0);
    }

    void beginFrame() {
        showVerticalGuideThisFrame = false;
        showHorizontalGuideThisFrame = false;
        showHudVerticalGuideThisFrame = false;
        showHudHorizontalGuideThisFrame = false;
    }

    void advance(boolean chatEditing, float deltaSeconds) {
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
    }

    void align(HudState moving, List<HudState> targets, HudFrame frame) {
        float factor = moving.coordinateScale(frame.guiScale());
        float centerX = (frame.screenWidth() - moving.width) * 0.5f;
        float screenHeight = moving.owner instanceof PaperDoll ? frame.scaledHeight() * factor : frame.screenHeight();
        float centerY = (screenHeight - moving.height) * 0.5f;
        if (Math.abs(moving.x - centerX) <= GUIDE_SNAP_RADIUS * factor) {
            moving.x = Math.max(0, centerX);
            showVerticalGuideThisFrame = true;
        } else {
            moving.x = alignAxis(moving, targets, true, frame.maxX(moving), factor);
        }
        if (Math.abs(moving.y - centerY) <= GUIDE_SNAP_RADIUS * factor) {
            moving.y = Math.max(0, centerY);
            showHorizontalGuideThisFrame = true;
        } else {
            moving.y = alignAxis(moving, targets, false, frame.maxY(moving), factor);
        }
    }

    private float alignAxis(HudState moving, List<HudState> targets, boolean xAxis, float limit, float factor) {
        float start = xAxis ? moving.x : moving.y;
        float size = xAxis ? moving.width : moving.height;
        float bestDistance = Float.MAX_VALUE, anchor = 0, snapped = start;
        HudState best = null;
        for (HudState target : targets) {
            if (moving == target || !target.valid || !target.owner.isEnabled()) continue;
            float otherStart = xAxis ? target.x : target.y;
            float otherSize = xAxis ? target.width : target.height;
            for (float position : ANCHORS) {
                float otherAnchor = otherStart + position * otherSize;
                float candidate = otherAnchor - position * size;
                float distance = Math.abs(start - candidate);
                if (distance > HUD_TO_HUD_SNAP_RADIUS * factor || distance >= bestDistance) continue;
                best = target;
                anchor = otherAnchor;
                snapped = candidate;
                bestDistance = distance;
            }
        }
        if (best == null || snapped < 0 || snapped > limit) return start;
        if (xAxis) {
            showHudVerticalGuideThisFrame = true;
            hudVerticalGuideX = anchor;
            hudVerticalGuideTop = Math.min(moving.y, best.y);
            hudVerticalGuideBottom = Math.max(moving.y + moving.height, best.y + best.height);
        } else {
            showHudHorizontalGuideThisFrame = true;
            hudHorizontalGuideY = anchor;
            hudHorizontalGuideLeft = Math.min(moving.x, best.x);
            hudHorizontalGuideRight = Math.max(moving.x + moving.width, best.x + best.width);
        }
        return snapped;
    }

    boolean visible() {
        return verticalGuideProgress > 0.01f || horizontalGuideProgress > 0.01f
                || hudVerticalGuideProgress > 0.01f || hudHorizontalGuideProgress > 0.01f;
    }

    void draw(DrawContext context, float screenWidth, float screenHeight, float inverseGuiScale) {
        if (!visible()) return;
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.scale(inverseGuiScale, inverseGuiScale);
            drawGuides(context, screenWidth, screenHeight);
        } finally {
            matrices.popMatrix();
        }
    }

    private void drawGuides(DrawContext context, float screenWidth, float screenHeight) {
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
    }
}
