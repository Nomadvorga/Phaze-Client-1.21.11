package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.SpectralArrowEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import vorga.phazeclient.mixins.PvpArrowAccessor;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

/** Track outcomes for the local player's shots without scanning the world's entities. */
public final class PvpProjectileHud extends PvpStatsHud {
    private static final PvpProjectileHud INSTANCE = new PvpProjectileHud();
    private static final int HITS = 0, HOOKS = 1, THROWS = 2, PEARLS = 3, SHOTS = 4, CASTS = 5;
    private final Set<Integer> airborne = new HashSet<>();
    private WeakReference<ClientPlayerEntity> owner = new WeakReference<>(null);
    private int cast = -1;

    public static PvpProjectileHud getInstance() { return INSTANCE; }

    private PvpProjectileHud() {
        super("pvp_projectile_hud", "PvP Projectiles", "Projectiles", -1, "Bow Accuracy", "Rod Accuracy", "Eggs / Snowballs", "Pearls Used");
    }

    @Override public String getIcon() { return "pvp_projectile_hud.png"; }
    @Override public String getDescription() { return "Shows arrow hits, successful hooks and how many eggs, snowballs and pearls you threw"; }

    @Override protected String formatStat(int index, double[] values) {
        return switch (index) {
            case HITS -> percent(values[HITS], values[SHOTS]);
            case HOOKS -> percent(values[HOOKS], values[CASTS]);
            default -> Long.toString((long) values[index]);
        };
    }

    @Override public void deactivate() {
        owner.clear();
        clearPending();
        super.deactivate();
    }

    private void clearPending() {
        airborne.clear();
        cast = -1;
    }

    private boolean active(MinecraftClient client) {
        if (!owner.refersTo(client.player)) {
            clearPending();
            owner = new WeakReference<>(client.player);
        }
        return client.world != null && client.player != null;
    }

    public void onItemUsed(ItemStack original) {
        if (!isEnabled() || original.isEmpty()) return;
        if (original.isOf(Items.ENDER_PEARL)) record(PEARLS, 1);
        else if (original.isOf(Items.EGG) || original.isOf(Items.BROWN_EGG)
                || original.isOf(Items.BLUE_EGG) || original.isOf(Items.SNOWBALL)) record(THROWS, 1);
    }

    public void onSpawn(MinecraftClient client, int id) {
        if (!isEnabled() || !active(client)) return;
        airborne.remove(id);
        if (cast == id) cast = -1;
        Entity entity = client.world.getEntityById(id);
        if (entity instanceof FishingBobberEntity hook && hook.getPlayerOwner() == client.player) {
            cast = id;
            record(CASTS, 1);
        } else if (entity instanceof PersistentProjectileEntity arrow
                && (arrow instanceof ArrowEntity || arrow instanceof SpectralArrowEntity)
                && arrow.getOwner() == client.player && arrow.squaredDistanceTo(client.player) <= 25) {
            airborne.add(id);
        }
    }

    public void onDamage(MinecraftClient client, int directId, int attackerId) {
        if (!isEnabled() || !active(client) || attackerId != client.player.getId()) return;
        // Count a piercing arrow only once, even when several targets take damage.
        if (airborne.remove(directId)) {
            record(SHOTS, 1);
            record(HITS, 1);
        }
    }

    @Override protected void sampleTick(MinecraftClient client) {
        if (!active(client)) return;
        if (cast != -1) {
            FishingBobberEntity hook = client.player.fishHook;
            if (hook == null || hook.getId() != cast) cast = -1;
            else if (hook.getHookedEntity() != null) {
                record(HOOKS, 1);
                cast = -1;
            }
        }
        if (airborne.isEmpty()) return;
        var shots = airborne.iterator();
        while (shots.hasNext()) {
            Entity arrow = client.world.getEntityById(shots.next());
            // A projectile unloaded before impact has no confirmed outcome.
            if (!(arrow instanceof PvpArrowAccessor state) || arrow.isRemoved()) shots.remove();
            else if (state.phaze$embedded()) {
                shots.remove();
                record(SHOTS, 1);
            }
        }
    }
}
