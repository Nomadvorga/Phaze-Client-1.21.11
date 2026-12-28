package vorga.phazeclient.implement.features.modules.integration;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.Fluids;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import net.minecraft.world.RaycastContext;

import java.util.Objects;

/** Checks the helpers' collision queries without creating a client world or issuing GPU commands. */
public final class HelperProjectionChecks {
    private static int checks;

    public static void main(String[] args) {
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        groundQueries();
        snowballFlight();
        System.out.println("Helper projection checks passed: " + checks);
    }

    private static void groundQueries() {
        TestWorld ground = new TestWorld(63);
        Box feet = new Box(0.8, 64, 0.8, 1.4, 65.8, 1.4);
        check(!HolyWorldHelperRenderer.isAtLeastTwoBlocksAboveGround(ground, feet, 0), "touching solid ground");
        check(ground.reads == 1, "a single near surface rules out the above-ground shape");
        check(!HolyWorldHelperRenderer.isAtLeastTwoBlocksAboveGround(ground, feet, 0) && ground.reads == 1,
                "unchanged footprint is cached within the tick");
        ground.floor = 61;
        check(HolyWorldHelperRenderer.isAtLeastTwoBlocksAboveGround(ground, feet, 1), "exactly two blocks of air");
        ground.extra = new BlockPos(2, 62, 1);
        check(!HolyWorldHelperRenderer.isAtLeastTwoBlocksAboveGround(ground, feet.offset(1, 0, 0), 1),
                "moving to another column invalidates a cached clear footprint");
        check(HolyWorldHelperRenderer.isAtLeastTwoBlocksAboveGround(new TestWorld(-65), feet.offset(1, 0, 0), 1),
                "a different world at the same tick and coordinates cannot reuse the old surface");
    }

    private static void snowballFlight() {
        for (int floor : new int[]{63, -64, -65}) {
            TestWorld world = new TestWorld(floor);
            for (double origin : new double[]{0.375, -29_999_890.5, 29_999_890.25}) {
                Vec3d eye = new Vec3d(origin, 65.62, -origin);
                for (int pitch = -5; pitch <= 5; pitch++) {
                    Vec3d look = new Vec3d(0.5, pitch * 0.3, -0.875).normalize();
                    world.segments = 0;
                    Vec3d expected = previousFlight(world, eye, look);
                    int steps = world.segments;
                    world.segments = 0;
                    Vec3d actual = FTHelperRenderer.resolveSnezhokHit(world, ShapeContext.absent(), eye, look);
                    check(Objects.equals(expected, actual), "unchanged hit point or miss");
                    check(world.segments == steps, "unchanged distance, bottom and first-collision cutoffs");
                }
            }
        }
    }

    private static Vec3d previousFlight(BlockView world, Vec3d eye, Vec3d look) {
        Vec3d motion = look.multiply(1.5), pos = eye;
        for (int i = 0; i < 200; i++) {
            Vec3d next = pos.add(motion);
            HitResult hit = world.raycast(new RaycastContext(pos, next, RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE, ShapeContext.absent()));
            if (hit.getType() != HitResult.Type.MISS) return hit.getPos();
            motion = motion.multiply(0.99).add(0.0, -0.03, 0.0);
            pos = next;
            if (next.y < -64 || next.distanceTo(eye) > 100) break;
        }
        return null;
    }

    private static final class TestWorld implements BlockView {
        int floor, reads, segments;
        BlockPos extra;

        TestWorld(int floor) { this.floor = floor; }

        @Override public BlockHitResult raycast(RaycastContext context) {
            segments++;
            return BlockView.super.raycast(context);
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            reads++;
            return (pos.getY() == floor || pos.equals(extra) ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public FluidState getFluidState(BlockPos pos) { return Fluids.EMPTY.getDefaultState(); }
        @Override public int getBottomY() { return -64; }
        @Override public int getHeight() { return 384; }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
