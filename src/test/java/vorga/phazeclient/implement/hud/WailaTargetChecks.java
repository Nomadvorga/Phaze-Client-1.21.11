package vorga.phazeclient.implement.hud;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import vorga.phazeclient.implement.features.modules.hud.WailaHud;

public final class WailaTargetChecks {
    public static void main(String[] args) {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        WailaHud module = WailaHud.getInstance();
        module.infoItems.selected("Show Icon", "Show Coordinates", "Always Show");
        var cache = new WailaTargetCache();
        var hit = new BlockHitResult(Vec3d.ZERO, Direction.UP, new BlockPos(1, 2, 3), false);
        var stone = Blocks.STONE.getDefaultState();
        var wood = Blocks.OAK_LOG.getDefaultState();
        var first = cache.sample(module, hit, stone, null, null, false, 0);
        check(first.icon().isOf(Items.STONE) && first.text().endsWith("(1, 2, 3)"), "first block details");
        check(first == cache.sample(module, hit, stone, null, null, false, 9_000_000), "stable hit reuses both values");
        cache.clear();
        cache.clear();
        check(first != cache.sample(module, hit, stone, null, null, false, 9_000_001),
                "disconnect discards the text and icon before the sampling deadline");
        var changed = cache.sample(module, hit, wood, null, null, false, 10_000_000);
        check(changed.icon().isOf(Items.OAK_LOG) && changed.text().startsWith(Blocks.OAK_LOG.getName().getString()),
                "same coordinates but new block before 50 ms");
        var other = new BlockHitResult(Vec3d.ZERO, Direction.UP, new BlockPos(4, 5, 6), false);
        check(cache.sample(module, other, wood, null, null, false, 11_000_000).text().endsWith("(4, 5, 6)"),
                "adjacent identical block changed coordinates");
        var hidden = cache.sample(module, other, wood, null, null, true, 12_000_000);
        check(!hidden.text().contains("(4, 5, 6)"), "streamer mode takes effect immediately");
        check(hidden != cache.sample(module, other, wood, null, null, true, 62_000_000), "dynamic fields expire");
        var miss = BlockHitResult.createMissed(Vec3d.ZERO, Direction.UP, BlockPos.ORIGIN);
        var empty = cache.sample(module, miss, null, null, null, true, 63_000_000);
        check(empty.text().equals("No target") && empty.icon().isOf(Items.BARRIER), "miss uses a matching text and icon");
        module.infoItems.selected();
        var disabled = cache.sample(module, miss, null, null, null, true, 64_000_000);
        check(disabled.text().isEmpty() && disabled.icon() == null, "settings invalidate both values");
        frameIconIsDetached(module, cache);
    }

    private static void frameIconIsDetached(WailaHud module, WailaTargetCache cache) {
        module.infoItems.selected("Show Icon", "Show Entities");
        var frame = new ItemFrameEntity(EntityType.ITEM_FRAME, null) {
            @Override public boolean isInvisibleTo(PlayerEntity player) { return false; }
        };
        frame.setSilent(true);
        frame.setHeldItemStack(new ItemStack(Items.STONE), false);
        ItemStack held = frame.getHeldItemStack();
        var hit = new EntityHitResult(frame);
        var snapshot = cache.sample(module, hit, null, null, null, false, 65_000_000);
        check(held.getHolder() == frame, "live stack still belongs to the frame");
        check(snapshot.icon().isOf(Items.STONE) && snapshot.icon().getHolder() == null,
                "snapshot must not retain the frame through the stack holder");
        held.setCount(0);
        check(cache.sample(module, hit, null, null, null, false, 66_000_000).icon().getCount() == 1,
                "live stack mutation cannot change a cached icon");
    }

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
