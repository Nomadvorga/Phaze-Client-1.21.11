package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.util.math.MatrixStack;

/** Local model-space transforms measured from the reference's default public API. */
final class SkinLayerPose {
    static final int HEAD = 0, BODY = 1, ARM_RIGHT = 2, ARM_LEFT = 3, LEG = 4, SKULL = 5;

    private SkinLayerPose() {}

    static void apply(MatrixStack matrices, int part, boolean slim, boolean firstPerson) {
        float depth = ThreeDSkins.getInstance().voxelThickness.getValue() / .65f;
        if (part == HEAD || part == SKULL) {
            float scale = (part == HEAD ? 1.18f : 1.1f) + (part == HEAD ? .18f : .1f) * (depth - 1);
            // Preserve the observed operation order: collapsing these three
            // translations shifts a few edge pixels in rotated player poses.
            matrices.translate(0, -.25f, 0);
            matrices.scale(scale, scale, scale);
            matrices.translate(0, .25f, 0);
            matrices.translate(0, -.04f, 0);
        } else {
            float scale = 1 + (firstPerson ? .1f : .15f) * depth;
            matrices.scale(part == BODY ? 1 + .05f * depth : scale, 1 + .035f * depth, scale);
        }
        matrices.scale(1f / 16, 1f / 16, 1f / 16);
        if (part == ARM_RIGHT || part == ARM_LEFT) {
            float offset = slim ? .499f : .998f;
            matrices.translate(part == ARM_RIGHT ? -offset : offset, -.1f, 0);
        } else if (part != HEAD && part != SKULL) matrices.translate(0, -.2f, 0);
    }
}
