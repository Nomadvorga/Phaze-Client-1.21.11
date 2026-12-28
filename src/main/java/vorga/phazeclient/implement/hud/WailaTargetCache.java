package vorga.phazeclient.implement.hud;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import vorga.phazeclient.implement.features.modules.hud.WailaHud;
import vorga.phazeclient.implement.features.modules.chat.StreamerMode;

import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.Objects;

/** Text and icon always belong to the same hit. Only dynamic details can wait until the next tick. */
final class WailaTargetCache {
    record Snapshot(String text, ItemStack icon) { }
    private static final Snapshot EMPTY = new Snapshot("", null);
    private static final long REFRESH_NS = 50_000_000L;
    private WeakReference<ClientWorld> lastWorld;
    private BlockPos lastPos;
    private BlockState lastState;
    private int lastEntityId;
    private HitResult.Type lastType;
    private boolean lastHideCoordinates, lastShowIcon, lastAlwaysShow;
    private long sampledAt;
    private Snapshot snapshot;

    void clear() {
        lastWorld = null;
        lastPos = null;
        lastState = null;
        snapshot = null;
    }

    Snapshot read(MinecraftClient client, WailaHud module) {
        if (client.player == null || client.world == null) return EMPTY;
        HitResult hit = client.crosshairTarget;
        BlockState state = hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                ? client.world.getBlockState(block.getBlockPos()) : null;
        return sample(module, hit, state, client.world, client.player,
                StreamerMode.getInstance().isHideCoordinatesEnabled(), System.nanoTime());
    }

    Snapshot sample(WailaHud module, HitResult hit, BlockState state, ClientWorld world, PlayerEntity player,
                    boolean hideCoordinates, long now) {
        HitResult.Type type = hit == null ? HitResult.Type.MISS : hit.getType();
        BlockPos position = state == null ? null : ((BlockHitResult) hit).getBlockPos();
        Entity entity = hit instanceof EntityHitResult target && module.showEntities.isValue()
                && !target.getEntity().isInvisibleTo(player) ? target.getEntity() : null;
        int entityId = entity == null ? -1 : entity.getId();
        boolean showIcon = module.showIcon.isValue(), alwaysShow = module.alwaysShow.isValue();
        hideCoordinates |= !module.showCoordinates.isValue();
        boolean sameWorld = lastWorld != null && lastWorld.get() == world;
        if (sameWorld && type == lastType && state == lastState && Objects.equals(position, lastPos)
                && entityId == lastEntityId && hideCoordinates == lastHideCoordinates
                && showIcon == lastShowIcon && alwaysShow == lastAlwaysShow && now - sampledAt < REFRESH_NS) {
            return snapshot;
        }

        StringBuilder result = new StringBuilder();
        ItemStack icon = null;
        if (state != null) {
            if (showIcon && state.getBlock().asItem() != Items.AIR) icon = new ItemStack(state.getBlock());
            result.append(state.getBlock().getName().getString());
            if (module.showCoordinates.isValue() && !hideCoordinates) {
                result.append("\n(").append(position.getX()).append(", ").append(position.getY()).append(", ").append(position.getZ()).append(')');
            }
            if (module.showCorrectTool.isValue()) result.append("\nCorrect Tool: ").append(resolveCorrectTool(state));
            if (module.showBreakTime.isValue()) {
                float hardness = state.getHardness(world, position), speed = player.getBlockBreakingSpeed(state);
                if (hardness < 0) result.append("\nBreak Time: Never");
                else if (player.isCreative() || hardness == 0) result.append("\nBreak Time: Instant");
                else if (speed <= 0) result.append("\nBreak Time: Never");
                else {
                    float time = hardness / speed * (player.canHarvest(state) ? 30 : 100) / 20;
                    result.append(time < 0.05F ? "\nBreak Time: Instant" : String.format(Locale.US, "\nBreak Time: %.2fs", time));
                }
            }
            if (module.showLightLevel.isValue()) {
                BlockPos above = position.up();
                result.append("\nLight: ").append(Math.max(world.getLightLevel(net.minecraft.world.LightType.SKY, above),
                        world.getLightLevel(net.minecraft.world.LightType.BLOCK, above)));
            }
        } else if (entity != null) {
            result.append(entity.getName().getString()).append("\nType: ").append(entity.getType().getName().getString());
            if (entity instanceof PlayerEntity targetPlayer) module.appendCosmetics(result, targetPlayer);
            if (showIcon) icon = entityIcon(entity);
        } else if (showIcon && type == HitResult.Type.MISS) {
            icon = new ItemStack(Items.BARRIER);
        }

        if (!sameWorld) lastWorld = new WeakReference<>(world);
        lastType = type;
        lastState = state;
        lastPos = position == null ? null : position.toImmutable();
        lastEntityId = entityId;
        lastHideCoordinates = hideCoordinates;
        lastShowIcon = showIcon;
        lastAlwaysShow = alwaysShow;
        sampledAt = now;
        snapshot = new Snapshot(result.isEmpty() && alwaysShow ? "No target" : result.toString(), icon);
        return snapshot;
    }

    private static ItemStack entityIcon(Entity entity) {
        if (entity instanceof ItemFrameEntity frame) {
            // The live stack holds its frame, which would keep the world alive through this cache.
            ItemStack held = frame.getHeldItemStack();
            if (!held.isEmpty()) return held.copy();
        }
        Identifier typeId = Registries.ENTITY_TYPE.getId(entity.getType());
        Item egg = Registries.ITEM.get(Identifier.of(typeId.getNamespace(), typeId.getPath() + "_spawn_egg"));
        return new ItemStack(egg != null && egg != Items.AIR ? egg : Items.BARRIER);
    }

    private static String resolveCorrectTool(BlockState state) {
        String tier = state.isIn(BlockTags.NEEDS_DIAMOND_TOOL) ? "Diamond " : state.isIn(BlockTags.NEEDS_IRON_TOOL) ? "Iron "
                : state.isIn(BlockTags.NEEDS_STONE_TOOL) ? "Stone " : "";
        if (state.isIn(BlockTags.PICKAXE_MINEABLE)) return tier + "Pickaxe";
        if (state.isIn(BlockTags.AXE_MINEABLE)) return tier + "Axe";
        if (state.isIn(BlockTags.SHOVEL_MINEABLE)) return tier + "Shovel";
        if (state.isIn(BlockTags.HOE_MINEABLE)) return tier + "Hoe";
        if (state.isIn(BlockTags.SWORD_EFFICIENT)) return "Sword";
        return "Hand";
    }
}
