package vorga.phazeclient.api.system.hud;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Exact resolve coverage/generation key; tint, mask and alpha are applied only by the live composite. */
public final class HudBlurResolveKey {
    private final Object source, target;
    private final long sourceRevision, refresh;
    private final int mode, screenWidth, screenHeight;
    private final float radius, x, y, width, height, guiWidth, guiHeight;
    private final Matrix4f matrix;

    public HudBlurResolveKey(Object source, Object target, long sourceRevision, long refresh, float radius, int mode,
                             float x, float y, float width, float height, int screenWidth, int screenHeight,
                             float guiWidth, float guiHeight, Matrix4fc matrix) {
        this.source = source; this.target = target; this.sourceRevision = sourceRevision; this.refresh = refresh;
        this.radius = radius; this.mode = mode; this.x = x; this.y = y; this.width = width; this.height = height;
        this.screenWidth = screenWidth; this.screenHeight = screenHeight; this.guiWidth = guiWidth; this.guiHeight = guiHeight;
        this.matrix = new Matrix4f(matrix);
    }

    public boolean matches(Object source, Object target, long sourceRevision, long refresh, float radius, int mode,
                            float x, float y, float width, float height, int screenWidth, int screenHeight,
                            float guiWidth, float guiHeight, Matrix4fc matrix) {
        return this.source == source && this.target == target && this.sourceRevision == sourceRevision && this.refresh == refresh
                && this.radius == radius && this.mode == mode && this.x == x && this.y == y && this.width == width && this.height == height
                && this.screenWidth == screenWidth && this.screenHeight == screenHeight
                && this.guiWidth == guiWidth && this.guiHeight == guiHeight && this.matrix.equals(matrix);
    }
}
