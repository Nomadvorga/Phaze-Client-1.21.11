package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import vorga.phazeclient.implement.cosmetics.CosmeticTrail.TrailMotion;

import static vorga.phazeclient.implement.cosmetics.PetMotion.PET_SIDE;
import static vorga.phazeclient.implement.cosmetics.PetMotion.PET_BEHIND;
import static vorga.phazeclient.implement.cosmetics.PetMotion.hoverHeight;
import static vorga.phazeclient.implement.cosmetics.CosmeticTrail.TRAIL_BEHIND;

/** Render-thread mannequin and per-category framing shared by catalog thumbnails. */
final class CosmeticMannequin {
    private CosmeticMannequin() { }

    private static PlayerEntityModel catalogMannequin;
    private static PlayerEntityRenderState catalogMannequinState;
    private static boolean catalogPreview;

    static boolean isRendering() { return catalogPreview; }

    static boolean render(CosmeticsState.CosmeticEntry entry, BlockbenchWingModel cosmetic,
                          MatrixStack matrices, VertexConsumerProvider consumers, float width, float height,
                          double animationSeconds) {
        if (catalogMannequin == null) {
            catalogMannequin = new PlayerEntityModel(TexturedModelData.of(
                    PlayerEntityModel.getTexturedModelData(Dilation.NONE, false), 64, 64)
                    .createModel(), false);
            catalogMannequinState = new PlayerEntityRenderState();
        }
        PlayerEntityModel mannequin = catalogMannequin;
        float idleTime = (float) animationSeconds + (entry.name().hashCode() & 1023) * 0.013F;
        catalogMannequinState.age = idleTime * 20.0F;
        catalogMannequinState.relativeHeadYaw = (float) Math.sin(idleTime * 0.7F) * 2.0F;
        catalogMannequinState.pitch = (float) Math.sin(idleTime * 0.9F);
        mannequin.setAngles(catalogMannequinState);
        mannequin.rightArm.visible = mannequin.leftArm.visible = true;
        mannequin.rightLeg.visible = mannequin.leftLeg.visible = true;
        mannequin.rightPants.visible = mannequin.leftPants.visible = true;
        mannequin.rightArm.roll = .065F;
        mannequin.leftArm.roll = -.065F;
        mannequin.rightArm.yaw = mannequin.leftArm.yaw = 0;
        mannequin.rightLeg.roll = mannequin.leftLeg.roll = 0;
        switch (entry.type()) {
            case GLOVES, HAND_EFFECT -> {
                mannequin.rightArm.pitch = -.45F;
                mannequin.rightArm.yaw = -.18F;
                mannequin.rightArm.roll = .14F;
                mannequin.leftArm.pitch = -.22F;
                mannequin.leftArm.yaw = .10F;
                mannequin.leftArm.roll = -.14F;
            }
            case JACKET -> {
                mannequin.rightArm.pitch = mannequin.leftArm.pitch = -.10F;
                mannequin.rightArm.roll = .08F;
                mannequin.leftArm.roll = -.08F;
            }
            case BOOTS -> {
                mannequin.rightLeg.pitch = -.16F;
                mannequin.leftLeg.pitch = .14F;
            }
            default -> {
                mannequin.rightArm.pitch -= .08F;
                mannequin.leftArm.pitch -= .08F;
            }
        }
        CatalogFraming framing = catalogFraming(entry, cosmetic);
        float tilt = -framing.tiltX;
        float yaw = 180.0F - framing.yaw;
        Matrix4f rotation = new Matrix4f().scale(1, 1, -1).rotateX((float) Math.toRadians(tilt))
                .rotateY((float) Math.toRadians(yaw));
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        Vector3f corner = new Vector3f();
        for (int i = 0; i < 8; i++) {
            rotation.transformPosition((i & 1) == 0 ? framing.minX : framing.maxX,
                    (i & 2) == 0 ? framing.minY : framing.maxY,
                    (i & 4) == 0 ? framing.minZ : framing.maxZ, corner);
            minX = Math.min(minX, corner.x); maxX = Math.max(maxX, corner.x);
            minY = Math.min(minY, corner.y); maxY = Math.max(maxY, corner.y);
        }
        float scale = Math.min(width * framing.fill / (maxX - minX),
                height * framing.fill / (maxY - minY));
        boolean previousCatalogPreview = catalogPreview;
        catalogPreview = true;
        matrices.push();
        try {
            matrices.scale(scale, scale, -scale);
            matrices.translate(-(minX + maxX) * .5F, -(minY + maxY) * .5F, 0);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(tilt));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
            mannequin.render(matrices, consumers.getBuffer(mannequin.getLayer(
                    DefaultSkinHelper.getSteve().body().texturePath())), 0x00F000F0, OverlayTexture.DEFAULT_UV, -1);
            cosmetic.animate("idle", animationSeconds);
            renderCatalogCosmeticOnMannequin(matrices, consumers, mannequin, entry, cosmetic,
                    framing.targetY, framing.targetZ);
        } finally {
            catalogPreview = previousCatalogPreview;
            matrices.pop();
        }
        return true;
    }

    private static void renderCatalogCosmeticOnMannequin(MatrixStack matrices, VertexConsumerProvider consumers,
                                                         PlayerEntityModel mannequin,
                                                         CosmeticsState.CosmeticEntry entry,
                                                         BlockbenchWingModel cosmetic,
                                                         float targetY, float targetZ) {
        switch (entry.type()) {
            case HAT, HALO -> {
                matrices.push();
                try {
                    mannequin.head.applyTransform(matrices);
                    cosmetic.transformToAttachment(matrices, 0, -.5F, 0, 1, true, 0);
                    cosmetic.renderCatalog(matrices, consumers, 0x00F000F0, matrices.peek());
                } finally { matrices.pop(); }
            }
            case WING, TAIL, BACK, NECK, AURA -> {
                matrices.push();
                try {
                    mannequin.body.applyTransform(matrices);
                    cosmetic.transformToAttachment(matrices, 0, targetY, targetZ, 1, true, 0);
                    cosmetic.renderCatalog(matrices, consumers, 0x00F000F0, matrices.peek());
                } finally { matrices.pop(); }
            }
            case JACKET -> {
                matrices.push();
                try {
                    mannequin.body.applyTransform(matrices);
                    cosmetic.renderBodyAttachment("body_attachment", matrices, consumers, 0x00F000F0);
                } finally { matrices.pop(); }
                CosmeticsRenderer.renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.rightArm, "right_arm_attachment", false);
                CosmeticsRenderer.renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.leftArm, "left_arm_attachment", false);
            }
            case GLOVES, HAND_EFFECT -> {
                CosmeticsRenderer.renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.rightArm, "right_arm_attachment", false);
                CosmeticsRenderer.renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.leftArm, "left_arm_attachment", false);
            }
            case BOOTS -> {
                CosmeticsRenderer.renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.rightLeg, "right_leg_attachment", false);
                CosmeticsRenderer.renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.leftLeg, "left_leg_attachment", false);
            }
            case PET, TRAIL -> {
                matrices.push();
                try {
                    CosmeticsRenderer.previewWorldAttachment(matrices, entry, cosmetic);
                    cosmetic.renderCatalog(matrices, consumers, 0x00F000F0, matrices.peek());
                } finally { matrices.pop(); }
            }
        }
    }

    private static CatalogFraming catalogFraming(CosmeticsState.CosmeticEntry entry, BlockbenchWingModel cosmetic) {
        return switch (entry.type()) {
            case WING -> {
                float y = cosmetic.attachmentYForVisualCenter(CosmeticsRenderer.wingCenterY(entry));
                float z = .14F + entry.attachmentDepthAdjustment();
                yield unionWithBounds(cosmetic.attachedBounds(y, z), -.50F, .50F, -.50F, 1.50F, -.30F, .30F,
                        -8, 0, .96F, y, z);
            }
            case HAT, HALO -> unionWithBounds(cosmetic.attachedBounds(-.5F, 0), -.50F, .50F, -.50F, .80F, -.30F, .30F,
                    -8, 150, .96F, -.5F, 0);
            case GLOVES -> new CatalogFraming(-.56F, .48F, -.08F, .86F, -.48F, .28F, -10, 148, .92F, 0, 0);
            case HAND_EFFECT -> new CatalogFraming(-.64F, .58F, -.14F, .96F, -.56F, .34F, -10, 148, .90F, 0, 0);
            case BOOTS -> new CatalogFraming(-.42F, .42F, .52F, 1.72F, -.44F, .34F, -10, 146, .92F, 0, 0);
            case JACKET -> new CatalogFraming(-.58F, .58F, -.44F, 1.18F, -.36F, .36F, -9, 156, .92F, 0, 0);
            case TAIL -> unionWithBounds(cosmetic.attachedBounds(.65F, .15F), -.42F, .42F, .14F, 1.28F, -.24F, .30F,
                    -10, 32, .88F, .65F, .15F);
            case NECK -> "shoulder_owl_pet".equalsIgnoreCase(entry.name())
                    ? unionWithBounds(cosmetic.attachedBounds(0, 0), -.45F, .38F, -.55F, .45F, -.30F, .28F, -8, 158, .90F, 0, 0)
                    : unionWithBounds(cosmetic.attachedBounds(0, 0), -.45F, .45F, -.48F, .85F, -.32F, .30F, -9, 154, .92F, 0, 0);
            case AURA -> unionWithBounds(cosmetic.attachedBounds(0, 0), -.50F, .50F, -.50F, 1.50F, -.30F, .30F,
                    -10, 152, .92F, 0, 0);
            case BACK -> unionWithBounds(cosmetic.attachedBounds(.22F, .15F), -.50F, .50F, -.40F, 1.40F, -.30F, .30F,
                    -8, 22, .92F, .22F, .15F);
            case PET -> unionWithBounds(cosmetic.attachedBounds(PET_SIDE, 1.47F - hoverHeight(entry), PET_BEHIND, 1),
                    -.50F, .50F, -.50F, 1.50F, -.30F, .30F, -8, 152, .92F, 1.47F - hoverHeight(entry), PET_BEHIND);
            case TRAIL -> {
                TrailMotion motion = TrailMotion.of(entry);
                float y = 1.5F - motion.height();
                yield unionWithBounds(cosmetic.attachedBounds(0, y, TRAIL_BEHIND, motion.scale),
                        -.50F, .50F, -.50F, 1.50F, -.30F, .30F, -8, 35, .92F, y, TRAIL_BEHIND);
            }
        };
    }

    private static CatalogFraming unionWithBounds(BlockbenchWingModel.Bounds attached,
                                                 float minX, float maxX, float minY, float maxY,
                                                 float minZ, float maxZ, float tiltX, float yaw,
                                                 float fill, float targetY, float targetZ) {
        return new CatalogFraming(Math.min(minX, attached.minX()), Math.max(maxX, attached.maxX()),
                Math.min(minY, attached.minY()), Math.max(maxY, attached.maxY()),
                Math.min(minZ, attached.minZ()), Math.max(maxZ, attached.maxZ()), tiltX, yaw, fill, targetY, targetZ);
    }

    private record CatalogFraming(float minX, float maxX, float minY, float maxY, float minZ, float maxZ,
                                  float tiltX, float yaw, float fill, float targetY, float targetZ) { }

}
