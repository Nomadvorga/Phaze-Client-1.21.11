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

/**
 * Animates freshly-uploaded chunks sliding into their original position.
 * Distance is measured from each section's final position, not the player.
 * Hooks the per-section model-offset uniform that
 * {@code WorldRenderer.renderLayer} sets right before each
 * {@code VertexBuffer.draw()} (see
 * {@link vorga.phazeclient.mixins.WorldRendererChunkAnimatorMixin}),
 * so the offset is applied on the GPU side without touching any
 * chunk geometry, builder thread, or render-section state.
 *
 * <p>Animation state is keyed by {@link ChunkPos#toLong(int, int)} so
 * all sections in one column share a timestamp and retain their spacing.
 * Only fresh chunk-load events start a column animation; returning to the
 * camera frustum cannot replay it, even after lazy timestamp eviction.
 *
 * <p>The easing dropdown reuses the shared {@link Interpolations}
 * curves so the dropdown stays consistent with the other Phaze
 * animation modules. {@code Decelerate} is the default - it lands
 * the chunk with a soft stop, which reads more like vanilla chunk
 * fade than the original Forge Chunk Animator's bouncy
 * back-easing.
 */
public final class ChunkAnimator extends Module {
    private static final ChunkAnimator INSTANCE = new ChunkAnimator();

    /**
     * Hard cap on tracked sections. With Render Distance 32 a player
     * can see ~33k sections; in practice the map stabilises far
     * lower because animations finish and lazy eviction removes
     * them. The cap is a guard against pathological cases (rapid
     * teleporting across thousands of sections) where eviction
     * hasn't kicked in yet.
     */
    private static final int MAX_TRACKED = 100_000;

    private final Map<Long, Long> firstSeenMs = new ConcurrentHashMap<>();

    /**
     * Column keys ({@link ChunkPos#toLong(int, int)}) that the client
     * has been told about but which haven't started their animation
     * yet. The set is populated <em>only</em> by Fabric's
     * {@link ClientChunkEvents#CHUNK_LOAD} event and the F3+A reload
     * path. Spatial shader animations drain it one visible column at
     * a time from {@link #writeRegionSectionYOffsets}.
     *
     * <p>Why this and not a "last drawn timestamp" / "frustum gap"
     * heuristic: Sodium's drawable list excludes anything currently
     * outside the camera frustum. Spinning the camera 180&deg; pulls
     * every section behind the player out of the list and then back
     * in a few frames later - which a "section was last drawn N ms
     * ago, treat it as new" check can't tell apart from a real
     * unload+reload cycle. Tying the trigger to {@code CHUNK_LOAD}
     * gives us the exact, per-chunk signal Minecraft itself uses to
     * decide "this is fresh data" - frustum-cull returns never fire
     * the event, so turning around can't replay the animation.
     *
     * <p>Concurrency: {@code CHUNK_LOAD} fires on the network thread
     * (or the main thread for the integrated server), and
     * {@code writeRegionSectionYOffsets} runs on the render thread,
     * so this set MUST be thread-safe. {@link
     * java.util.concurrent.ConcurrentHashMap#newKeySet()} gives a
     * thread-safe {@link Set} backed by the same lock-free hashing
     * Sodium uses for its own per-section caches.
     */
    private final Set<Long> pendingAnimationKeys = ConcurrentHashMap.newKeySet();

    /**
     * The patched Sodium shader can address each drawable section independently,
     * so spatial animations are dispatched one chunk column at a time instead of
     * starting every freshly loaded column in the same 8x4x8 render region at
     * once. These fields are only advanced by the render thread; unload/reset
     * callbacks synchronize on the same lock before clearing the active key.
     */
    private final Object spatialDispatchLock = new Object();
    private boolean spatialColumnActive;
    private long activeSpatialColumnKey;
    private long activeSpatialColumnStartedAt;

    /**
     * Wall-clock timestamp of the most recently registered first-seen
     * entry in EITHER {@link #firstSeenMs} or {@link #regionFirstSeenMs}.
     * Used as the steady-state fast path: once {@code now - lastRegisterMs > duration},
     * every animation we've ever started has finished, so the mixin
     * inject sites can return immediately without iterating drawable
     * slots, querying GL state, or doing any uniform uploads.
     *
     * <p>Why this is correct: new entries can only be added (a) when
     * a section first becomes drawable in {@link #writeRegionSectionYOffsets},
     * (b) when a region first appears in {@link #getRegionMagnitude},
     * or (c) when {@link #getYOffset} is called for a fresh column.
     * Each of those updates this field. While the player is stationary
     * and no new chunks load, nothing updates the field; once
     * {@code duration} ms have passed since the last update, the math
     * in those same methods would produce zero offset for every entry.
     * Skipping the per-region work entirely is therefore observationally
     * indistinguishable from doing it.
     *
     * <p>Declared {@code volatile} because the writers (render thread
     * via {@code writeRegionSectionYOffsets} / {@code getRegionMagnitude}
     * and worker threads via {@code getYOffset}) and the readers
     * (mixin inject sites on the render thread) need a happens-before
     * relationship without paying for full synchronization. A coarse
     * timestamp is intrinsically tolerant of being slightly stale.
     */
    private volatile long lastAnimRegisterMs = 0L;

