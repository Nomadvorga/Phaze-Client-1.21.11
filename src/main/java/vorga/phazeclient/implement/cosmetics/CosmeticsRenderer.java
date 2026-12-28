package vorga.phazeclient.implement.cosmetics;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import vorga.phazeclient.implement.features.modules.client.Theme;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import org.joml.Matrix3x2f;
import vorga.phazeclient.mixins.DrawContextStateAccessor;
import net.minecraft.util.Arm;
import net.minecraft.util.math.Vec3d;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.util.Identifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.LongAdder;

import vorga.phazeclient.implement.cosmetics.CosmeticTrail.TrailStamp;
import vorga.phazeclient.implement.cosmetics.CosmeticTrail.TrailMotion;

import static vorga.phazeclient.implement.cosmetics.PetMotion.PET_SIDE;
import static vorga.phazeclient.implement.cosmetics.PetMotion.PET_BEHIND;
import static vorga.phazeclient.implement.cosmetics.PetMotion.hoverHeight;
import static vorga.phazeclient.implement.cosmetics.CosmeticTrail.TRAIL_BEHIND;

public final class CosmeticsRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeCosmetics");
    private static final CosmeticModelCache<BlockbenchWingModel> MODELS = new CosmeticModelCache<>(BlockbenchWingModel::close);
    private static final Map<String, CosmeticsState.CosmeticEntry> ENTRIES = new ConcurrentHashMap<>();
    private static final double REMOTE_CUTOFF_DISTANCE_SQ = 64.0D * 64.0D;
    private static final float WING_IDLE_AMPLITUDE = 5.5F;
    private static final double ANIMATION_LOD_NEAR_DISTANCE_SQ = 16.0D * 16.0D;
    private static final CosmeticsWorldBatch WORLD = new CosmeticsWorldBatch();
    private static final CosmeticsWorldBatch trailBuffers = new CosmeticsWorldBatch(true);

    public static VertexConsumerProvider worldConsumers() {
        return worldFrameActive && !vorga.phazeclient.api.system.render.IrisCompat.isShadowPass() ? WORLD : null;
    }

    private static final net.minecraft.util.math.BlockPos.Mutable TRAIL_LIGHT_POS = new net.minecraft.util.math.BlockPos.Mutable();
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<PlayerRenderContext> PLAYER_CONTEXTS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    private static net.minecraft.client.world.ClientWorld contextWorld;
    private static long worldFrame;
    private static boolean worldFrameActive;
    private static double frameAnimationTime;
    private static double frameProjectionScale = Double.POSITIVE_INFINITY;
    private static double cameraX, cameraY, cameraZ;
    private static float viewX, viewY, viewZ, frameTickDelta;
    private static final Matrix4f FRAME_FRUSTUM_MATRIX = new Matrix4f();
    private static final FrustumIntersection FRAME_FRUSTUM = new FrustumIntersection();
    private static double cachedEffectiveDistSq;
    private static boolean cachedRemoteAllowed;
    private static final CosmeticsState.CosmeticType[] LIMB_COSMETIC_TYPES = {
            CosmeticsState.CosmeticType.GLOVES,
            CosmeticsState.CosmeticType.HAND_EFFECT,
            CosmeticsState.CosmeticType.BOOTS
    };
    private static final CosmeticsState.CosmeticType[] EXTRA_ATTACHMENT_TYPES = {
            CosmeticsState.CosmeticType.HALO,
            CosmeticsState.CosmeticType.BACK,
            CosmeticsState.CosmeticType.TAIL,
            CosmeticsState.CosmeticType.NECK,
            CosmeticsState.CosmeticType.AURA
    };
    private static final CosmeticsState.CosmeticType[] PREVIEW_WORLD_TYPES = {
            CosmeticsState.CosmeticType.PET,
            CosmeticsState.CosmeticType.TRAIL
    };
    private static final boolean PROFILE_RENDER_COSTS = Boolean.getBoolean("phaze.cosmetics.performance");
    private static final Map<String, RenderCostCounter> RENDER_COSTS = new ConcurrentHashMap<>();
    private static final ThreadLocal<PreviewOptions> PREVIEW = new ThreadLocal<>();
    private static final ExecutorService PREWARM_EXECUTOR = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "phaze-cosmetics-prewarm");
        thread.setDaemon(true);
        return thread;
    });
    private static final CosmeticPrewarmQueue<Object, PreparedAsset> PREWARMED =
            new CosmeticPrewarmQueue<>(PREWARM_EXECUTOR);
    private static final Map<Path, CosmeticCape> CAPES = new HashMap<>();
    private static boolean catalogPrewarmActive;
    private static final Set<Path> REQUESTED_CAPES = new java.util.HashSet<>();

    private static final long ANIMATION_EPOCH_NANOS = System.nanoTime();

    static final CosmeticsPhysics.Pose STATIC_POSE =
            new CosmeticsPhysics.Pose(0.0F, 0.0F);

    private CosmeticsRenderer() { }

    static double currentZoomScale() {
        if (worldFrameActive) return frameProjectionScale;
        return Double.POSITIVE_INFINITY;
    }

    static double effectiveDistanceSq(double rawDistSq) {
        double zoom = currentZoomScale();
        return rawDistSq / (zoom * zoom);
    }

    public static void beginWorldFrame(org.joml.Matrix4f view, org.joml.Matrix4f projection,
                                       net.minecraft.client.render.Camera camera, float tickDelta) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (contextWorld != client.world || PLAYER_CONTEXTS.size() > 1024) PLAYER_CONTEXTS.clear();
        contextWorld = client.world;
        worldFrame++;
        if ((worldFrame & 255L) == 0L) {
            PLAYER_CONTEXTS.values().removeIf(context -> context.player.isRemoved() || context.frame < worldFrame - 255L);
        }
        // The live catalog preview owns this same two-asset budget while it is open.
        if (!catalogPrewarmActive) uploadPrewarmed(2);
        CosmeticsGpuRenderer.beginFrame();
        worldFrameActive = true;
        frameAnimationTime = (System.nanoTime() - ANIMATION_EPOCH_NANOS) / 1_000_000_000.0D;
        frameProjectionScale = CosmeticsLod.projectionScale(projection.m00(), projection.m11(),
                projection.m23(), projection.m33(), client.getWindow().getFramebufferWidth(),
                client.getWindow().getFramebufferHeight());
        FRAME_FRUSTUM_MATRIX.set(projection).mul(view);
        FRAME_FRUSTUM.set(FRAME_FRUSTUM_MATRIX);
        cameraX = camera.getCameraPos().x;
        cameraY = camera.getCameraPos().y;
        cameraZ = camera.getCameraPos().z;
        viewX = view.m02(); viewY = view.m12(); viewZ = view.m22();
        frameTickDelta = tickDelta;
    }

    public static void endWorldFrame() {
        CosmeticsGpuRenderer.resetFrame();
        worldFrameActive = false;
    }

    public static synchronized void releaseRenderBuffers(boolean stopping) {
        PREWARMED.discard();
        if (stopping) PREWARM_EXECUTOR.shutdownNow();
        REQUESTED_CAPES.clear();
        assetRevision++;
        CosmeticsGpuRenderer.clear();
        MODELS.clear();
        ENTRIES.clear();
        CAPES.values().forEach(CosmeticCape::close);
        CAPES.clear();
    }

    /** Release world references even when the title screen never renders another world frame. */
    public static void releaseWorld() {
        PLAYER_CONTEXTS.clear();
        contextWorld = null;
        companionWorld = null;
        companionOwner = null;
        VISIBLE_TRAIL_STAMPS.clear();
        COMPANION_CLOCK.reset();
        LOCAL_PET.reset();
        LOCAL_TRAIL.reset();
        endWorldFrame();
        try { WORLD.clear(); }
        finally { trailBuffers.clear(); }
    }

    private static PlayerEntity resolvePlayerCached(MinecraftClient client, int entityId) {
        PlayerRenderContext context = PLAYER_CONTEXTS.get(entityId);
        if (worldFrameActive && PREVIEW.get() == null && contextWorld == client.world && context != null
                && context.frame == worldFrame && !context.player.isRemoved()) {
            cachedEffectiveDistSq = context.distanceSq;
            cachedRemoteAllowed = context.allowed;
            return context.player;
        }
        Entity entity = client.world.getEntityById(entityId);
        if (!(entity instanceof PlayerEntity player)) {
            return null;
        }
        ClientPlayerEntity self = client.player;
        if (self != null && player.getId() != self.getId()) {
            var position = player.getLerpedPos(frameTickDelta);
            double dx = position.x - cameraX, dy = position.y + player.getHeight() * 0.5D - cameraY, dz = position.z - cameraZ;
            double radialDistanceSq = effectiveDistanceSq(dx * dx + dy * dy + dz * dz);
            double depth = -(viewX * dx + viewY * dy + viewZ * dz);
            double offAxisScale = depth > 0.001D
                    ? Math.sqrt(Math.max(1.0D, (dx * dx + dy * dy + dz * dz) / (depth * depth))) : 1.0D;
            cachedEffectiveDistSq = worldFrameActive
                    ? CosmeticsLod.effectiveDistanceSq(depth, frameProjectionScale * offAxisScale) : 0.0D;
            cachedRemoteAllowed = !Theme.getInstance().hideAllOtherCosmetics.isValue()
                    && radialDistanceSq <= REMOTE_CUTOFF_DISTANCE_SQ
                    && visibleWorld(position.x, position.y + player.getHeight() * 0.5D, position.z, 12.0F);
        } else {
            cachedEffectiveDistSq = 0.0D;
            cachedRemoteAllowed = true;
        }
        if (worldFrameActive && PREVIEW.get() == null) {
            if (context == null) {
                context = new PlayerRenderContext();
                PLAYER_CONTEXTS.put(entityId, context);
            }
            if (context.player != player) {
                context.pet = null;
                context.trail = null;
            }
            context.player = player;
            context.frame = worldFrame;
            context.distanceSq = cachedEffectiveDistSq;
            context.allowed = cachedRemoteAllowed;
        }
        return player;
    }

    private static final class PlayerRenderContext {
        private PlayerEntity player;
        private PetMotion pet;
        private CosmeticTrail trail;
        private long frame;
        private double distanceSq;
        private boolean allowed;
    }

    static boolean visibleWorld(double x, double y, double z, float radius) {
        if (!worldFrameActive) return true;
        return FRAME_FRUSTUM.testSphere((float) (x - cameraX), (float) (y - cameraY),
                (float) (z - cameraZ), Math.max(0.25F, radius));
    }

    public static void renderLocalPlayer(MatrixStack matrices, VertexConsumerProvider consumers,
                                         PlayerEntityRenderState state, int light,
                                         MatrixStack.Entry stableLightingEntry) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity self = client.player;
        if (self == null || client.world == null) return;
        PlayerEntity player = resolvePlayerCached(client, state.id);
        if (player == null) return;
        boolean local = player.getId() == self.getId();
        PreviewOptions preview = PREVIEW.get();
        if (preview != null) {
            if (local) renderBodySelection(matrices, consumers, state, light,
                    stableLightingEntry, player, previewSelection(CosmeticsState.CosmeticType.WING), true, 0.0D);
            return;
        }
        if (local) {
            if (client.options.getPerspective().isFirstPerson()) return;
            CosmeticsState settings = CosmeticsState.getInstance();
            if (settings.isWingEquipped()) {
                renderBodySelection(matrices, consumers, state, light,
                        stableLightingEntry, player, settings.getSelectedWing(), false, 0.0D);
            }
        } else if (cachedRemoteAllowed) {
            String selection = cosmeticSelection(player, false, CosmeticsState.CosmeticType.WING);
            if (selection != null) {
                renderBodySelection(matrices, consumers, state, light,
                        stableLightingEntry, player, selection, false, cachedEffectiveDistSq);
            }
        }
    }

    public static void renderHeadCosmetic(MatrixStack matrices, VertexConsumerProvider consumers,
                                          PlayerEntityRenderState state, int light,
                                          MatrixStack.Entry stableLightingEntry) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity self = client.player;
        if (self == null || client.world == null) return;
        PlayerEntity player = resolvePlayerCached(client, state.id);
        if (player == null) return;
        boolean local = player.getId() == self.getId();
        String selection;
        PreviewOptions preview = PREVIEW.get();
        double effectiveDistSq = 0.0D;
        boolean allowPreview = false;
        if (preview != null) {
            if (!local) return;
            selection = previewSelection(CosmeticsState.CosmeticType.HAT);
            allowPreview = true;
        } else if (local) {
            CosmeticsState settings = CosmeticsState.getInstance();
            if (!settings.isHatEquipped() || client.options.getPerspective().isFirstPerson()) return;
            selection = settings.getSelectedHat();
        } else {
            if (!cachedRemoteAllowed) return;
            selection = cosmeticSelection(player, false, CosmeticsState.CosmeticType.HAT);
            effectiveDistSq = cachedEffectiveDistSq;
        }
        renderHeadSelection(matrices, consumers, light, stableLightingEntry, selection, allowPreview, effectiveDistSq,
                allowPreview ? 0 : state.limbSwingAmplitude);
    }

    public static boolean shouldRenderRemoteWings(PlayerEntity player) {
        if (player == null || Theme.getInstance().hidesOtherCosmetic(CosmeticsState.CosmeticType.WING)) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        if (worldFrameActive && client.world != null) {
            return resolvePlayerCached(client, player.getId()) != null && cachedRemoteAllowed;
        }
        return client.player != null && effectiveDistanceSq(player.squaredDistanceTo(client.player)) <= REMOTE_CUTOFF_DISTANCE_SQ;
    }

    static double effectiveAnimationTime(double distSq, double rawTime) {
        return CosmeticsLod.animationTime(distSq, rawTime);
    }

    private static void renderBodySelection(MatrixStack matrices, VertexConsumerProvider consumers,
                                            PlayerEntityRenderState state, int light,
                                            MatrixStack.Entry stableLightingEntry,
                                            PlayerEntity player, String selection,
                                            boolean preview, double effectiveDistSq) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry == null || entry.type() != CosmeticsState.CosmeticType.WING) return;
        BlockbenchWingModel model = model(entry);
        if (model == null) return;

        boolean nearLod = preview || effectiveDistSq <= ANIMATION_LOD_NEAR_DISTANCE_SQ;
        float detailThreshold = preview ? 0.0F : CosmeticsLod.detailThreshold(effectiveDistSq);
        CosmeticsPhysics.Pose physics = CosmeticsPhysics.getInstance().sample(player, state, preview,
                WING_IDLE_AMPLITUDE, effectiveDistSq);
        model.animate("idle", nearLod ? animationTime() : effectiveAnimationTime(effectiveDistSq, animationTime()));
        matrices.push();
        try {
            model.transformToAttachment(matrices, 0.0F,
                    model.attachmentYForVisualCenter(wingCenterY(entry)),
                    0.14F + entry.attachmentDepthAdjustment(),
                    1.0F, true, 0.0F);
            long started = PROFILE_RENDER_COSTS ? System.nanoTime() : 0L;
            try {
                model.render(matrices, consumers, light, physics, stableLightingEntry, detailThreshold);
                if (preview && isPreviewHighlighted(selection)) {
                    model.renderOutline(matrices, consumers, physics, 0xFF66EE87);
                }
            } finally {
                if (PROFILE_RENDER_COSTS) recordRenderCost(entry.name(), started);
            }
        } finally {
            matrices.pop();
        }
    }

    private static void renderHeadSelection(MatrixStack matrices, VertexConsumerProvider consumers,
                                            int light, MatrixStack.Entry stableLightingEntry,
                                            String selection, boolean preview, double effectiveDistSq, float movement) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry == null || entry.type() != CosmeticsState.CosmeticType.HAT) return;
        BlockbenchWingModel model = model(entry);
        if (model == null) return;
        float detailThreshold = preview ? 0.0F : CosmeticsLod.detailThreshold(effectiveDistSq);
        model.animateMovement(effectiveAnimationTime(effectiveDistSq, animationTime()), movement);
        matrices.push();
        try {
            model.transformToAttachment(matrices, 0.0F, -0.5F, 0.0F,
                    1.0F, true, 0.0F);
            long started = PROFILE_RENDER_COSTS ? System.nanoTime() : 0L;
            try {
                model.render(matrices, consumers, light, STATIC_POSE, stableLightingEntry, detailThreshold);
                if (preview && isPreviewHighlighted(selection)) {
                    model.renderOutline(matrices, consumers, STATIC_POSE, 0xFF66EE87);
                }
            } finally {
                if (PROFILE_RENDER_COSTS) recordRenderCost(entry.name(), started);
            }
        } finally {
            matrices.pop();
        }
    }

    static float wingCenterY(CosmeticsState.CosmeticEntry entry) {
        return "abyssal_jellyfish_wings".equals(entry.name()) ? 0.48F : 0.20F;
    }

    private static float localMovement() {
        return movement(MinecraftClient.getInstance().player);
    }

    private static float movement(PlayerEntity player) {
        if (player == null || PREVIEW.get() != null) return 0;
        return Math.clamp(player.limbAnimator.getAmplitude(frameTickDelta) * 1.35F, 0.0F, 1.0F);
    }

    private static CosmeticsState.CosmeticEntry resolve(String selection) {
        if (selection == null || selection.isBlank()
                || CosmeticsState.NONE.equalsIgnoreCase(selection)) return null;
        CosmeticsState.CosmeticEntry cached = ENTRIES.get(selection);
        if (cached != null) return cached;
        CosmeticsState.CosmeticEntry resolved = CosmeticsState.getInstance().catalogEntry(selection);
        if (resolved != null) ENTRIES.put(selection, resolved);
        return resolved;
    }

    public static void renderLimbCosmetics(MatrixStack matrices, VertexConsumerProvider consumers,
                                           PlayerEntityRenderState state, PlayerEntityModel playerModel, int light) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || state.spectator || state.invisibleToPlayer) return;
        boolean local = state.id == client.player.getId();
        if (local ? PREVIEW.get() == null && client.options.getPerspective().isFirstPerson() : PREVIEW.get() != null) return;
        PlayerEntity owner = local ? client.player : resolvePlayerCached(client, state.id);
        if (owner == null || (!local && !cachedRemoteAllowed)) return;
        float movement = movement(owner);
        boolean slim = state.skinTextures != null && state.skinTextures.model()
                == net.minecraft.entity.player.PlayerSkinType.SLIM;
        for (CosmeticsState.CosmeticType type : LIMB_COSMETIC_TYPES) {
            String selection = cosmeticSelection(owner, local, type);
            renderLimbSelection(matrices, consumers, light, playerModel, selection, slim, state.limbSwingAnimationProgress, movement);
        }
        for (CosmeticsState.CosmeticType type : EXTRA_ATTACHMENT_TYPES) {
            String selection = cosmeticSelection(owner, local, type);
            renderExtraAttachment(matrices, consumers, light, playerModel, selection, movement);
        }
        String jacketSelection = cosmeticSelection(owner, local, CosmeticsState.CosmeticType.JACKET);
        renderJacketSelection(matrices, consumers, light, playerModel, jacketSelection, slim, state, movement);
        if (PREVIEW.get() != null) {
            for (CosmeticsState.CosmeticType type : PREVIEW_WORLD_TYPES) {
                CosmeticsState.CosmeticEntry entry = resolve(previewSelection(type));
                if (entry == null) continue;
                BlockbenchWingModel cosmetic = model(entry);
                if (cosmetic == null) continue;
                matrices.push();
                try {
                    previewWorldAttachment(matrices, entry, cosmetic);
                    cosmetic.animate("idle", animationTime());
                    cosmetic.render(matrices, consumers, light, STATIC_POSE, matrices.peek());
                } finally { matrices.pop(); }
            }
        }
    }

    private static String cosmeticSelection(PlayerEntity owner, boolean local, CosmeticsState.CosmeticType type) {
        if (!local) {
            if (Theme.getInstance().hidesOtherCosmetic(type)) return null;
            return CosmeticsSyncService.getInstance().selectionFor(owner.getUuid(), type);
        }
        return PREVIEW.get() == null ? CosmeticsState.getInstance().equippedSelection(type) : previewSelection(type);
    }

    private static void renderExtraAttachment(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                                               PlayerEntityModel playerModel, String selection, float movement) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry == null) return;
        BlockbenchWingModel cosmetic = model(entry);
        if (cosmetic == null) return;
        long started = PROFILE_RENDER_COSTS ? System.nanoTime() : 0L;
        matrices.push();
        try {
            if (entry.type() == CosmeticsState.CosmeticType.HALO) playerModel.head.applyTransform(matrices);
            else playerModel.body.applyTransform(matrices);
            float y = switch (entry.type()) {
                case HALO -> -.5F;
                case TAIL -> .65F;
                case NECK -> 0.0F;
                case AURA -> 0.0F;
                default -> .22F;
            };
            float z = entry.type() == CosmeticsState.CosmeticType.TAIL || entry.type() == CosmeticsState.CosmeticType.BACK ? .15F : 0;
            cosmetic.transformToAttachment(matrices, 0, y, z, 1, true, 0);
            cosmetic.animateMovement(animationTime(), movement);
            cosmetic.render(matrices, consumers, light, STATIC_POSE, matrices.peek());
            if (isPreviewHighlighted(selection)) cosmetic.renderOutline(matrices, consumers, STATIC_POSE, 0xFF66EE87);
        } finally { matrices.pop(); }
        if (PROFILE_RENDER_COSTS) recordRenderCost(entry.name(), started);
    }

    private static net.minecraft.client.world.ClientWorld companionWorld;
    private static java.util.UUID companionOwner;
    private static final PetMotion LOCAL_PET = new PetMotion();
    private static final CosmeticTrail LOCAL_TRAIL = new CosmeticTrail();
    private static final CompanionClock COMPANION_CLOCK = new CompanionClock();
    private static final ArrayList<TrailStamp> VISIBLE_TRAIL_STAMPS = new ArrayList<>(32);
    private static final Comparator<TrailStamp> TRAIL_DEPTH_ORDER = (a, b) -> Double.compare(b.depth, a.depth);

    static void previewWorldAttachment(MatrixStack matrices, CosmeticsState.CosmeticEntry entry,
                                               BlockbenchWingModel model) {
        if (entry.type() == CosmeticsState.CosmeticType.PET) {
            model.transformToAttachment(matrices, PET_SIDE, 1.47F - hoverHeight(entry), PET_BEHIND, 1, true, 0);
        } else {
            TrailMotion motion = TrailMotion.of(entry);
            model.transformToAttachment(matrices, 0, 1.5F - motion.height(), TRAIL_BEHIND, motion.scale, true, 0);
        }
    }

    public static void renderWorldCosmetics(MatrixStack matrices, VertexConsumerProvider consumers,
                                            net.minecraft.client.render.Camera camera, float tickDelta) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) {
            companionWorld = null; LOCAL_PET.reset(); LOCAL_TRAIL.reset();
            return;
        }
        var player = client.player;
        if (companionWorld != client.world || !player.getUuid().equals(companionOwner)) {
            companionWorld = client.world; companionOwner = player.getUuid();
            LOCAL_PET.reset(); LOCAL_TRAIL.reset(); COMPANION_CLOCK.reset();
        }
        if (PREVIEW.get() != null) return;
        boolean paused = client.isPaused();
        double dt = COMPANION_CLOCK.advance(System.nanoTime(), paused);
        double time = COMPANION_CLOCK.seconds();
        for (PlayerRenderContext context : PLAYER_CONTEXTS.values()) {
            PlayerEntity owner = context.player;
            if (context.frame != worldFrame || !context.allowed || owner == player || owner.isSpectator() || owner.isInvisibleTo(player)) {
                context.trail = null;
                continue;
            }
            var trail = owner.squaredDistanceTo(player) <= 32 * 32
                    ? resolve(cosmeticSelection(owner, false, CosmeticsState.CosmeticType.TRAIL)) : null;
            if (trail == null) context.trail = null;
            else {
                if (context.trail == null) context.trail = new CosmeticTrail();
                context.trail.update(owner, trail, tickDelta, time, paused, false, cameraX, cameraY, cameraZ);
            }
            var remote = resolve(cosmeticSelection(owner, false, CosmeticsState.CosmeticType.PET));
            if (remote == null || remote.type() != CosmeticsState.CosmeticType.PET) {
                context.pet = null;
                continue;
            }
            if (context.pet == null) context.pet = new PetMotion();
            PetMotion motion = context.pet;
            motion.update(owner, remote, tickDelta, dt, worldFrame);
            renderWorldSelection(matrices, consumers, camera, remote, motion.position, motion.yaw, 1, motion.walkWeight,
                    effectiveAnimationTime(context.distanceSq, time), CosmeticsLod.detailThreshold(context.distanceSq));
        }
        if (player.isSpectator() || player.isInvisible()) {
            LOCAL_PET.reset(); LOCAL_TRAIL.reset();
            return;
        }
        CosmeticsState settings = CosmeticsState.getInstance();
        boolean hidePet = Theme.getInstance().hideMyPets.isValue() && client.options.getPerspective().isFirstPerson();
        CosmeticsState.CosmeticEntry pet = hidePet ? null : resolve(settings.equippedSelection(CosmeticsState.CosmeticType.PET));
        CosmeticsState.CosmeticEntry trail = resolve(settings.equippedSelection(CosmeticsState.CosmeticType.TRAIL));
        if (pet != null) {
            LOCAL_PET.update(player, pet, tickDelta, dt, worldFrame);
            renderWorldSelection(matrices, consumers, camera, pet, LOCAL_PET.position, LOCAL_PET.yaw, 1, LOCAL_PET.walkWeight, time, 0);
        } else LOCAL_PET.reset();
        LOCAL_TRAIL.update(player, trail, tickDelta, time, paused, true, cameraX, cameraY, cameraZ);
    }

    public static void drawTrails(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (context.matrices() != null) {
            renderWorldCosmetics(context.matrices(), WORLD, client.gameRenderer.getCamera(), frameTickDelta);
        }
        CosmeticsGpuRenderer.draw(false);
        WORLD.draw();
        if (context.matrices() == null || client.world != companionWorld) return;
        VISIBLE_TRAIL_STAMPS.clear();
        try {
            collectTrail(LOCAL_TRAIL);
            for (PlayerRenderContext owner : PLAYER_CONTEXTS.values()) {
                if (owner.frame == worldFrame && owner.allowed && owner.trail != null) collectTrail(owner.trail);
            }
            VISIBLE_TRAIL_STAMPS.sort(TRAIL_DEPTH_ORDER);
            for (TrailStamp stamp : VISIBLE_TRAIL_STAMPS) {
                renderWorldModel(context.matrices(), trailBuffers, client.gameRenderer.getCamera(), stamp.entry, stamp.model,
                        stamp.position, stamp.dy, stamp.yaw, stamp.scale, 0, COMPANION_CLOCK.seconds() + stamp.born * .53,
                        0, stamp.variant, stamp.fade);
            }
            CosmeticsGpuRenderer.draw(true);
            trailBuffers.draw();
        } finally {
            VISIBLE_TRAIL_STAMPS.clear();
        }
    }

    private static void collectTrail(CosmeticTrail owner) {
        var trail = owner.visibleEntry();
        if (trail == null) return;
        BlockbenchWingModel cosmetic = model(trail);
        if (cosmetic != null) {
            owner.collect(cosmetic, COMPANION_CLOCK.seconds(),
                    MinecraftClient.getInstance().gameRenderer.getCamera().getCameraPos(), VISIBLE_TRAIL_STAMPS);
        }
    }

    private static void renderWorldSelection(MatrixStack matrices, VertexConsumerProvider consumers,
                                              net.minecraft.client.render.Camera camera, CosmeticsState.CosmeticEntry entry,
                                              Vec3d position, float yaw, float scale, float movement,
                                              double time, float detailThreshold) {
        BlockbenchWingModel cosmetic = model(entry);
        if (cosmetic == null || (PREVIEW.get() == null && !visibleWorld(position.x, position.y, position.z,
                cosmetic.cullingRadius(scale)))) return;
        renderWorldModel(matrices, consumers, camera, entry, cosmetic, position, 0, yaw,
                scale, movement, time, detailThreshold, 0, 1);
    }

    private static void renderWorldModel(MatrixStack matrices, VertexConsumerProvider consumers,
                                         net.minecraft.client.render.Camera camera, CosmeticsState.CosmeticEntry entry,
                                         BlockbenchWingModel cosmetic, Vec3d position, double dy, float yaw, float scale,
                                         float movement, double time, float detailThreshold, int variant, float fade) {
        var cameraPosition = camera.getCameraPos();
        long started = PROFILE_RENDER_COSTS ? System.nanoTime() : 0L;
        matrices.push();
        try {
            matrices.translate(position.x - cameraPosition.x, position.y + dy - cameraPosition.y, position.z - cameraPosition.z);
            cosmetic.transformToAttachment(matrices, 0, 0, 0, scale, false, 180 - yaw);
            cosmetic.animateMovement(time, movement);
            TRAIL_LIGHT_POS.set(position.x, position.y + dy, position.z);
            int light = net.minecraft.client.render.WorldRenderer.getLightmapCoordinates(MinecraftClient.getInstance().world,
                    TRAIL_LIGHT_POS);
            if (entry.type() == CosmeticsState.CosmeticType.TRAIL) cosmetic.renderTrailStamp(matrices, consumers, light, variant, fade);
            else cosmetic.render(matrices, consumers, light, STATIC_POSE, matrices.peek(), detailThreshold);
        } finally {
            matrices.pop();
            if (PROFILE_RENDER_COSTS) recordRenderCost(entry.name(), started);
        }
    }

    private static void renderLimbSelection(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                                            PlayerEntityModel playerModel, String selection, boolean slim, float limbFrequency, float movement) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry == null) return;
        BlockbenchWingModel cosmetic = model(entry);
        if (cosmetic == null) return;
        boolean boots = entry.type() == CosmeticsState.CosmeticType.BOOTS;
        long started = PROFILE_RENDER_COSTS ? System.nanoTime() : 0L;
        if (boots) cosmetic.animateStride(animationTime(), movement, limbFrequency);
        else cosmetic.animateMovement(animationTime(), movement);
        renderAttachedLimb(matrices, consumers, light, cosmetic,
                boots ? playerModel.rightLeg : playerModel.rightArm, boots ? "right_leg_attachment" : "right_arm_attachment", !boots && slim);
        renderAttachedLimb(matrices, consumers, light, cosmetic,
                boots ? playerModel.leftLeg : playerModel.leftArm, boots ? "left_leg_attachment" : "left_arm_attachment", !boots && slim);
        if (PROFILE_RENDER_COSTS) recordRenderCost(entry.name(), started);
    }

    private static void renderJacketSelection(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                                              PlayerEntityModel playerModel, String selection, boolean slim, PlayerEntityRenderState state, float movement) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry == null || entry.type() != CosmeticsState.CosmeticType.JACKET) return;
        BlockbenchWingModel cosmetic = model(entry);
        if (cosmetic == null) return;
        long started = PROFILE_RENDER_COSTS ? System.nanoTime() : 0L;
        cosmetic.animateJacket(animationTime(), movement, state.limbSwingAnimationProgress, state.isInSneakingPose);
        matrices.push();
        try {
            playerModel.body.applyTransform(matrices);
            cosmetic.renderBodyAttachment("body_attachment", matrices, consumers, light);
        } finally {
            matrices.pop();
        }
        renderAttachedLimb(matrices, consumers, light, cosmetic, playerModel.rightArm, "right_arm_attachment", slim);
        renderAttachedLimb(matrices, consumers, light, cosmetic, playerModel.leftArm, "left_arm_attachment", slim);
        if (PROFILE_RENDER_COSTS) recordRenderCost(entry.name(), started);
    }

    private static final CosmeticsState.CosmeticType[] ARM_TYPES = {
            CosmeticsState.CosmeticType.GLOVES, CosmeticsState.CosmeticType.HAND_EFFECT, CosmeticsState.CosmeticType.JACKET};

    public static void renderFirstPersonArm(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                                            net.minecraft.client.model.ModelPart arm, boolean right) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.player.isInvisible() || client.player.isSpectator()) return;
        boolean slim = client.player.getSkin().model() == net.minecraft.entity.player.PlayerSkinType.SLIM;
        CosmeticsState settings = CosmeticsState.getInstance();
        for (CosmeticsState.CosmeticType type : ARM_TYPES) {
            CosmeticsState.CosmeticEntry entry = resolve(settings.equippedSelection(type));
            if (entry == null) continue;
            BlockbenchWingModel cosmetic = model(entry);
            if (cosmetic == null) continue;
            cosmetic.animateMovement(animationTime(), localMovement());
            renderAttachedLimb(matrices, consumers, light, cosmetic, arm,
                    right ? "right_arm_attachment" : "left_arm_attachment", slim);
        }
    }

    static void renderAttachedLimb(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                                           BlockbenchWingModel cosmetic, net.minecraft.client.model.ModelPart part,
                                           String marker, boolean slim) {
        matrices.push();
        try {
            part.applyTransform(matrices);
            cosmetic.renderLimb(marker, matrices, consumers, light, slim);
        } finally {
            matrices.pop();
        }
    }

    public static void renderPreview(String selection, float alpha, Runnable renderer) {
        renderPreview(selection, alpha, 0.0F, renderer);
    }

    public static void renderPreview(String selection, float alpha, float bodyYaw, Runnable renderer) {
        renderPreview(selection, alpha, bodyYaw, true, false, null, renderer);
    }

    public static void renderPreview(String selection, float alpha, float bodyYaw,
                                     boolean hideEquipped, boolean highlight,
                                     ItemStack heldItem, Runnable renderer) {
        PreviewOptions previous = PREVIEW.get();
        PREVIEW.set(new PreviewOptions(selection, Math.max(0.0F, Math.min(1.0F, alpha)),
                bodyYaw, hideEquipped, highlight, heldItem == null ? null : heldItem.copy()));
        try {
            renderer.run();
        } finally {
            if (previous == null) PREVIEW.remove();
            else PREVIEW.set(previous);
        }
    }

    public static float previewAlpha() {
        PreviewOptions preview = PREVIEW.get();
        return preview == null ? 1.0F : preview.alpha;
    }

    public static Float previewBodyYaw() {
        PreviewOptions preview = PREVIEW.get();
        return preview == null ? null : preview.bodyYaw;
    }

    private static String previewSelection(CosmeticsState.CosmeticType slot) {
        PreviewOptions preview = PREVIEW.get();
        if (preview == null) return null;
        CosmeticsState.CosmeticEntry selected = resolve(preview.selection);
        if (selected != null && selected.type() == slot) return selected.name();
        if (preview.hideEquipped) return null;
        CosmeticsState equipped = CosmeticsState.getInstance();
        return equipped.equippedSelection(slot);
    }

    private static boolean isPreviewHighlighted(String selection) {
        PreviewOptions preview = PREVIEW.get();
        return preview != null && preview.highlight && selection != null
                && selection.equalsIgnoreCase(preview.selection);
    }

    public static boolean applyPreviewRenderState(AbstractClientPlayerEntity player,
                                                PlayerEntityRenderState state) {
        PreviewOptions preview = PREVIEW.get();
        MinecraftClient client = MinecraftClient.getInstance();
        if (preview == null || client == null || player != client.player || preview.heldItem == null) return false;
        state.bodyYaw = 180.0F;
        float idleTime = previewIdleTime();
        state.age = idleTime * 20.0F;
        state.relativeHeadYaw = (float) Math.sin(idleTime * 0.7F) * 3.0F;
        state.pitch = (float) Math.sin(idleTime * 0.9F) * 1.4F;
        state.pose = net.minecraft.entity.EntityPose.STANDING;
        state.limbSwingAnimationProgress = 0.0F;
        state.limbSwingAmplitude = 0.0F;
        state.leaningPitch = 0.0F;
        state.isInSneakingPose = false;
        state.isGliding = false;
        state.isSwimming = false;
        state.hasVehicle = false;
        state.rightHandItemState.clear();
        state.leftHandItemState.clear();
        state.rightArmPose = BipedEntityModel.ArmPose.EMPTY;
        state.leftArmPose = BipedEntityModel.ArmPose.EMPTY;
        state.isUsingItem = false;
        state.itemUseTime = 0;
        state.handSwingProgress = 0.0F;
        state.spyglassState.clear();
        boolean leftHanded = state.mainArm == Arm.LEFT;
        client.getItemModelManager().updateForLivingEntity(state.getMainHandItemState(),
                preview.heldItem, leftHanded ? net.minecraft.item.ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                        : net.minecraft.item.ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, player);
        if (!preview.heldItem.isEmpty()) {
            if (leftHanded) state.leftArmPose = BipedEntityModel.ArmPose.ITEM;
            else state.rightArmPose = BipedEntityModel.ArmPose.ITEM;
        }
        return true;
    }

    public static boolean renderCatalogModel(DrawContext context, String selection,
                                             float x, float y, float width, float height,
                                             float alpha, long frameId) {
        if (CosmeticsState.isCape(selection)) {

            Identifier texture = capePreviewTextureIfReady(selection);
            if (texture == null) return false;
            int drawHeight = Math.max(1, Math.round(height * 0.88F));
            int drawWidth = Math.max(1, Math.round(drawHeight * (10.0F / 16.0F)));
            int drawX = Math.round(x + (width - drawWidth) * 0.5F);
            int drawY = Math.round(y + (height - drawHeight) * 0.5F);
            int color = ((int) (Math.max(0.0F, Math.min(1.0F, alpha)) * 255.0F) << 24)
                    | 0x00FFFFFF;

            context.drawTexture(net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED,
                    texture, drawX, drawY, 4.0F, 4.0F, drawWidth, drawHeight,
                    40, 64, 256, 128, color);
            return true;
        }

        if (width <= 1.0F || height <= 1.0F) return false;
        int x1 = Math.round(x);
        int y1 = Math.round(y);
        int x2 = Math.round(x + width);
        int y2 = Math.round(y + height);
        double seconds = CosmeticCatalogAnimation.now();
        long phase = CosmeticCatalogAnimation.frame(selection, seconds);
        CosmeticGuiElementState preview = new CosmeticGuiElementState(
                selection, x1, y1, x2, y2,
                alpha, frameId, phase, new Matrix3x2f(context.getMatrices()), context.scissorStack.peekLast());
        if (!preview.isVisible()) return true;
        ((DrawContextStateAccessor) (Object) context).phaze$getGuiRenderState().addSpecialElement(preview);
        if (previewAssetKey(selection) != null && !hasCachedCatalogThumbnail(selection)) {
            vorga.phazeclient.api.system.animation.FrameRepaint.at(
                    (frameId + 1) * CosmeticCatalogAnimation.BUDGET_NANOS);
        }
        return true;
    }

    public static long catalogAnimationFrame() {
        return CosmeticCatalogAnimation.frame(CosmeticCatalogAnimation.now());
    }

    public static boolean hasCachedCatalogThumbnail(String selection) {
        return CosmeticGuiElementRenderer.hasCachedThumbnail(selection);
    }

    static boolean renderCatalogMannequin(String selection, MatrixStack matrices,
                                         VertexConsumerProvider consumers, float width, float height,
                                         double animationSeconds) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        BlockbenchWingModel cosmetic = entry == null ? null : modelIfReady(entry);
        if (cosmetic == null) return false;
        return CosmeticMannequin.render(entry, cosmetic, matrices, consumers, width, height, animationSeconds);
    }

    public static VertexConsumerProvider.Immediate previewVertexConsumers() {
        return PREVIEW_VERTEX_CONSUMERS.get().consumers;
    }

    public static void flushPreviewVertexConsumers() {
        PREVIEW_VERTEX_CONSUMERS.get().consumers.draw();
    }

    private static final class PreviewVertexConsumers {
        private static final int BUFFER_SIZE = 1 << 20;
        private final BufferAllocator allocator = new BufferAllocator(BUFFER_SIZE);
        private final VertexConsumerProvider.Immediate consumers = VertexConsumerProvider.immediate(allocator);
    }

    private static final ThreadLocal<PreviewVertexConsumers> PREVIEW_VERTEX_CONSUMERS = ThreadLocal.withInitial(PreviewVertexConsumers::new);
    public static boolean renderCatalogModel(DrawContext context, String selection, float x, float y, float width, float height, float alpha) {
        return renderCatalogModel(context, selection, x, y, width, height, alpha,
                System.nanoTime() / CosmeticCatalogAnimation.BUDGET_NANOS);
    }
    static BlockbenchWingModel thumbnailModel(String selection) {
        var entry = resolve(selection);
        return entry == null ? null : modelIfReady(entry);
    }
    static Object previewOutfit(CosmeticPreviewOutfit outfit, String selection, boolean hideEquipped) {
        return outfit.key(MODELS, resolve(selection), hideEquipped ? Map.of() : CosmeticsState.getInstance().outfit());
    }

    static Object previewAssetKey(String selection) { return thumbnailModel(selection); }
    private static long assetRevision;
    public static long previewAssetRevision() { return assetRevision; }
    private static float previewIdleTime() {
        return (float) previewAnimationSeconds();
    }

    private static double animationTime() {
        if (PREVIEW.get() != null) return previewAnimationSeconds();
        return worldFrameActive ? frameAnimationTime
                : (System.nanoTime() - ANIMATION_EPOCH_NANOS) / 1_000_000_000.0D;
    }

    public static double previewAnimationSeconds() {
        MinecraftClient client = MinecraftClient.getInstance();
        return client == null || client.player == null ? 0
                : (client.player.age + (double) client.getRenderTickCounter().getTickProgress(false)) / 20.0;
    }

    static double previewSeconds(long now) { return now * 1.0e-9; }
    public static boolean isRenderingPreview() {
        return CosmeticMannequin.isRendering() || PREVIEW.get() != null;
    }

    private static void recordRenderCost(String selection, long started) {
        RenderCostCounter counter = RENDER_COSTS.computeIfAbsent(selection,
                ignored -> new RenderCostCounter());
        counter.calls.increment();
        counter.totalNanos.add(System.nanoTime() - started);
    }

    public static void resetRenderCosts() {
        if (PROFILE_RENDER_COSTS) RENDER_COSTS.clear();
    }

    public static Map<String, RenderCost> renderCostSnapshot() {
        if (!PROFILE_RENDER_COSTS) return Map.of();
        Map<String, RenderCost> snapshot = new HashMap<>();
        RENDER_COSTS.forEach((id, counter) -> snapshot.put(id,
                new RenderCost(counter.calls.sum(), counter.totalNanos.sum())));
        return Map.copyOf(snapshot);
    }

    private static String previewCapeSelection() {
        PreviewOptions preview = PREVIEW.get();
        return preview != null && CosmeticsState.isCape(preview.selection) ? preview.selection : null;
    }

    public static String capeSelectionFor(PlayerEntityRenderState state) { return previewCapeSelection(); }
    public static String capeSelectionFor(PlayerEntity player) { return previewCapeSelection(); }

    public static synchronized Identifier capeTexture(String selection) {
        return capeTextureIfReady(selection, true);
    }

    public static Identifier capePreviewTexture(String selection) {
        return capePreviewTextureIfReady(selection);
    }

    public static synchronized Identifier capePreviewTextureIfReady(String selection) {
        return capeTextureIfReady(selection, false);
    }

    private static Identifier capeTextureIfReady(String selection, boolean animated) {
        Path file = CosmeticsState.getInstance().capeFile(selection);
        if (file == null) return null;
        CosmeticCape cached = CAPES.get(file);
        if (cached != null) return cached.textureAt(System.nanoTime(), animated);
        requestCapeWarmup(selection);
        return null;
    }

    public static boolean isCatalogModelReady(String selection) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        return entry != null && modelIfReady(entry) != null;
    }

    private static synchronized BlockbenchWingModel modelIfReady(CosmeticsState.CosmeticEntry entry) {
        BlockbenchWingModel cached = MODELS.get(entry.name());
        if (cached == null && catalogPrewarmActive) requestModel(entry, false);
        return cached;
    }

    private static synchronized BlockbenchWingModel model(CosmeticsState.CosmeticEntry entry) {
        if (isRenderingPreview()) return modelIfReady(entry);
        BlockbenchWingModel cached = MODELS.get(entry.name());
        if (cached == null) requestModel(entry, true);
        return cached;
    }

    public static synchronized void prewarmCatalog(List<String> selections) {
        catalogPrewarmActive = true;
        ENTRIES.clear();
        CosmeticsState state = CosmeticsState.getInstance();
        if (MODELS.refresh(state::isAvailable)) assetRevision++;
        for (String selection : selections) {
            if (CosmeticsState.isCape(selection)) requestCapeWarmup(selection);
            else {
                var entry = resolve(selection);
                // Even cached IDs need a metadata check after refreshing the directory.
                if (entry != null) requestModel(entry, false);
            }
        }
        for (String cape : state.capeSelections()) requestCapeWarmup(cape);
    }

    public static synchronized void requestModelWarmup(String selection) {
        if (!catalogPrewarmActive) return;
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry != null && MODELS.get(entry.name()) == null) requestModel(entry, false);
    }

    private static void requestModel(CosmeticsState.CosmeticEntry entry, boolean visible) {
        String id = entry.name();
        if (MODELS.failed(id) || (visible ? PREWARMED.promote(id) : PREWARMED.contains(id))) return;
        var installed = MODELS.version(id);
        PREWARMED.request(id, () -> prepareModel(entry, installed), visible);
    }

    private static PreparedModel prepareModel(CosmeticsState.CosmeticEntry entry, CosmeticModelCache.Version installed) {
        BlockbenchWingModel decoded = null;
        try {
            var version = CosmeticModelCache.Version.read(entry);
            if (version.equals(installed)) return null;
            decoded = BlockbenchWingModel.load(entry.file(), entry.textureVariant(), entry.type(), entry.attachmentGroup());
            if (!version.equals(CosmeticModelCache.Version.read(entry))) {
                decoded.discardDecoded();
                return null; // File changed mid-read. A later request can retry.
            }
            return new PreparedModel(entry.name(), version, decoded);
        } catch (java.io.IOException | RuntimeException failure) {
            if (decoded != null) decoded.discardDecoded();
            LOG.warn("Failed to prepare cosmetic {} from {}", entry.name(), entry.file(), failure);
            return new PreparedModel(entry.name(), null, null);
        }
    }

    public static synchronized void requestCapeWarmup(String selection) {
        if (!catalogPrewarmActive) return;
        Path file = CosmeticsState.getInstance().capeFile(selection);
        if (file == null) return;
        CosmeticCape cached = CAPES.get(file);
        if (!REQUESTED_CAPES.add(file)) return;
        PREWARMED.request(file, () -> {
            try {
                if (cached != null && Files.getLastModifiedTime(file).toMillis() == cached.stamp) return null;
                return new PreparedCape(new CosmeticCape(file));
            } catch (java.io.IOException | RuntimeException error) {
                LOG.error("Failed to prepare cape {}", file, error);
                return null;
            }
        });
    }

    public static synchronized int uploadPrewarmed(int budget) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (budget <= 0 || client == null || worldFrameActive) return 0;
        int uploaded = 0;
        for (PreparedAsset asset : PREWARMED.takeReady(budget)) {
            boolean installed = false;
            try {
                if (asset instanceof PreparedModel prepared) {
                    if (prepared.model == null) {
                        MODELS.fail(prepared.id);
                        continue;
                    }
                    var entry = prepared.version.entry();
                    if (!entry.equals(CosmeticsState.getInstance().catalogEntry(prepared.id))) continue;
                    // A catalog thumbnail can wait many frames behind other uploads. Revalidate it in the UI.
                    if (catalogPrewarmActive && !prepared.version.equals(CosmeticModelCache.Version.read(entry))) continue;
                    prepared.model.registerTextures(Integer.toUnsignedString(entry.hashCode(), 16));
                    installed = true;
                    if (MODELS.install(prepared.version, prepared.model)) assetRevision++;
                } else if (asset instanceof PreparedCape prepared) {
                    CosmeticCape cape = prepared.cape;
                    if (Files.getLastModifiedTime(cape.file).toMillis() != cape.stamp) continue;
                    cape.upload(client);
                    CosmeticCape old = CAPES.put(cape.file, cape);
                    installed = true;
                    assetRevision++;
                    if (old != null) old.close();
                }
                installed = true;
                uploaded++;
            } catch (java.io.IOException | RuntimeException error) {
                if (!installed && asset instanceof PreparedModel prepared) MODELS.fail(prepared.id);
                LOG.error("Failed to upload prewarmed cosmetic {}", asset, error);
            } finally {
                if (!installed) {
                    if (asset instanceof PreparedModel prepared && prepared.model != null) prepared.model.close();
                    else asset.close();
                }
            }
        }
        return uploaded;
    }

    public static synchronized void discardPrewarmed() {
        catalogPrewarmActive = false;
        REQUESTED_CAPES.clear();
        PREWARMED.discard(true);
    }

    private sealed interface PreparedAsset extends AutoCloseable {
        @Override void close();
    }

    private record PreparedModel(String id, CosmeticModelCache.Version version, BlockbenchWingModel model) implements PreparedAsset {
        @Override public void close() { if (model != null) model.discardDecoded(); }
    }

    private record PreparedCape(CosmeticCape cape) implements PreparedAsset {
        @Override public void close() { cape.close(); }
    }

    private record PreviewOptions(String selection, float alpha, float bodyYaw,
                                  boolean hideEquipped, boolean highlight, ItemStack heldItem) { }

    public record RenderCost(long calls, long totalNanos) { }

    private static final class RenderCostCounter {
        private final LongAdder calls = new LongAdder();
        private final LongAdder totalNanos = new LongAdder();
    }
}
