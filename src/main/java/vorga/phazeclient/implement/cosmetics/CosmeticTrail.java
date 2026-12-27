package vorga.phazeclient.implement.cosmetics;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/** One player's trail. Stamps live in world time and are submitted back-to-front across all owners. */
final class CosmeticTrail {
    static final float TRAIL_BEHIND = .18F;

    enum TrailMotion {
        BUBBLE(.70F, 1.05, .28, .10, .21, .88),
        RIBBON(.85F, .56, .21, .048, 0, 0),
        RISE(.84F, .96, .39, .14, .13, .62),
        FALL(.84F, .82, .37, .12, .12, -.43),
        FLASH(.86F, .42, .28, .07, .04, .05),
        STEP(.90F, 1.15, .48, .13, 0, 0);

        final float scale;
        final double lifetime, spacing, interval, spread, lift;

        TrailMotion(float scale, double lifetime, double spacing, double interval, double spread, double lift) {
            this.scale = scale;
            this.lifetime = lifetime;
            this.spacing = spacing;
            this.interval = interval;
            this.spread = spread;
            this.lift = lift;
        }

        float height() { return this == STEP ? .015F : .68F; }

        static TrailMotion of(CosmeticsState.CosmeticEntry entry) {
            return switch (entry.name()) {
                case "iridescent_soap_bubbles_trail" -> BUBBLE;
                case "easter_eggs_and_confetti_trail", "rose_petals_and_pink_ribbon_trail", "rainbow_prism_ribbon_trail" -> RIBBON;
                case "digital_matrix_code_trail", "clover_and_gold_coin_trail", "red_firecrackers_and_sparks_trail" -> FALL;
                case "electric_cyan_lightning_trail", "pixel_glitch_squares_trail" -> FLASH;
                case "glowing_arcane_runes_trail" -> STEP;
                default -> RISE;
            };
        }
    }

    static final class TrailStamp {
        final Vec3d position;
        final float yaw;
        final double born;
        final int variant;
        double dy, depth;
        float fade, scale;
        CosmeticsState.CosmeticEntry entry;
        BlockbenchWingModel model;

        TrailStamp(Vec3d position, float yaw, double born, int variant) {
            this.position = position;
            this.yaw = yaw;
            this.born = born;
            this.variant = variant;
        }
    }

    private CosmeticsState.CosmeticEntry active;
    private Vec3d lastPosition;
    private boolean leftStep;
    private final java.util.ArrayDeque<TrailStamp> stamps = new java.util.ArrayDeque<>();

    void reset() {
        active = null;
        lastPosition = null;
        stamps.clear();
        leftStep = false;
    }

    CosmeticsState.CosmeticEntry visibleEntry() {
        return stamps.isEmpty() ? null : active;
    }

    void update(PlayerEntity player, CosmeticsState.CosmeticEntry trail, float tickDelta, double time,
                boolean paused, boolean local, double cameraX, double cameraY, double cameraZ) {
        if (active != trail) {
            reset();
            active = trail;
        }
        if (trail == null) return;
        var pos = player.getLerpedPos(tickDelta);
        float yaw = player.getYaw(tickDelta);
        TrailMotion motion = TrailMotion.of(trail);
        boolean footsteps = motion == TrailMotion.STEP;
        if (lastPosition == null || lastPosition.squaredDistanceTo(pos) > 64) {
            stamps.clear(); lastPosition = pos;
        }
        double interval = motion.interval;
        if (motion.spread > 0 && !footsteps && !local) {
            double distance = pos.squaredDistanceTo(cameraX, cameraY, cameraZ);
            if (distance > 24 * 24) interval *= 3;
            else if (distance > 14 * 14) interval *= 2;
        }
        if (!paused && (!footsteps || player.isOnGround())
                && lastPosition.squaredDistanceTo(pos) >= motion.spacing * motion.spacing
                && (stamps.isEmpty() || time - stamps.getLast().born >= interval)) {
            double dx = pos.x - lastPosition.x, dz = pos.z - lastPosition.z;
            if (dx * dx + dz * dz > .0025) yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            double heading = Math.toRadians(yaw);
            var random = java.util.concurrent.ThreadLocalRandom.current();
            double side = motion.spread == 0 ? 0 : random.nextDouble(-motion.spread, motion.spread);
            double height = motion.height();
            if (footsteps) {
                leftStep = !leftStep;
                side = leftStep ? -.12 : .12;
            } else {
                if (player.isInSneakingPose()) height -= .1;
                if (motion.spread > 0) height += random.nextDouble(-.07, .07);
            }
            double sin = Math.sin(heading), cos = Math.cos(heading);
            stamps.addLast(new TrailStamp(pos.add(sin * TRAIL_BEHIND + cos * side, height,
                    -cos * TRAIL_BEHIND + sin * side), yaw, time, random.nextInt()));
            lastPosition = pos;
        }
        while (!stamps.isEmpty() && stamps.getFirst().born <= time - motion.lifetime) stamps.removeFirst();
    }

    void collect(BlockbenchWingModel cosmetic, double time, Vec3d cameraPosition, List<TrailStamp> visible) {
        var trail = active;
        TrailMotion motion = TrailMotion.of(trail);
        for (TrailStamp stamp : stamps) {
            float age = (float) ((time - stamp.born) / motion.lifetime);
            float fade = 1 - age * age * (3 - 2 * age);
            double dy = motion.lift * (motion == TrailMotion.FALL ? age * age : age);
            float scale = motion.scale * (motion.spread == 0 ? 1 : .62F + .38F * fade);
            if (!CosmeticsRenderer.visibleWorld(stamp.position.x, stamp.position.y + dy, stamp.position.z,
                    cosmetic.cullingRadius(scale))) continue;
            stamp.depth = cameraPosition.squaredDistanceTo(stamp.position.x, stamp.position.y + dy, stamp.position.z);
            stamp.scale = scale;
            stamp.fade = fade;
            stamp.dy = dy;
            stamp.entry = trail;
            stamp.model = cosmetic;
            visible.add(stamp);
        }
    }
}