    /**
     * Steady-state fast-path for the Sodium mixin inject sites.
     * Returns {@code true} only if at least one animation could
     * conceivably still be in progress; returns {@code false} once
     * {@code duration} ms have passed since the last animation
     * registration, allowing the per-region setModelMatrixUniforms
     * hook to bail before any work. Avoids the ~25-30% steady-state
     * FPS hit we'd otherwise pay from glGetInteger + iterator
     * allocation + map lookup per region per program per frame
     * (Render Distance 12 = ~30 regions * 4 passes = 120 calls/frame
     * even with no chunks loading).
     */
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

    /**
     * Returns whether this block position belongs to a column whose terrain is
     * currently entering the world. Block entities are rendered separately
     * from chunk geometry, so they cannot inherit the terrain shader's slide,
     * fade, or scale transform. Callers use this to hide them until their
     * chunk reaches its final position instead of leaving floating containers.
     */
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
        // The pending state is the animation's initial frame, before the
        // terrain renderer consumes the event and installs its timestamp.
        if (pendingAnimationKeys.contains(key)) {
            return true;
        }
        Long startedAt = firstSeenMs.get(key);
        if (startedAt != null
                && System.currentTimeMillis() - startedAt < Math.max(1L, (long) duration.getInt())) {
            return true;
        }

        // Iris/shader fallback animates an entire Sodium render region rather
        // than each individual column. RenderRegion is 8 x 4 x 8 sections,
        // and getRegionMagnitude stores its origin in section coordinates.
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

