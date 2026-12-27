package vorga.phazeclient.implement.menu;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.Window;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.base.util.color.ColorUtil;

import static vorga.phazeclient.api.system.animation.Direction.BACKWARDS;
import static vorga.phazeclient.api.system.animation.Direction.FORWARDS;

/** Window translation lives in overlay space. Only content hit tests invert the zoom around the moving pivot. */
final class MenuDrag {
    private static final int SNAP_RADIUS = 3;
    private final Animation guideX = new DecelerateAnimation().setMs(150).setValue(1);
    private final Animation guideY = new DecelerateAnimation().setMs(150).setValue(1);
    private double offsetX, offsetY;

    void begin(int x, int y, double mouseX, double mouseY, float scale) {
        offsetX = x - overlay(mouseX, scale);
        offsetY = y - overlay(mouseY, scale);
    }

    int x(double pointer, float scale, int width, int viewport, float zoom) {
        return position(overlay(pointer, scale) + offsetX, width, viewport, zoom);
    }

    int y(double pointer, float scale, int height, int viewport, float zoom) {
        return position(overlay(pointer, scale) + offsetY, height, viewport, zoom);
    }

    static double overlay(double pointer, float scale) {
        return scale == 0 ? pointer : pointer / scale;
    }

    private static int position(double requested, int size, int viewport, float zoom) {
        int coordinate = centered(requested, size, viewport) ? (viewport - size) / 2 : (int) Math.round(requested);
        return fit(coordinate, size, viewport, zoom);
    }

    static int fit(int position, int size, int viewport, float zoom) {
        int inset = Math.max(0, (int) Math.ceil(size * (zoom - 1) / 2));
        return Math.max(inset, Math.min(position, viewport - size - inset));
    }

    private static boolean centered(double position, int size, int viewport) {
        return Math.abs(position - (viewport - size) * .5) <= SNAP_RADIUS;
    }

    void resetGuides() {
        guideX.setDirectionAndFinish(BACKWARDS);
        guideY.setDirectionAndFinish(BACKWARDS);
    }

    void renderGuides(DrawContext context, boolean dragging, int x, int y, int width, int height,
                      int viewportWidth, int viewportHeight) {
        guideX.setDirection(dragging && centered(x, width, viewportWidth) ? FORWARDS : BACKWARDS);
        guideY.setDirection(dragging && centered(y, height, viewportHeight) ? FORWARDS : BACKWARDS);
        float alphaX = guideX.getOutputFloat() * 0.5F;
        float alphaY = guideY.getOutputFloat() * 0.5F;
        if (alphaX <= 0 && alphaY <= 0) return;

        Window window = MinecraftClient.getInstance().getWindow();
        int w = window != null ? window.getScaledWidth() : viewportWidth;
        int h = window != null ? window.getScaledHeight() : viewportHeight;
        context.createNewRootLayer();
        if (alphaX > 0) context.fill(w / 2, 0, w / 2 + 1, h, ColorUtil.getText(alphaX));
        if (alphaY > 0) context.fill(0, h / 2, w, h / 2 + 1, ColorUtil.getText(alphaY));
    }
}
