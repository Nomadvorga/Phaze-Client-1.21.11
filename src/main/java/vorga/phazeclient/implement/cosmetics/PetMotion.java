package vorga.phazeclient.implement.cosmetics;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Per-player follow interpolation, locomotion blend and one ground probe per tick. */
final class PetMotion {
    static final float PET_SIDE = .85F, PET_BEHIND = .45F;
    private static final double PET_RADIUS = Math.hypot(PET_SIDE, PET_BEHIND);
    Vec3d position;
    private Vec3d lastCenter;
    private CosmeticsState.CosmeticEntry active;
    float yaw, walkWeight;
    private int groundTick;
    private double groundY;
    private long lastFrame;

    void reset() {
        position = null;
        lastCenter = null;
        active = null;
        walkWeight = 0;
    }

    void update(PlayerEntity owner, CosmeticsState.CosmeticEntry pet, float tickDelta, double dt, long worldFrame) {
        yaw = net.minecraft.util.math.MathHelper.lerpAngleDegrees(tickDelta, owner.lastBodyYaw, owner.bodyYaw);
        double radians = Math.toRadians(yaw);
        float hover = hoverHeight(pet);
        Vec3d center = owner.getLerpedPos(tickDelta);
        Vec3d target = center.add(Math.cos(radians) * PET_SIDE + Math.sin(radians) * PET_BEHIND, .03 + hover,
                Math.sin(radians) * PET_SIDE - Math.cos(radians) * PET_BEHIND);
        boolean snap = active != pet || lastFrame + 1 < worldFrame || lastCenter == null || lastCenter.squaredDistanceTo(center) > 64;
        active = pet;
        lastFrame = worldFrame;
        if (!snap && dt <= 0) return;
        double ease = snap ? 1 : 1 - Math.exp(-dt * (3 + CosmeticsState.getInstance().getPetFollowIntensity() * 9));
        Vec3d next = snap ? target : follow(center, target, ease, dt);
        lastCenter = center;
        if (hover == 0 && owner.isOnGround()) {
            if (snap || groundTick != owner.age) {
                Vec3d probe = new Vec3d(next.x, target.y, next.z);
                var ground = owner.getEntityWorld().raycast(new net.minecraft.world.RaycastContext(probe.add(0, 1, 0), probe.add(0, -2, 0),
                        net.minecraft.world.RaycastContext.ShapeType.COLLIDER, net.minecraft.world.RaycastContext.FluidHandling.NONE, owner));
                groundY = ground.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK ? ground.getPos().y + .025 : Double.NaN;
                groundTick = owner.age;
            }
            if (Double.isFinite(groundY)) next = new Vec3d(next.x, snap ? groundY : position.y + (groundY - position.y) * ease, next.z);
        } else groundTick = -1;
        if (snap) {
            position = next;
            walkWeight = 0;
            return;
        }
        var previous = position;
        position = next;
        var motion = position.subtract(previous);
        double speed = motion.horizontalLength() / dt;
        walkWeight += (float) ((Math.clamp((speed - .11) / 1.6, 0, 1) - walkWeight) * (1 - Math.exp(-dt * 13)));
        if (walkWeight < .001F) walkWeight = 0;
    }

    private Vec3d follow(Vec3d center, Vec3d target, double ease, double dt) {
        double x = position.x - lastCenter.x, z = position.z - lastCenter.z;
        double tx = target.x - center.x, tz = target.z - center.z;
        double dot = x * tx + z * tz;
        double angle = Math.atan2(x * tz - z * tx, dot);
        double limit = Math.PI * dt / .36;
        double step = Math.clamp(angle * ease, -limit, limit);
        double desiredRadius = PET_RADIUS + (1.05 - PET_RADIUS) * Math.min(1, Math.abs(angle));
        double radius = Math.hypot(x, z) * (1 - ease) + desiredRadius * ease;
        double bearing = Math.atan2(tz, tx) - angle + step;
        double y = position.y + (center.y - lastCenter.y);
        return new Vec3d(center.x + Math.cos(bearing) * radius, y + (target.y - y) * ease, center.z + Math.sin(bearing) * radius);
    }

    static float hoverHeight(CosmeticsState.CosmeticEntry entry) {
        return switch (entry.name()) {
            case "glass_snowglobe_pet" -> .65F;
            case "hot_cocoa_mug_charm", "coconut_drink_charm" -> .75F;
            case "tropical_toucan_bird_pet" -> 1.15F;
            case "tiny_fluffy_cloud_dragon_pet" -> .95F;
            case "blooming_cactus_pot_pet" -> .40F;
            case "pumpkin_spice_cup_pet" -> .60F;
            case "sheet_ghost_with_lantern_pet" -> .55F;
            default -> 0;
        };
    }
}
