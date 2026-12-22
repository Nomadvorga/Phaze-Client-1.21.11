package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.util.math.MatrixStack;

public interface CosmeticsBatchWriter {
    boolean phaze$writeCosmetics(float[] quads, MatrixStack.Entry transform, int light, int color);
}
