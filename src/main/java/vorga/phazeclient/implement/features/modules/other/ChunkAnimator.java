package vorga.phazeclient.implement.features.modules.other;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.base.util.animation.Interpolation;
import vorga.phazeclient.base.util.animation.Interpolations;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ChunkAnimator extends Module {
    private static final ChunkAnimator INSTANCE = new ChunkAnimator();

    private static final int MAX_TRACKED = 100_000;

    private final Map<Long, Long> firstSeenMs = new ConcurrentHashMap<>();

    private final Set<Long> pendingAnimationKeys = ConcurrentHashMap.newKeySet();

    private volatile long lastAnimRegisterMs = 0L;

    public boolean hasActiveAnimations() {
        if (!isEnabled()) {
            return false;
        }
        long last = lastAnimRegisterMs;
        if (last == 0L) {
            return false;
        }
        return System.currentTimeMillis() - last <= (long) duration.getInt();
    }

    public boolean shouldEvaluateSodiumFallback() {
        return isEnabled() && (hasActiveAnimations() || !pendingAnimationKeys.isEmpty());
    }

    public boolean consumeSodiumFallbackRequest() {
        if (pendingAnimationKeys.isEmpty()) {
            return false;
        }
        pendingAnimationKeys.clear();
        return true;
    }

    public boolean isColumnAnimating(BlockPos position) {
        if (!isEnabled() || position == null) {
            return false;
        }
        long key = ChunkPos.toLong(position.getX() >> 4, position.getZ() >> 4);
        if (pendingAnimationKeys.contains(key)) {
            return true;
        }
        Long startedAt = firstSeenMs.get(key);
        if (startedAt != null
                && System.currentTimeMillis() - startedAt < Math.max(1L, (long) duration.getInt())) {
            return true;
        }

        int chunkX = position.getX() >> 4;
        int sectionY = position.getY() >> 4;
        int chunkZ = position.getZ() >> 4;
        long regionKey = ChunkSectionPos.asLong(
                Math.floorDiv(chunkX, 8) * 8,
                Math.floorDiv(sectionY, 4) * 4,
                Math.floorDiv(chunkZ, 8) * 8
        );
        Long regionStartedAt = regionFirstSeenMs.get(regionKey);
        if (regionStartedAt != null
                && System.currentTimeMillis() - regionStartedAt < Math.max(1L, (long) duration.getInt())) {
            return true;
        }

        return hasActiveAnimations();
    }

    private final Map<Long, Long> regionFirstSeenMs = new ConcurrentHashMap<>();

    public final SectionSetting generalSection = new SectionSetting("General");
    public final ValueSetting duration = new ValueSetting(
            "Duration",
            "Animation length in milliseconds. Lower = snappier."
    ).range(100, 5000).step(50).setValue(600);
    public final SelectSetting animationType = new SelectSetting(
            "Animation Type",
            "How chunks enter view. Top/Bottom/Side slide chunks in from a direction. Scale grows each section out from its centre."
    ).value("Top", "Bottom", "Side", "Scale").selected("Bottom");
    public final ValueSetting distance = new ValueSetting(
            "Distance",
            "How many blocks chunks travel before reaching their final position."
    ).range(8, 256).step(1).setValue(64)
            .visible(() -> !animationType.isSelected("Scale"));
    public final SelectSetting directionSide = new SelectSetting(
            "Side",
            "Cardinal direction chunks slide in from when Animation Type is Side."
    ).value("North", "South", "East", "West").selected("South")
            .visible(() -> animationType.isSelected("Side"));
    public final SelectSetting easing = new SelectSetting(
            "Easing",
            "Easing curve for the slide. Decelerate gives a soft landing; Bounce / Elastic add an overshoot."
    ).value(Interpolations.getAllNames()).selected("Decelerate")
            .visible(() -> !animationType.isSelected("Scale"));

    private ChunkAnimator() {
        super("chunk_animator", "World Animator", ModuleCategory.OTHER);
        animationType.onChange(value -> {
            if ("Fade".equalsIgnoreCase(value)) {
                animationType.setSelected("Bottom");
            }
        });
        duration.setFullWidth(true);
        distance.setFullWidth(true);
        animationType.setFullWidth(true);
        directionSide.setFullWidth(true);
        easing.setFullWidth(true);
        setup(generalSection, duration, distance, animationType, directionSide, easing);

        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!isEnabled()) {
                return;
            }
            long key = ChunkPos.toLong(chunk.getPos().x, chunk.getPos().z);
            firstSeenMs.remove(key);
            pendingAnimationKeys.add(key);
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> {
            long key = ChunkPos.toLong(chunk.getPos().x, chunk.getPos().z);
            firstSeenMs.remove(key);
            pendingAnimationKeys.remove(key);
        });
    }

    public static ChunkAnimator getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Animates loaded chunks sliding into place or growing out from their centres";
    }

    public void writeAnimationDirection(float[] out) {
        if (out == null || out.length < 3) return;
        if (animationType.isSelected("Scale")) {
            out[0] = 0.0F; out[1] = 0.0F; out[2] = 0.0F;
            return;
        }
        if (animationType.isSelected("Top")) {
            out[0] = 0.0F; out[1] = 1.0F; out[2] = 0.0F;
            return;
        }
        if (animationType.isSelected("Side")) {
            String side = directionSide.getSelected();
            if ("North".equalsIgnoreCase(side)) {
                out[0] = 0.0F; out[1] = 0.0F; out[2] = -1.0F;
                return;
            }
            if ("South".equalsIgnoreCase(side)) {
                out[0] = 0.0F; out[1] = 0.0F; out[2] = 1.0F;
                return;
            }
            if ("East".equalsIgnoreCase(side)) {
                out[0] = 1.0F; out[1] = 0.0F; out[2] = 0.0F;
                return;
            }
            if ("West".equalsIgnoreCase(side)) {
                out[0] = -1.0F; out[1] = 0.0F; out[2] = 0.0F;
                return;
            }
        }
        out[0] = 0.0F; out[1] = -1.0F; out[2] = 0.0F;
    }

    public void writeAnimationDirectionPerSection(float[] out) {
        writeAnimationDirection(out);
    }

    @Override
    public String getIcon() {
        return "chunk_animator.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    public float getYOffset(BlockPos origin) {
        if (!isEnabled() || origin == null) {
            return 0.0F;
        }
        if (animationType.isSelected("Scale")) {
            return 0.0F;
        }

        long key = ChunkPos.toLong(origin.getX() >> 4, origin.getZ() >> 4);
        long now = System.currentTimeMillis();
        long total = Math.max(1L, (long) duration.getInt());
        int dist = distance.getInt();

        Long start = startColumnOnFirstDraw(key, now);
        if (start == null) {
            return 0.0F;
        }
        if (firstSeenMs.size() >= MAX_TRACKED) {
            evictExpired(now, total);
        }

        long elapsed = now - start;
        if (elapsed >= total) {
            return 0.0F;
        }

        return offsetMagnitude(dist, elapsed, total, Interpolations.getByName(easing.getSelected()));
    }

    static float offsetMagnitude(int distance, long elapsedMs, long durationMs, Interpolation curve) {
        long total = Math.max(1L, durationMs);
        if (elapsedMs >= total) return 0.0F;
        if (elapsedMs <= 0L) return (float) distance;
        double progress = (double) elapsedMs / (double) total;
        return (float) Math.max(0.0, distance * (1.0 - curve.interpolate(progress)));
    }

    private void evictExpired(long now, long total) {
        evictExpiredFrom(firstSeenMs, now, total);
    }

    public boolean writeRegionSectionYOffsets(
            int regionOriginBlockX, int regionOriginBlockY, int regionOriginBlockZ,
            int[] drawableSlots, int drawableCount,
            float[] outOffsets) {
        java.util.Arrays.fill(outOffsets, 0, 256, 0.0F);
        if (!isEnabled() || drawableSlots == null || drawableCount <= 0) {
            return false;
        }
        if (animationType.isSelected("Scale")) {
            return false;
        }

        int regionChunkX = regionOriginBlockX >> 4;
        int regionChunkZ = regionOriginBlockZ >> 4;

        long now = System.currentTimeMillis();
        long total = Math.max(1L, (long) duration.getInt());
        int dist = distance.getInt();
        Interpolation curve = Interpolations.getByName(easing.getSelected());

        if (firstSeenMs.size() >= MAX_TRACKED) {
            evictExpired(now, total);
        }

        boolean hasNonZero = false;
        for (int i = 0; i < drawableCount; i++) {
            int slot = drawableSlots[i] & 0xFF;
            int relX = (slot >> 5) & 7;
            int relZ = (slot >> 2) & 7;

            int sx = regionChunkX + relX;
            int sz = regionChunkZ + relZ;
            long key = ChunkPos.toLong(sx, sz);

            Long start = startColumnOnFirstDraw(key, now);
            float offset;
            if (start == null) {
                continue;
            }
            long elapsed = now - start;
            if (elapsed >= total) {
                continue;
            }
            offset = offsetMagnitude(dist, elapsed, total, curve);
            if (offset == 0.0F) {
                continue;
            }

            outOffsets[slot] = offset;
            hasNonZero = true;
        }
        return hasNonZero;
    }

    private Long startColumnOnFirstDraw(long key, long now) {
        Long startedAt = firstSeenMs.get(key);
        if (startedAt != null || !pendingAnimationKeys.remove(key)) return startedAt;
        Long existing = firstSeenMs.putIfAbsent(key, now);
        if (existing == null) {
            lastAnimRegisterMs = now;
            return now;
        }
        return existing;
    }

    public boolean isScaleMode() {
        return animationType.isSelected("Scale");
    }

    public int getAnimationModeIndex() {
        if (!isEnabled()) {
            return 0;
        }
        if (isScaleMode()) {
            return 2;
        }
        return 1;
    }

    public boolean writeRegionSectionScaleValues(
            int regionOriginBlockX, int regionOriginBlockY, int regionOriginBlockZ,
            int[] drawableSlots, int drawableCount,
            float[] outScale) {
        java.util.Arrays.fill(outScale, 0, 256, 1.0F);
        return writeRegionSectionProgressInternal(
                regionOriginBlockX, regionOriginBlockZ,
                drawableSlots, drawableCount,
                outScale,
                isScaleMode());
    }

    private boolean writeRegionSectionProgressInternal(
            int regionOriginBlockX, int regionOriginBlockZ,
            int[] drawableSlots, int drawableCount,
            float[] out,
            boolean active) {
        if (!isEnabled() || !active || drawableSlots == null || drawableCount <= 0) {
            return false;
        }

        int regionChunkX = regionOriginBlockX >> 4;
        int regionChunkZ = regionOriginBlockZ >> 4;

        long now = System.currentTimeMillis();
        long total = Math.max(1L, (long) duration.getInt());

        if (firstSeenMs.size() >= MAX_TRACKED) {
            evictExpired(now, total);
        }

        boolean hasNonOne = false;
        for (int i = 0; i < drawableCount; i++) {
            int slot = drawableSlots[i] & 0xFF;
            int relX = (slot >> 5) & 7;
            int relZ = (slot >> 2) & 7;
            int sx = regionChunkX + relX;
            int sz = regionChunkZ + relZ;
            long key = ChunkPos.toLong(sx, sz);

            Long start = startColumnOnFirstDraw(key, now);
            if (start == null) {
                continue;
            }
            long elapsed = now - start;
            if (elapsed >= total) {
                continue;
            }
            float progress = (float) elapsed / (float) total;
            out[slot] = progress;
            hasNonOne = true;
        }
        return hasNonOne;
    }

    public float getRegionMagnitude(int regionOriginBlockX, int regionOriginBlockY, int regionOriginBlockZ,
                                    int[] drawableSlots, int drawableCount) {
        if (!isEnabled() || drawableSlots == null || drawableCount <= 0) {
            return 0.0F;
        }

        int regionChunkX = regionOriginBlockX >> 4;
        int regionChunkY = regionOriginBlockY >> 4;
        int regionChunkZ = regionOriginBlockZ >> 4;
        long regionKey = ChunkSectionPos.asLong(regionChunkX, regionChunkY, regionChunkZ);

        long now = System.currentTimeMillis();
        long total = Math.max(1L, (long) duration.getInt());
        int dist = distance.getInt();

        if (regionFirstSeenMs.size() >= MAX_TRACKED) {
            evictExpiredFrom(regionFirstSeenMs, now, total);
        }

        Long start = startVisibleRegion(regionKey, regionChunkX, regionChunkZ, drawableSlots, drawableCount, now);
        if (start == null) return 0.0F;

        long elapsed = now - start;
        if (elapsed >= total) {
            return 0.0F;
        }

        return offsetMagnitude(dist, elapsed, total, Interpolations.getByName(easing.getSelected()));
    }

    public float getRegionScaleProgress(int regionOriginBlockX, int regionOriginBlockY, int regionOriginBlockZ,
                                        int[] drawableSlots, int drawableCount) {
        if (!isEnabled() || !isScaleMode() || drawableSlots == null || drawableCount <= 0) return 1.0F;
        int regionChunkX = regionOriginBlockX >> 4;
        int regionChunkZ = regionOriginBlockZ >> 4;
        long regionKey = ChunkSectionPos.asLong(regionChunkX, regionOriginBlockY >> 4, regionChunkZ);
        long now = System.currentTimeMillis();
        Long start = startVisibleRegion(regionKey, regionChunkX, regionChunkZ, drawableSlots, drawableCount, now);
        if (start == null) return 1.0F;
        long elapsed = now - start;
        long total = Math.max(1L, (long) duration.getInt());
        if (elapsed >= total) return 1.0F;
        return Math.max(0.0F, (float) elapsed / (float) total);
    }

    private Long startVisibleRegion(long regionKey, int regionChunkX, int regionChunkZ,
                                    int[] drawableSlots, int drawableCount, long now) {
        boolean hasFreshDrawableColumn = false;
        for (int i = 0; i < drawableCount; i++) {
            int slot = drawableSlots[i] & 0xFF;
            long columnKey = ChunkPos.toLong(regionChunkX + ((slot >> 5) & 7),
                    regionChunkZ + ((slot >> 2) & 7));
            if (pendingAnimationKeys.remove(columnKey)) hasFreshDrawableColumn = true;
        }
        Long startedAt = regionFirstSeenMs.get(regionKey);
        if (startedAt != null) return startedAt;
        if (!hasFreshDrawableColumn) return null;
        Long existing = regionFirstSeenMs.putIfAbsent(regionKey, now);
        if (existing == null) {
            lastAnimRegisterMs = now;
            return now;
        }
        return existing;
    }

    private static void evictExpiredFrom(Map<Long, Long> map, long now, long total) {
        long cutoff = now - 2L * total;
        Iterator<Map.Entry<Long, Long>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() < cutoff) {
                it.remove();
            }
        }
    }

    public void resetTracker() {
        firstSeenMs.clear();
        regionFirstSeenMs.clear();
        pendingAnimationKeys.clear();
    }

    public void onF3AReload() {
        firstSeenMs.clear();
        regionFirstSeenMs.clear();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null || mc.player == null) {
            return;
        }
        int playerChunkX = mc.player.getChunkPos().x;
        int playerChunkZ = mc.player.getChunkPos().z;
        int viewDistance = mc.options.getViewDistance().getValue() + 1;
        for (int dx = -viewDistance; dx <= viewDistance; dx++) {
            for (int dz = -viewDistance; dz <= viewDistance; dz++) {
                int cx = playerChunkX + dx;
                int cz = playerChunkZ + dz;
                if (mc.world.getChunk(cx, cz, net.minecraft.world.chunk.ChunkStatus.FULL, false) != null) {
                    pendingAnimationKeys.add(ChunkPos.toLong(cx, cz));
                }
            }
        }
    }
}
