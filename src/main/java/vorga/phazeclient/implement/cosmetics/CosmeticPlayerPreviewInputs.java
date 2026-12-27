package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerModelPart;
import net.minecraft.item.ItemStack;

import java.util.Arrays;

public final class CosmeticPlayerPreviewInputs {
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final PlayerModelPart[] PARTS = PlayerModelPart.values();
    private final ItemStack[] equipment = new ItemStack[SLOTS.length];
    private long equipmentRevision;
    private final CosmeticPreviewOutfit outfit = new CosmeticPreviewOutfit();

    public CosmeticPlayerPreviewInputs() { Arrays.fill(equipment, ItemStack.EMPTY); }

    public void clear() {
        Arrays.fill(equipment, ItemStack.EMPTY);
        outfit.clear();
    }

    public Content content(ClientPlayerEntity player, String selection, float yaw, boolean hideEquipped) {
        boolean changed = false;
        for (int i = 0; i < SLOTS.length; i++) {
            ItemStack stack = player.getEquippedStack(SLOTS[i]);
            if (!ItemStack.areEqual(equipment[i], stack)) {
                equipment[i] = stack.copy();
                changed = true;
            }
        }
        if (changed) equipmentRevision++;
        int parts = 0;
        for (PlayerModelPart part : PARTS) if (player.isModelPartVisible(part)) parts |= part.getBitFlag();
        CosmeticsState cosmetics = CosmeticsState.getInstance();
        Object asset = CosmeticsRenderer.previewOutfit(outfit, selection, hideEquipped);
        return new Content(player, player.getEntityWorld(), player.getSkin(), selection, yaw, asset,
                CosmeticPreviewResources.revision(), equipmentRevision, parts, player.getMainArm(), player.getPose(),
                player.getScale(), player.isSpectator(), player.isInvisible(), player.isInSneakingPose(),
                player.isGliding(), player.isSwimming(), player.getVehicle(), player.isUsingItem(), player.getActiveHand(),
                player.hurtTime > 0, player.isFrozen(), player.isUsingRiptide(), player.isOnFire(), player.getStuckArrowCount(),
                player.getStingerCount(), player.getShoulderParrotVariant(true), player.getShoulderParrotVariant(false),
                player.hasExtraEars(), cosmetics.isWingEquipped(), 1f, cosmetics.getPetFollowIntensity());
    }

    public Animation animation(ClientPlayerEntity player, PlayerEntityRenderState captured, String selection,
                               float pixelsPerUnit, long now, Object capeFrame) {
        boolean active = player.handSwinging || player.isUsingItem() || player.limbAnimator.isLimbMoving()
                || player.deathTime > 0 || player.isGliding() || player.isUsingRiptide() || player.isFrozen() || player.isOnFire()
                || player.getShoulderParrotVariant(true) != null || player.getShoulderParrotVariant(false) != null
                || captured != null && (captured.leftHandItemState.isAnimated() || captured.rightHandItemState.isAnimated()
                || captured.headItemRenderState.isAnimated() || captured.spyglassState.isAnimated());
        for (ItemStack stack : equipment) active |= stack.hasGlint();
        float age = player.age + 1.0F;
        CosmeticPreviewFrame.Motion motion = CosmeticPreviewFrame.motion(age, CosmeticsRenderer.previewSeconds(now),
                pixelsPerUnit, 1f, CosmeticsState.isWing(selection),
                CosmeticsState.isPet(selection), active ? now / (1_000_000_000L / 60L) : 0, capeFrame);
        return new Animation(motion, angle(player.bodyYaw, pixelsPerUnit), angle(player.headYaw, pixelsPerUnit),
                angle(player.getPitch(), pixelsPerUnit), player.getLeaningPitch(1.0F));
    }

    private static int angle(float degrees, float pixelsPerUnit) {
        return Math.round(degrees * (float) Math.PI / 180 * Math.max(1, pixelsPerUnit) * 8);
    }

    public record Content(Object player, Object world, Object skin, String selection, float yaw, Object asset,
                          long resources, long equipment, int parts, Object mainArm, Object pose, float scale,
                          boolean spectator, boolean invisible, boolean sneaking, boolean gliding, boolean swimming,
                          Object vehicle, boolean usingItem, Object activeHand, boolean hurt, boolean frozen,
                          boolean riptide, boolean onFire, int arrows, int stingers, Object leftParrot, Object rightParrot,
                          boolean extraEars, boolean hideElytra, float wingMotion, float petFollow) { }

    public record Animation(CosmeticPreviewFrame.Motion motion, int bodyYaw, int headYaw, int pitch, float leaning) { }
}