        // Sodium's block-entity pass is decoupled from its section draw list.
        // On the first frame of an upload it can render a container before
        // exposing the exact section/region key to the terrain path. While
        // any World Animator transition is active, prefer a short hidden
        // interval over a floating chest, then restore all containers as soon
        // as the same animation clock finishes.
        return hasActiveAnimations();
    }

    /**
     * Per-region first-seen tracker for the shader compatibility path
     * that only exposes Sodium's shared region offset. Keyed by the
     * region's chunk-space origin packed via
     * {@link ChunkSectionPos#asLong}. Separate from
     * {@link #firstSeenMs} because the compatibility path cannot
     * address per-column offsets:
     *
     * <ul>
     *   <li>{@link #firstSeenMs} - per (x,z) column, used by
     *       the per-section uniform path. New columns appearing
     *       inside an already-seen region animate independently.</li>
     *   <li>{@link #regionFirstSeenMs} - per region, used only when a
     *       shader has no Phaze per-section uniform. This legacy
     *       fallback necessarily moves the complete region.</li>
     * </ul>
     *
     * <p>The previous implementation reused {@link #firstSeenMs} for
     * the region path and bumped the whole region to full distance
     * the moment ANY new section was first seen. Under elytra flight
     * a single region routinely accumulates 10+ new sections before
     * the player flies past it, which manifested as the region
     * "snapping back to full distance" once per new section -
     * exactly the looping symptom under shaders.
     */
    private final Map<Long, Long> regionFirstSeenMs = new ConcurrentHashMap<>();

    public final SectionSetting generalSection = new SectionSetting("General");
    public final ValueSetting duration = new ValueSetting(
            "Duration",
            "Animation length in milliseconds. Lower = snappier."
    ).range(100, 5000).step(50).setValue(600);
    /**
     * Direction the animation enters from. {@code Bottom} reproduces
     * the classic "chunks rise up out of the ground" effect: each
     * section first appears {@code distance} blocks below its real
     * position and slides up to land. {@code Side} routes the entry
     * along the chosen cardinal direction instead - chunks slide in
     * horizontally from {@link #directionSide}. {@code Scale} grows
     * each section out from its centre.
     *
     * <p>Declared BEFORE the dependent settings ({@link #distance},
     * {@link #easing}) because their visibility predicates close over
     * this field; Java's "no forward reference" rule for instance
     * field initialisers means the predicate captures the actual
     * field reference, so the field must already exist when the
     * lambda is compiled into the initialiser.
     */
    public final SelectSetting animationType = new SelectSetting(
            "Animation Type",
            "How chunks enter view. Top/Bottom/Side slide chunks in from a direction. Scale grows each section out from its centre."
    ).value("Top", "Bottom", "Side", "Scale").selected("Bottom");
    public final ValueSetting distance = new ValueSetting(
            "Distance",
            "How many blocks chunks travel before reaching their final position."
    ).range(8, 256).step(1).setValue(64)
            // Scale grows each section from its centre without translation.
            .visible(() -> !animationType.isSelected("Scale"));
    /**
     * Cardinal direction for {@link #animationType} = {@code Side}.
     * Hidden when the type is {@code Bottom} via the visibility
     * supplier so the operator only sees the side picker when it
     * actually applies. Mapping to world axes follows Minecraft
     * conventions: North = -Z, South = +Z, East = +X, West = -X;
     * the offset places each chunk on that side of its final
     * position so the slide-in lands at the home cell.
     */
    public final SelectSetting directionSide = new SelectSetting(
            "Side",
            "Cardinal direction chunks slide in from when Animation Type is Side."
    ).value("North", "South", "East", "West").selected("South")
            .visible(() -> animationType.isSelected("Side"));
    public final SelectSetting easing = new SelectSetting(
            "Easing",
            "Easing curve for the slide. Decelerate gives a soft landing; Bounce / Elastic add an overshoot."
    ).value(Interpolations.getAllNames()).selected("Decelerate")
            // Scale is driven by linear progress through {@link #duration};
            // it has no spatial slide curve for easing to shape.
            .visible(() -> !animationType.isSelected("Scale"));

    private ChunkAnimator() {
        super("chunk_animator", "World Animator", ModuleCategory.OTHER);
        // Legacy configs may still contain the removed mode. Normalize on
        // load so no persisted selection points at a non-existent mode.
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
        // Order matches the requested UI layout: Animation Type and
        // its dependent Side picker sit between Distance and Easing
        // so the operator picks WHERE chunks enter from before
        // tweaking HOW they ease in.
        setup(generalSection, duration, distance, animationType, directionSide, easing);

        // Wire the per-column "fresh load" signal: Fabric fires
        // CHUNK_LOAD whenever Minecraft materializes a chunk that just
        // arrived from the server (or was just generated by the
        // integrated server). That's our trigger for "this column
        // should animate the next time Sodium draws it"; frustum-cull
        // returns from camera rotation never fire CHUNK_LOAD, so
        // turning around can't replay the animation. Stale firstSeenMs
        // entries from a previous load of the same column are wiped
        // here so the next animation starts cleanly
        // from full distance instead of resuming someone else's curve.
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!isEnabled()) {
                return;
            }
            long key = ChunkPos.toLong(chunk.getPos().x, chunk.getPos().z);
            firstSeenMs.remove(key);
            pendingAnimationKeys.add(key);
            synchronized (spatialDispatchLock) {
                if (spatialColumnActive && activeSpatialColumnKey == key) {
                    spatialColumnActive = false;
                    activeSpatialColumnStartedAt = 0L;
                }
            }
        });
        // CHUNK_UNLOAD: drop every per-column cache so the next
        // CHUNK_LOAD on the same coords is treated as a brand-new
        // chunk. Without this, a player flying back to an unloaded
        // area would inherit the previous load's animation timestamp
        // the moment CHUNK_LOAD adds the key back to pendingAnimationKeys.
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> {
            long key = ChunkPos.toLong(chunk.getPos().x, chunk.getPos().z);
            firstSeenMs.remove(key);
            pendingAnimationKeys.remove(key);
            synchronized (spatialDispatchLock) {
                if (spatialColumnActive && activeSpatialColumnKey == key) {
                    spatialColumnActive = false;
                    activeSpatialColumnStartedAt = 0L;
                }
            }
        });
    }

    public static ChunkAnimator getInstance() {
        return INSTANCE;
    }

    @Override
    public String getDescription() {
        return "Animates loaded chunks sliding into place or growing out from their centres";
    }

    /**
     * Fills {@code out[0..2]} with the unit-length axis the animation
     * enters along. The vector points from the section's <em>final</em>
     * world position toward where it visually <em>starts</em>; in other
     * words, multiplying the per-section offset magnitude by this
     * vector and adding to the position gives the section's apparent
     * location at that frame.
     *
     * <ul>
     *   <li>{@code Top}:    {@code (0, +1, 0)} - sections start
     *       above their final position and fall down (the original
     *       "chunks dropping from sky" feel).</li>
     *   <li>{@code Bottom}: {@code (0, -1, 0)} - sections start
     *       below their final position and rise up.</li>
     *   <li>{@code Side / North}: {@code (0, 0, -1)} - sections start
     *       to the north (more negative Z) and slide south.</li>
     *   <li>{@code Side / South}: {@code (0, 0, +1)}.</li>
     *   <li>{@code Side / East}:  {@code (+1, 0, 0)}.</li>
     *   <li>{@code Side / West}:  {@code (-1, 0, 0)}.</li>
     * </ul>
     *
     * <p>Caller-provided buffer keeps this hot-path call allocation-
     * free; render-thread uses are expected to keep a single
     * reusable {@code float[3]}. Unknown / disabled selections fall
     * back to {@code Bottom} so a corrupted config can't crash the
     * renderer.
     */
    public void writeAnimationDirection(float[] out) {
        if (out == null || out.length < 3) return;
        // Scale is a pure-size grow and has no spatial slide component.
        // The vanilla/Iris-fallback offset path needs an identity direction (the
        // magnitude is also clamped to 0 below in
        // {@link #getYOffset}). Emitting {@code (0,1,0)} here would
        // be harmless because magnitude is 0 anyway, but a true
        // zero vector makes the intent obvious in profiler traces
        // and ensures any downstream multiplication is a guaranteed
        // no-op even if a caller forgets the magnitude=0 check.
        if (animationType.isSelected("Scale")) {
            out[0] = 0.0F; out[1] = 0.0F; out[2] = 0.0F;
            return;
        }
        if (animationType.isSelected("Top")) {
            // Top: chunks first appear above their final position and
            // fall downward as the offset magnitude eases to zero.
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
            // unknown side -> fall through to Bottom default
        }
        // Bottom (default): chunks first appear below their final
        // position and slide upward as the offset magnitude eases
        // to zero.
        out[0] = 0.0F; out[1] = -1.0F; out[2] = 0.0F;
    }

    /** All render paths use a non-negative magnitude and the same entry direction. */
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

    /**
     * Offset magnitude in blocks, multiplied by the entry direction in the mixin.
     * A freshly loaded column starts at Distance and reaches zero after Duration.
     * Returns 0 when disabled, finished, or merely returning to the camera frustum.
     *
     * <p>The direction supplies the sign: Bottom uses -Y and Top uses +Y.
     */
    public float getYOffset(BlockPos origin) {
        if (!isEnabled() || origin == null) {
            return 0.0F;
        }
        // Scale has no positional component: the section grows from its centre
        // via the vertex {@code mix(...)} patch, so it uses
        // writeRegionSectionScaleValues instead.
        if (animationType.isSelected("Scale")) {
            return 0.0F;
        }

        // Per-column key (X,Z only) - all sections at the same chunk
        // X,Z share one first-seen timestamp so they animate in sync
        // instead of each Y stratum falling on its own clock. Without
        // this, sections of one chunk column become drawable at
        // slightly different times (Sodium uploads them as the build
        // tasks complete), and each starts its own independent
        // animation - producing the "fragmented chunk strips floating
        // at different heights" artifact reported by users under
        // sustained loading (elytra flight, low render-distance
        // pop-in, etc.).
        long key = ChunkPos.toLong(origin.getX() >> 4, origin.getZ() >> 4);
        long now = System.currentTimeMillis();
        long total = Math.max(1L, (long) duration.getInt());
        int dist = distance.getInt();

        Long start = firstSeenMs.get(key);
        if (start == null) {
            // Mirror writeRegionSectionYOffsets: only animate when
            // CHUNK_LOAD just told us about this column. Otherwise
            // (frustum-cull return, render-distance fade-in for an
            // already-loaded column, etc.) report 0 offset so the
            // chunk renders at its final position without a fresh
            // fall-in. Same exact gating as the per-section path so
            // toggling between vanilla and Sodium chunk renderers
            // gives consistent visual behaviour.
            if (!pendingAnimationKeys.contains(key)) {
                return 0.0F;
            }
            // Lazy eviction: amortise the cleanup cost against the
            // first-touch latency instead of running a timer thread.
            // Triggered only when the map gets fat enough to matter.
            if (firstSeenMs.size() >= MAX_TRACKED) {
                evictExpired(now, total);
            }
            pendingAnimationKeys.remove(key);
            firstSeenMs.put(key, now);
            lastAnimRegisterMs = now;
            return (float) dist;
        }

        long elapsed = now - start;
        if (elapsed >= total) {
            return 0.0F;
        }

        return offsetMagnitude(dist, elapsed, total, Interpolations.getByName(easing.getSelected()));
    }

    /** Shared timing for vanilla, Sodium sections and the Iris region fallback. */
    static float offsetMagnitude(int distance, long elapsedMs, long durationMs, Interpolation curve) {
        long total = Math.max(1L, durationMs);
        if (elapsedMs >= total) return 0.0F;
        if (elapsedMs <= 0L) return (float) distance;
        double progress = (double) elapsedMs / (double) total;
        // The axis carries the sign; an overshooting curve must not reverse it.
        return (float) Math.max(0.0, distance * (1.0 - curve.interpolate(progress)));
    }

    /** Drops sections whose animation finished comfortably in the past. */
    private void evictExpired(long now, long total) {
        evictExpiredFrom(firstSeenMs, now, total);
    }

    /**
     * Per-section offset magnitudes for one Sodium {@link
     * net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion}
     * packed into the layout the patched terrain vertex shader expects.
     *
     * <p>Sodium's chunk shader receives a per-vertex {@code _draw_id}
     * encoded as {@code (relX << 5) | (relZ << 2) | relY} with masks
     * {@code 7, 3, 7} (see Sodium's {@code chunk_vertex.glsl} -
     * {@code _get_relative_chunk_coord}). The output array uses the
     * same encoding so the shader can do {@code u_PhazeChunkAnimY[draw_id]}
     * and pick the right offset for the section that vertex belongs
     * to. {@code 8 * 4 * 8 = 256} entries cover every possible
     * section slot in a region; unused slots receive {@code 0.0F}
     * which is the no-op identity for the addition the shader does.
     *
     * <p>Each section's offset is computed exactly the same way as the
     * vanilla path: its column's first-seen timestamp drives the easing
     * curve, and the offset is Distance times {@code (1 - eased)}.
     * Freshly loaded columns animate independently inside a known region;
     * later uploads within one column join its existing clock.
     *
     * <p>Reuses the caller's array. Every Y stratum of a column receives the
     * same magnitude, preserving its shape instead of collapsing it toward player Y.
     *
     * @param regionOriginBlockX region's block-coord X origin
     *                           (from {@code RenderRegion.getOriginX()})
     * @param regionOriginBlockY region's block-coord Y origin
     * @param regionOriginBlockZ region's block-coord Z origin
     * @return whether any drawable slot has a nonzero offset
     */
    public boolean writeRegionSectionYOffsets(
            int regionOriginBlockX, int regionOriginBlockY, int regionOriginBlockZ,
            int[] drawableSlots, int drawableCount,
            float[] outOffsets) {
        // Always zero the output buffer so the caller can re-use it
        // across regions without seeing stale values from the previous
        // upload. java.util.Arrays.fill is intrinsified and faster
        // than a Java-level loop.
        java.util.Arrays.fill(outOffsets, 0, 256, 0.0F);
        if (!isEnabled() || drawableSlots == null || drawableCount <= 0) {
            return false;
        }
        // Scale routes through {@link #writeRegionSectionScaleValues}; its
        // dedicated progress array drives the patched vertex shader.
        if (animationType.isSelected("Scale")) {
            return false;
        }

        // Region origin is in blocks; the section grid in Sodium is
        // 8 (X) * 4 (Y) * 8 (Z) sections. Each section is 16 blocks
        // on a side, so >> 4 turns the region origin into the
        // section/chunk coord of the region's first section.
        int regionChunkX = regionOriginBlockX >> 4;
        int regionChunkZ = regionOriginBlockZ >> 4;

        long now = System.currentTimeMillis();
        long total = Math.max(1L, (long) duration.getInt());
        int dist = distance.getInt();
        Interpolation curve = Interpolations.getByName(easing.getSelected());

        // One eviction per region per frame at most - cheap, and
        // keeps the map from growing unbounded if the player is
        // teleporting around dropping section trackers everywhere.
        if (firstSeenMs.size() >= MAX_TRACKED) {
            evictExpired(now, total);
        }

        // Start at most one fresh column globally. This uses the actual
        // drawable-slot list, so a loaded column is not allowed to hold the
        // dispatch turn until it enters a visible region. Its vertical sections
        // still share the same timestamp when they appear later.
        dispatchSpatialColumn(now, total, regionChunkX, regionChunkZ, drawableSlots, drawableCount);
        long activeKey;
        boolean hasActiveColumn;
        synchronized (spatialDispatchLock) {
            hasActiveColumn = spatialColumnActive;
            activeKey = activeSpatialColumnKey;
        }

        // Iterate ONLY the sections actually being drawn this frame
        // (Sodium's ChunkRenderList.sectionsWithGeometryIterator
        // produces these slot indices). Sections without geometry
        // - either not yet uploaded or unloaded - keep their slots
        // at the array's default 0.0F. The scheduler admits one fresh
        // column for the duration of its transition; later Y strata
        // join the same clock instead of restarting on upload.
        boolean hasNonZero = false;
        for (int i = 0; i < drawableCount; i++) {
            int slot = drawableSlots[i] & 0xFF;
            // Decode (relX, relY, relZ) from the slot index using the
            // same packing the shader's _get_relative_chunk_coord
            // expects: pos >> (5, 0, 2) & (7, 3, 7). The timestamp
            // ignores relY so all Y strata retain their relative
            // spacing while sharing one offset and animation clock.
            int relX = (slot >> 5) & 7;
            int relZ = (slot >> 2) & 7;

            int sx = regionChunkX + relX;
            int sz = regionChunkZ + relZ;
            // Per-column (X,Z) key, NOT per-section (X,Y,Z). All
            // 24 sections of a single chunk column share one anim
            // timestamp so they slide in as a coherent vertical
            // strip. The previous per-section keying caused each
            // Y stratum of one chunk to start its own independent
            // animation - sections finish their build/upload at
            // slightly different times, so the "first seen" frame
            // differs per Y, producing the floating-fragments
            // artifact the user reported. ChunkPos.toLong packs
            // (x,z) into a long the same way ChunkSectionPos
            // packs (x,y,z), so the map keying remains O(1).
            long key = ChunkPos.toLong(sx, sz);

            Long start = firstSeenMs.get(key);
            float offset;
            // Three states for a column's first frame in this iterator:
            //   1. start != null     -> already animating or finished;
            //                            fall through to the elapsed-time
            //                            branch below.
            //   2. start == null AND key in pendingAnimationKeys
            //                          -> Fabric's CHUNK_LOAD just told
            //                             us this chunk is fresh from the
            //                             server. Register and animate.
            //   3. start == null AND key NOT in pendingAnimationKeys
            //                          -> column was already loaded but is
            //                             only now becoming drawable
            //                             (typically a frustum-cull
            //                             return after the camera turned
            //                             around). Skip animation entirely
            //                             - no firstSeenMs entry, slot
            //                             stays at the buffer's default 0.
            // Case 3 is the whole point of the rewrite: turning around
            // used to re-trigger the animation because the only "is this
            // a re-appearance?" signal we had was a per-frame draw-gap
            // heuristic, which couldn't tell frustum culling apart from
            // genuine unload. CHUNK_LOAD is the precise per-chunk signal
            // for "fresh data", so we bypass the heuristic entirely.
            if (start == null) {
                continue;
            }
            // Timestamps left over from another render path must not allow a
            // second spatial column to animate alongside the scheduled one.
            if (!hasActiveColumn || key != activeKey) {
                continue;
            }
            long elapsed = now - start;
            if (elapsed >= total) {
                // Common steady-state path: animation finished long ago,
                // leave the buffer slot at 0.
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

    /**
     * Claims the next visible fresh column, or keeps the current one active
     * until its configured duration ends. Offset and Scale section writers share
     * this scheduler, keeping the column turn consistent across render paths.
     */
    private void dispatchSpatialColumn(long now, long total, int regionChunkX, int regionChunkZ,
                                       int[] drawableSlots, int drawableCount) {
        synchronized (spatialDispatchLock) {
            if (spatialColumnActive) {
                if (now - activeSpatialColumnStartedAt < total) {
                    return;
                }
                spatialColumnActive = false;
                activeSpatialColumnStartedAt = 0L;
            }

            for (int i = 0; i < drawableCount; i++) {
                int slot = drawableSlots[i] & 0xFF;
                int sx = regionChunkX + ((slot >> 5) & 7);
                int sz = regionChunkZ + ((slot >> 2) & 7);
                long key = ChunkPos.toLong(sx, sz);
                if (!pendingAnimationKeys.remove(key)) {
                    continue;
                }

                firstSeenMs.put(key, now);
                lastAnimRegisterMs = now;
                spatialColumnActive = true;
                activeSpatialColumnKey = key;
                activeSpatialColumnStartedAt = now;
                return;
            }
        }
    }

    /**
     * Convenience predicate. {@code true} when the user picked the
     * grow-from-centre variant; consumers that branch on this choose
     * between uploading position offsets (Top/Bottom/Side) and
     * per-section scale-progress values (Scale).
     *
     * <p>Scale uses a 0..1 linear progress curve (driven by
     * {@link #duration} alone, no easing). See
     * {@link #writeRegionSectionScaleValues} for the scale-progress write path.
     */
    public boolean isScaleMode() {
        return animationType.isSelected("Scale");
    }

    /**
     * Resolves the current animation type into the integer code the
     * patched vertex shader expects in its {@code u_PhazeChunkAnimMode}
     * uniform. This drives the two-branch dispatcher inside the
     * shader (offset add / scale mix). The mapping is:
     *
     * <ul>
     *   <li>{@code 0} - module disabled or no-op (identity vec4)</li>
     *   <li>{@code 1} - offset (Top, Bottom, Side)</li>
     *   <li>{@code 2} - scale (mix-to-centre via vertex shader)</li>
     * </ul>
     *
     * <p>Returning {@code 0} when disabled lets the mixin skip
     * uploading meaningful per-section data while still leaving the
     * UBO in a known-identity state - the shader's mode comparison
     * ensures every per-vertex branch becomes a no-op even if the
     * payload happens to carry stale values from before the user
     * disabled the module.
     */
    public int getAnimationModeIndex() {
        if (!isEnabled()) {
            return 0;
        }
        if (isScaleMode()) {
            return 2;
        }
        // Top / Bottom / Side - all routed through the offset-add
        // path in the patched vertex shader.
        return 1;
    }

    /**
     * Per-section scale-progress for one Sodium region. The patched
     * vertex shader mixes the position toward each section's centre
     * while progress is below 1, then restores it as progress reaches 1.
     *
     * <p>Returns {@code true} when at least one slot is below 1.0
     * (i.e., still mid-grow), so the caller can short-circuit the
     * GPU upload once the entire region has settled. Mirrors the
     * {@code hasNonOne} convention used by the progress writer.
     *
     * <p>Defaults to 1.0 (no shrink) for every slot before the
     * progress loop runs - so disabled / non-Scale modes and slots
     * the per-region iterator skips never collapse anything to a
     * point.
     */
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

    /**
     * Per-section scale progress-write loop.
     * Caller pre-fills {@code out} with the steady-state value
     * (1.0F) and passes {@code active=true} only when the relevant
     * animation mode is selected; this method then overwrites slots
     * for sections that are currently mid-animation with their 0..1
     * linear progress value.
     *
     * <p>Three-case state machine per slot, matching the offset
     * path's gating logic:
     *
     * <ol>
     *   <li>Column has a {@code firstSeenMs} timestamp - it's
     *       animating or finished; compute elapsed / total and
     *       write the slot.</li>
     *   <li>A fresh column in {@link #pendingAnimationKeys} waits at identity
     *       until the scheduler starts its turn, then emits {@code 0.0F}
     *       on its first frame (fully collapsed).</li>
     *   <li>Column has no timestamp and isn't pending (frustum
     *       return) - leave the slot at the default {@code 1.0F}
     *       so no animation plays.</li>
     * </ol>
     *
     * <p>{@code regionOriginBlockY} is intentionally absent from the
     * parameter list: column keys ignore Y so every section in a
     * vertical strip shares one timestamp and animates in sync.
     */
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

        // Share the same spatial turn as offset modes so Scale also reveals
        // one chunk column at a time under Sodium and in the vanilla fallback.
        dispatchSpatialColumn(now, total, regionChunkX, regionChunkZ, drawableSlots, drawableCount);
        long activeKey;
        boolean hasActiveColumn;
        synchronized (spatialDispatchLock) {
            hasActiveColumn = spatialColumnActive;
            activeKey = activeSpatialColumnKey;
        }

        boolean hasNonOne = false;
        for (int i = 0; i < drawableCount; i++) {
            int slot = drawableSlots[i] & 0xFF;
            // Same slot decoding as the offset path - section
            // identity is keyed per-column (X,Z) so every Y stratum
            // of one chunk shares one progress clock. Without this
            // each Y stratum starts its own animation at slightly
            // different times (Sodium uploads them as build tasks
            // complete), producing a horizontally-striped effect
            // instead of a coherent one.
            int relX = (slot >> 5) & 7;
            int relZ = (slot >> 2) & 7;
            int sx = regionChunkX + relX;
            int sz = regionChunkZ + relZ;
            long key = ChunkPos.toLong(sx, sz);

            Long start = firstSeenMs.get(key);
            if (start == null || !hasActiveColumn || key != activeKey) {
                continue;
            }
            long elapsed = now - start;
            if (elapsed >= total) {
                // Animation finished - leave at 1.0 (the default
                // already written by Arrays.fill in the caller).
                continue;
            }
            // Linear progress keeps the scale growth uniform; easing
            // would just prolong the distorted mid-growth frame.
            float progress = (float) elapsed / (float) total;
            out[slot] = progress;
            hasNonOne = true;
        }
        return hasNonOne;
    }

    /**
     * Region-level magnitude for the Sodium fallback path. Used when
     * the per-section shader patch couldn't apply - typically because
     * Iris is active with a shader pack and the chunk programs are
     * compiled from the shader pack source instead of Sodium's
     * default {@code block_layer_opaque.vsh}, so our injected
     * {@code u_PhazeChunkAnimOffset} / {@code u_PhazeChunkAnimDir}
     * uniforms aren't present.
     *
     * <p>Returns the region's current offset magnitude based on
     * {@link #regionFirstSeenMs} - the region animates from
     * {@code distance} down to {@code 0} over {@code duration} ms
     * once, starting the first time this method is called for the
     * region. New sections appearing within the same region while
     * its animation is already in progress (or already finished) do
     * NOT extend or restart the animation; they appear at whatever
     * the region's current offset is. This is the only way to avoid
     * the region "snapping back to full distance" each time a new
     * section first becomes drawable inside it, which is the bulk
     * of what happens during sustained elytra flight.
     *
     * <p>Side-effect: registers first-seen time in
     * {@link #regionFirstSeenMs} for the region (not the section).
     * The {@code drawableSlots} / {@code drawableCount} parameters
     * are still accepted for API symmetry with
     * {@link #writeRegionSectionYOffsets} but are only used as the
     * "is this region drawable at all this frame?" signal - if
     * {@code drawableCount <= 0} we return zero magnitude without
     * registering anything.
     */
    public float getRegionMagnitude(int regionOriginBlockX, int regionOriginBlockY, int regionOriginBlockZ,
                                    int[] drawableSlots, int drawableCount) {
        if (!isEnabled() || drawableSlots == null || drawableCount <= 0) {
            return 0.0F;
        }

        // Region-level animation: each region animates exactly once,
        // when its first set of drawable sections becomes visible.
        // Subsequent new sections appearing within the same region
        // (which is the common case during sustained elytra flight)
        // do NOT re-trigger the animation - they just appear at the
        // region's current offset (settling toward 0). Without this
        // single-shot per-region behaviour, every new section in an
        // already-seen region would force the whole 8x4x8 block back
        // to full distance, producing the user-visible "chunks snap
        // and fall ~10 times in a row" symptom under shaders.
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

        Long start = regionFirstSeenMs.get(regionKey);
        if (start == null) {
            regionFirstSeenMs.put(regionKey, now);
            lastAnimRegisterMs = now;
            return (float) dist;
        }

        long elapsed = now - start;
        if (elapsed >= total) {
            return 0.0F;
        }

        return offsetMagnitude(dist, elapsed, total, Interpolations.getByName(easing.getSelected()));
    }

    /** Shared eviction primitive for both per-section and per-region trackers. */
    private static void evictExpiredFrom(Map<Long, Long> map, long now, long total) {
        long cutoff = now - 2L * total;
        Iterator<Map.Entry<Long, Long>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() < cutoff) {
                it.remove();
            }
        }
    }

    /**
     * Reset all per-section animation timestamps. Wired from the
     * {@code onGameJoin} / {@code onPlayerRespawn} S2C packet
     * handlers, which fire exactly once per real {@code ClientWorld}
     * swap. Without this hook the tracker would still hold
     * "already animated" timestamps from the previous world and
     * newly-loaded chunks at colliding section coords would skip
     * the animation.
     *
     * <p>Safe to call when the module is disabled - the map is just
     * idle in that state, and clearing it has no side effect on
     * vanilla.
     */
    public void resetTracker() {
        // Called from ClientPlayNetworkHandlerChunkAnimatorResetMixin
        // on onGameJoin / onPlayerRespawn only - i.e. exactly once
        // per actual ClientWorld swap. The old reload()-based hook
        // was removed because Iris fires reload() in bursts on every
        // pipeline rebuild (shader pack apply, settings change, etc.),
        // which would clear an in-flight animation mid-fall.
        firstSeenMs.clear();
        regionFirstSeenMs.clear();
        // Drop pending CHUNK_LOAD requests too - the events that
        // populated them fired against the previous world, and the
        // new world will fire its own CHUNK_LOAD batch as Minecraft
        // walks the freshly-received chunk packets.
        pendingAnimationKeys.clear();
        synchronized (spatialDispatchLock) {
            spatialColumnActive = false;
            activeSpatialColumnStartedAt = 0L;
        }
    }

    /**
     * F3+A handler: re-trigger the fall-in animation for every
     * currently-loaded chunk. Walks the player's render-distance
     * square, drops every column's stale {@link #firstSeenMs}
     * entry (otherwise the "elapsed &gt;=
     * total" steady-state branch would short-circuit the next draw
     * and skip the animation), and seeds {@link
     * #pendingAnimationKeys} so the per-section path treats each
     * column as freshly loaded on its next visible frame - exactly
     * the gate {@link #writeRegionSectionYOffsets} uses to decide
     * "animate" versus "frustum-cull return, skip".
     *
     * <p>Triggered from {@code KeyboardChunkAnimatorResetMixin}
     * which intercepts the specific {@code WorldRenderer#reload()}
     * INVOKE inside {@code Keyboard#processF3} - that call site is
     * reachable only from the {@code GLFW_KEY_A} branch, so Iris's
     * pipeline-rebuild reloads (which call {@code reload()} from
     * their own manager) don't reach it. Safe to invoke when the
     * module is disabled: the per-frame path still gates on
     * {@link #isEnabled()}, so seeding pending keys here is a no-op
     * visually until the user re-enables Chunk Animator.
     */
    public void onF3AReload() {
        firstSeenMs.clear();
        regionFirstSeenMs.clear();
        synchronized (spatialDispatchLock) {
            spatialColumnActive = false;
            activeSpatialColumnStartedAt = 0L;
        }
        // No CHUNK_LOAD will fire on F3+A (the WorldChunk objects
        // aren't reloaded - only Sodium's GPU-side render data is
        // rebuilt), so we have to populate pendingAnimationKeys by
        // walking the loaded-chunk square ourselves. Without this
        // the per-section path would see start==null and the key
        // missing from pendingAnimationKeys, treat the section as
        // "frustum-cull return", and skip the animation entirely.
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null || mc.player == null) {
            return;
        }
        int playerChunkX = mc.player.getChunkPos().x;
        int playerChunkZ = mc.player.getChunkPos().z;
        // Pull render distance from the options, with a +1 safety
        // margin: ClientChunkManager keeps a chunk cache sized at
        // (viewDistance + 3) per side, so anything visible right now
        // is within (viewDistance + 1) chunks of the player. The
        // tighter bound here avoids marking chunks the player can't
        // actually see yet, while still covering the entire view
        // frustum in every direction.
        int viewDistance = mc.options.getViewDistance().getValue() + 1;
        for (int dx = -viewDistance; dx <= viewDistance; dx++) {
            for (int dz = -viewDistance; dz <= viewDistance; dz++) {
                int cx = playerChunkX + dx;
                int cz = playerChunkZ + dz;
                // getChunk(x, z, FULL, false) returns null when the
                // chunk hasn't fully loaded; we only animate fully-
                // loaded chunks anyway since partial ones don't have
                // sections built yet.
                if (mc.world.getChunk(cx, cz, net.minecraft.world.chunk.ChunkStatus.FULL, false) != null) {
                    pendingAnimationKeys.add(ChunkPos.toLong(cx, cz));
                }
            }
        }
    }
}
