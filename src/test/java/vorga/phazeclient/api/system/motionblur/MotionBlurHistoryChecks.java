package vorga.phazeclient.api.system.motionblur;

import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

public final class MotionBlurHistoryChecks {
    public static void main(String[] args) {
        var history = new MotionBlurHistory();
        var uniforms = new Uniforms();
        var view = new Matrix4f();
        var projection = new Matrix4f();
        Object world = new Object();
        for (int sign : new int[]{-1, 1}) {
            for (int distance : new int[]{30_000, 60_000, 29_970_000}) {
                Vec3d from = new Vec3d(sign * (distance - .01), 1, -sign * (distance + .01));
                Vec3d to = new Vec3d(sign * (distance + .01), 1.1, -sign * (distance - .01));
                history.capture(world, null, from, view, projection, uniforms);
                uniforms.delta(0, 0, 0);
                history.capture(world, null, to, view, projection, uniforms);
                uniforms.delta(sign * .02, .1, sign * .02);
                history.capture(world, null, from, view, projection, uniforms);
                uniforms.delta(-sign * .02, -.1, -sign * .02);
            }
        }
        history.capture(world, null, Vec3d.ZERO, view, projection, uniforms);
        uniforms.delta(0, 0, 0);
        int count = uniforms.calls;
        for (int i = 0; i < 7; i++) {
            check(history.shouldRender(), "early skip");
            history.capture(world, null, Vec3d.ZERO, view, projection, uniforms);
        }
        check(!history.shouldRender() && count == uniforms.calls, "stationary camera repeated matrix or vector uploads");
        view.rotateY(.5f);
        history.capture(world, null, Vec3d.ZERO, view, projection, uniforms);
        check(history.shouldRender() && uniforms.calls == count + 6, "rotation did not resume rendering");
        check(uniforms.previous.equals(new Matrix4f()), "mutable input replaced previous camera");
        history.capture(world, null, Vec3d.ZERO, view, projection, uniforms);
        check(uniforms.previous.equals(view), "first stationary frame retained motion");
        Object nextWorld = new Object();
        history.capture(nextWorld, null, new Vec3d(1, 1, 1), view.identity(), projection, uniforms);
        uniforms.delta(0, 0, 0);
        check(uniforms.previous.equals(view), "old world view retained");
        history.capture(nextWorld, new Object(), Vec3d.ZERO, view, projection, uniforms);
        uniforms.delta(0, 0, 0);
        history.reset();
        check(!history.shouldRender(), "reload kept an old frame");
        history.capture(nextWorld, null, Vec3d.ZERO, view, projection, uniforms);
        check(history.shouldRender(), "first frame after reset");
    }

    private static final class Uniforms extends PostEffectShader {
        final Matrix4f previous = new Matrix4f();
        int calls;
        float x, y, z;

        Uniforms() { super(Identifier.of("phazeclient", "motion_blur")); }
        @Override public void setUniformValue(String name, Matrix4f value) {
            calls++;
            if (name.equals("prevModelView")) previous.set(value);
        }
        @Override public void setUniformValue(String name, float x, float y, float z) {
            calls++;
            if (name.equals("prevCameraPos")) {
                check(x == 0 && y == 0 && z == 0, "nonzero origin");
                return;
            }
            this.x = x;
            this.y = y;
            this.z = z;
        }
        void delta(double dx, double dy, double dz) {
            check(Math.abs(x - dx) < 1e-6 && Math.abs(y - dy) < 1e-6 && Math.abs(z - dz) < 1e-6,
                    "bad reprojection delta " + x + ", " + y + ", " + z);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
