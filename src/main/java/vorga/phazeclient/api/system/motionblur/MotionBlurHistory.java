package vorga.phazeclient.api.system.motionblur;

import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.lang.ref.WeakReference;

/** Previous camera sample, captured at the same point of WorldRenderer.render on every frame. */
final class MotionBlurHistory {
    private static final int STATIC_FRAMES_TO_SKIP = 8;
    // A jump of two chunks in one frame has no useful reprojection overlap.
    private static final double CUT_DISTANCE_SQUARED = 32.0 * 32.0;
    private final Matrix4f previousView = new Matrix4f();
    private final Matrix4f previousProjection = new Matrix4f();
    private final Matrix4f inverse = new Matrix4f();
    private WeakReference<Object> lastWorld;
    private WeakReference<Object> lastScreen;
    private Vec3d previousCamera;
    private int staticFrames;

    void reset() {
        lastWorld = lastScreen = null;
        previousCamera = null;
        staticFrames = 0;
    }

    boolean shouldRender() {
        return previousCamera != null && staticFrames < STATIC_FRAMES_TO_SKIP;
    }

    void capture(Object world, Object screen, Vec3d camera, Matrix4f view, Matrix4f projection, PostEffectShader shader) {
        boolean cut = previousCamera == null || lastWorld.get() != world
                || (lastScreen == null ? screen != null : screen == null || lastScreen.get() != screen)
                || previousCamera.squaredDistanceTo(camera) >= CUT_DISTANCE_SQUARED;
        if (cut) {
            lastWorld = new WeakReference<>(world);
            lastScreen = screen == null ? null : new WeakReference<>(screen);
            previousCamera = camera;
            previousView.set(view);
            previousProjection.set(projection);
            staticFrames = 0;
        }

        boolean unchanged = camera.equals(previousCamera) && view.equals(previousView) && projection.equals(previousProjection);
        staticFrames = unchanged ? Math.min(staticFrames + 1, STATIC_FRAMES_TO_SKIP) : 0;
        // The first stationary frame uploads zero velocity. Reuse it until movement resumes.
        if (staticFrames > 1) return;

        shader.setUniformValue("mvInverse", inverse.set(view).invert());
        shader.setUniformValue("projInverse", inverse.set(projection).invert());
        shader.setUniformValue("prevModelView", previousView);
        shader.setUniformValue("prevProjection", previousProjection);
        // GLSL consumes only cameraPos - prevCameraPos. Subtract in double before converting to float.
        shader.setUniformValue("cameraPos", (float) (camera.x - previousCamera.x),
                (float) (camera.y - previousCamera.y), (float) (camera.z - previousCamera.z));
        shader.setUniformValue("prevCameraPos", 0f, 0f, 0f);
        previousView.set(view);
        previousProjection.set(projection);
        previousCamera = camera;
    }
}
