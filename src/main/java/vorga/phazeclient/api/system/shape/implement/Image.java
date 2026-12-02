package vorga.phazeclient.api.system.shape.implement;

import java.util.HashMap;
import java.util.Map;
import lombok.Setter;
import lombok.experimental.Accessors;
import vorga.phazeclient.api.system.draw.PhazeAlpha;
import vorga.phazeclient.api.system.shape.Shape;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.base.QuickImports;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix4f;

@Setter
@Accessors(chain = true)
public class Image implements Shape, QuickImports {

    private static final Map<String, Identifier> IDENTIFIERS = new HashMap<>();

    private String texture;

    @Override
    public void render(ShapeProperties shape) {

        Matrix3x2f pose = new Matrix3x2f(shape.getMatrix());

        Identifier textureId = IDENTIFIERS.computeIfAbsent(texture, Identifier::of);

        float width = shape.getWidth();
        float x = shape.getX() + width;
        float y = shape.getY();

        pose.translate(x, y);
        pose.rotate((float) Math.toRadians(shape.getRotation()));
        pose.translate(-x, -y);

        float rawWidth = shape.getHeight();
        float rawHeight = width;
        float aspectRatio = UiMsdfIconAtlas.resolveAspectRatio(textureId);
        float drawWidth = rawWidth;
        float drawHeight = drawWidth / Math.max(0.0001F, aspectRatio);
        if (drawHeight > rawHeight) {
            drawHeight = rawHeight;
            drawWidth = drawHeight * Math.max(0.0001F, aspectRatio);
        }
        float drawX = x + (rawWidth - drawWidth) * 0.5F;
        float drawY = y + (rawHeight - drawHeight) * 0.5F;

        int color = PhazeAlpha.tint(shape.getColor().x);

        Matrix4f positionMatrix = GuiMatrix.mat4(pose);

        MatrixStack atlasPose = new MatrixStack();
        atlasPose.multiplyPositionMatrix(positionMatrix);

        if (!UiMsdfIconAtlas.renderIcon(atlasPose, textureId, drawX, drawY, drawWidth, drawHeight, color)) {
            renderRawTexture(positionMatrix, textureId, drawX, drawY, drawWidth, drawHeight, color);
        }
    }

    private static void renderRawTexture(Matrix4f positionMatrix, Identifier textureId, float x, float y, float width, float height, int color) {
        var texture = net.minecraft.client.MinecraftClient.getInstance().getTextureManager().getTexture(textureId);
        GuiBatch.texture(texture.getGlTextureView(), texture.sampler).quad(positionMatrix,
                x, y, width, height, 0, 0, 0, 1, 1, color, 0);
    }
}
