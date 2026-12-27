package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;
import net.minecraft.client.render.entity.state.EntityRenderState;
import org.joml.Matrix3x2f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.List;

public record PaperDollGuiElementState(List<Part> parts, Quaternionf rotation, Quaternionf cameraAngle,
                                       Vector3f translation, int x1, int y1, int x2, int y2,
                                       float scale, Matrix3x2f pose, ScreenRect scissorArea,
                                       ScreenRect bounds) implements SpecialGuiElementRenderState {
    public record Part(EntityRenderState state, double x, double y, double z) { }

    // Keep the native pixel density. Only move the target's origin, including at a screen edge.
    static PaperDollGuiElementState place(List<Part> parts, float tilt, float feetX, float feetY,
                                          float size, int width, int height, int side,
                                          Matrix3x2f pose, ScreenRect scissor) {
        int w = Math.min(side, width), h = Math.min(side, height);
        int left = Math.clamp(Math.round(feetX - w * .5F), 0, width - w);
        int top = Math.clamp(Math.round(feetY - size - h * .5F), 0, height - h);
        Quaternionf cameraAngle = new Quaternionf().rotationX(tilt);
        Quaternionf orientation = new Quaternionf().rotationZ((float) Math.PI).mul(cameraAngle);
        Vector3f translation = new Vector3f((feetX - left - w * .5F) / size, (feetY - top - h * .5F) / size, 0);
        return new PaperDollGuiElementState(List.copyOf(parts), orientation, cameraAngle, translation,
                left, top, left + w, top + h, size, new Matrix3x2f(pose), scissor,
                bounds(left, top, left + w, top + h, pose, scissor));
    }

    public PaperDollGuiElementState(List<Part> parts, Quaternionf rotation, Quaternionf cameraAngle,
                                    Vector3f translation, int x1, int y1, int x2, int y2,
                                    float scale, Matrix3x2f pose, ScreenRect scissor) {
        this(List.copyOf(parts), new Quaternionf(rotation), new Quaternionf(cameraAngle), new Vector3f(translation),
                x1, y1, x2, y2, scale, new Matrix3x2f(pose), scissor, bounds(x1, y1, x2, y2, pose, scissor));
    }
    private static ScreenRect bounds(int x1, int y1, int x2, int y2, Matrix3x2f pose, ScreenRect scissor) {
        ScreenRect bounds = new ScreenRect(x1, y1, x2 - x1, y2 - y1).transform(pose);
        return scissor == null ? bounds : scissor.intersection(bounds);
    }
}
