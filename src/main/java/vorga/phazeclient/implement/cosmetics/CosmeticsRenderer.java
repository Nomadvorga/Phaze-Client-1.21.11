package vorga.phazeclient.implement.cosmetics;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import vorga.phazeclient.implement.features.modules.client.Theme;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import org.joml.Matrix3x2f;
import vorga.phazeclient.mixins.DrawContextStateAccessor;
import net.minecraft.util.Arm;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;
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

public final class CosmeticsRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeCosmetics");
    private static final Map<String, CachedModel> MODELS = new HashMap<>();
    private static final Map<String, CosmeticsState.CosmeticEntry> ENTRIES = new ConcurrentHashMap<>();
    private static final double REMOTE_CUTOFF_DISTANCE_SQ = 64.0D * 64.0D;
    private static final float WING_IDLE_AMPLITUDE = 5.5F;
    private static final double ANIMATION_LOD_NEAR_DISTANCE_SQ = 16.0D * 16.0D;
    private static final float PET_SIDE = .85F, PET_BEHIND = .45F;
    private static final double PET_RADIUS = Math.hypot(PET_SIDE, PET_BEHIND);
    private static final float TRAIL_BEHIND = .18F;
    private static final CosmeticsWorldBatch WORLD = new CosmeticsWorldBatch();
    private static final CosmeticsWorldBatch trailBuffers = new CosmeticsWorldBatch(true);

    public static VertexConsumerProvider worldConsumers() {
        return worldFrameActive && !vorga.phazeclient.api.system.render.IrisCompat.isShadowPass() ? WORLD : null;
    }

    private enum TrailMotion {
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
    private static final Set<String> FAILED_MODELS = ConcurrentHashMap.newKeySet();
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
    private static volatile long catalogGeneration;
    private static final Set<Object> REQUESTED = new java.util.HashSet<>();

    static {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(
                client -> releaseRenderBuffers());
    }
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

    public static synchronized void releaseRenderBuffers() {
        discardPrewarmed();
        MODELS.values().forEach(cached -> cached.model.close());
        MODELS.clear();
        ENTRIES.clear();
        FAILED_MODELS.clear();
        CAPES.values().forEach(CosmeticCape::close);
        CAPES.clear();
        CosmeticsGpuRenderer.clear();
        WORLD.clear();
        trailBuffers.clear();
        assetRevision++;
        PLAYER_CONTEXTS.clear();
        contextWorld = null;
        companionWorld = null;
        LOCAL_PET.reset();
        LOCAL_TRAIL.reset();
        worldFrameActive = false;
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
        private TrailState trail;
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

    private static float wingCenterY(CosmeticsState.CosmeticEntry entry) {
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
    private static final TrailState LOCAL_TRAIL = new TrailState();
    private static long companionFrame;
    private static double companionTime;
    private static final class TrailState {
        CosmeticsState.CosmeticEntry active;
        Vec3d lastPosition;
        boolean leftStep;
        final java.util.ArrayDeque<TrailStamp> stamps = new java.util.ArrayDeque<>();

        void reset() {
            active = null;
            lastPosition = null;
            stamps.clear();
            leftStep = false;
        }
    }
    private static final ArrayList<TrailStamp> VISIBLE_TRAIL_STAMPS = new ArrayList<>(32);
    private static final Comparator<TrailStamp> TRAIL_DEPTH_ORDER = (a, b) -> Double.compare(b.depth, a.depth);
    private static final class TrailStamp {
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

    private static final class PetMotion {
        private Vec3d position;
        private Vec3d lastCenter;
        private CosmeticsState.CosmeticEntry active;
        private float yaw, walkWeight;
        private int groundTick;
        private double groundY;
        private long lastFrame;

        void reset() {
            position = null;
            lastCenter = null;
            active = null;
            walkWeight = 0;
        }

        void update(PlayerEntity owner, CosmeticsState.CosmeticEntry pet, float tickDelta, double dt) {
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
    }

    private static float hoverHeight(CosmeticsState.CosmeticEntry entry) {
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

    private static void previewWorldAttachment(MatrixStack matrices, CosmeticsState.CosmeticEntry entry,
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
            LOCAL_PET.reset(); LOCAL_TRAIL.reset(); companionFrame = 0;
        }
        if (PREVIEW.get() != null) return;
        long now = System.nanoTime();
        double elapsed = companionFrame == 0 || client.isPaused() ? 0 : (now - companionFrame) / 1_000_000_000.0;
        double dt = Math.min(.1, elapsed);
        companionFrame = now;
        double time = companionTime += elapsed;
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
                if (context.trail == null) context.trail = new TrailState();
                updateTrail(context.trail, owner, trail, tickDelta, time, client.isPaused());
            }
            var remote = resolve(cosmeticSelection(owner, false, CosmeticsState.CosmeticType.PET));
            if (remote == null || remote.type() != CosmeticsState.CosmeticType.PET) {
                context.pet = null;
                continue;
            }
            if (context.pet == null) context.pet = new PetMotion();
            PetMotion motion = context.pet;
            motion.update(owner, remote, tickDelta, dt);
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
            LOCAL_PET.update(player, pet, tickDelta, dt);
            renderWorldSelection(matrices, consumers, camera, pet, LOCAL_PET.position, LOCAL_PET.yaw, 1, LOCAL_PET.walkWeight, time, 0);
        } else LOCAL_PET.reset();
        updateTrail(LOCAL_TRAIL, player, trail, tickDelta, time, client.isPaused());
    }

    private static void updateTrail(TrailState trailState, PlayerEntity player, CosmeticsState.CosmeticEntry trail,
                                    float tickDelta, double time, boolean paused) {
        if (trailState.active != trail) {
            trailState.reset();
            trailState.active = trail;
        }
        if (trail == null) return;
        var pos = player.getLerpedPos(tickDelta);
        float yaw = player.getYaw(tickDelta);
        TrailMotion motion = TrailMotion.of(trail);
        boolean footsteps = motion == TrailMotion.STEP;
        if (trailState.lastPosition == null || trailState.lastPosition.squaredDistanceTo(pos) > 64) {
            trailState.stamps.clear(); trailState.lastPosition = pos;
        }
        // Keep a continuous ribbon and alternating footsteps. Thin scattered particles in the distance.
        double interval = motion.interval;
        if (motion.spread > 0 && !footsteps && player != MinecraftClient.getInstance().player) {
            double distance = pos.squaredDistanceTo(cameraX, cameraY, cameraZ);
            if (distance > 24 * 24) interval *= 3;
            else if (distance > 14 * 14) interval *= 2;
        }
        if (!paused && (!footsteps || player.isOnGround())
                && trailState.lastPosition.squaredDistanceTo(pos) >= motion.spacing * motion.spacing
                && (trailState.stamps.isEmpty() || time - trailState.stamps.getLast().born >= interval)) {
            double dx = pos.x - trailState.lastPosition.x, dz = pos.z - trailState.lastPosition.z;
            if (dx * dx + dz * dz > .0025) yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            double heading = Math.toRadians(yaw);
            var random = java.util.concurrent.ThreadLocalRandom.current();
            double side = motion.spread == 0 ? 0 : random.nextDouble(-motion.spread, motion.spread);
            double height = motion.height();
            if (footsteps) {
                trailState.leftStep = !trailState.leftStep;
                side = trailState.leftStep ? -.12 : .12;
            } else {
                if (player.isInSneakingPose()) height -= .1;
                if (motion.spread > 0) height += random.nextDouble(-.07, .07);
            }
            double sin = Math.sin(heading), cos = Math.cos(heading);
            trailState.stamps.addLast(new TrailStamp(pos.add(sin * TRAIL_BEHIND + cos * side, height,
                    -cos * TRAIL_BEHIND + sin * side), yaw, time, random.nextInt()));
            trailState.lastPosition = pos;
        }
        while (!trailState.stamps.isEmpty() && trailState.stamps.getFirst().born <= time - motion.lifetime) trailState.stamps.removeFirst();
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
                        stamp.position, stamp.dy, stamp.yaw, stamp.scale, 0, companionTime + stamp.born * .53,
                        0, stamp.variant, stamp.fade);
            }
            CosmeticsGpuRenderer.draw(true);
            trailBuffers.draw();
        } finally {
            VISIBLE_TRAIL_STAMPS.clear();
        }
    }

    private static void collectTrail(TrailState trailState) {
        var trail = trailState.active;
        if (trail == null || trailState.stamps.isEmpty()) return;
        BlockbenchWingModel cosmetic = model(trail);
        if (cosmetic == null) return;

        TrailMotion motion = TrailMotion.of(trail);
        double time = companionTime;
        Vec3d cameraPosition = MinecraftClient.getInstance().gameRenderer.getCamera().getCameraPos();
        for (TrailStamp stamp : trailState.stamps) {
            float age = (float) ((time - stamp.born) / motion.lifetime);
            float fade = 1 - age * age * (3 - 2 * age);
            double dy = motion.lift * (motion == TrailMotion.FALL ? age * age : age);
            float scale = motion.scale * (motion.spread == 0 ? 1 : .62F + .38F * fade);
            if (!visibleWorld(stamp.position.x, stamp.position.y + dy, stamp.position.z,
                    cosmetic.cullingRadius(scale))) continue;
            stamp.depth = cameraPosition.squaredDistanceTo(stamp.position.x, stamp.position.y + dy, stamp.position.z);
            stamp.scale = scale;
            stamp.fade = fade;
            stamp.dy = dy;
            stamp.entry = trail;
            stamp.model = cosmetic;
            VISIBLE_TRAIL_STAMPS.add(stamp);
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

    private static void renderAttachedLimb(MatrixStack matrices, VertexConsumerProvider consumers, int light,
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
        // A card's footer can be visible while its model is entirely outside the clip.
        // GuiRenderer discards that model; waiting for its thumbnail would repaint forever.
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

    private static PlayerEntityModel catalogMannequin;
    private static PlayerEntityRenderState catalogMannequinState;
    private static boolean catalogPreview;

    static boolean renderCatalogMannequin(String selection, MatrixStack matrices,
                                         VertexConsumerProvider consumers, float width, float height,
                                         double animationSeconds) {
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        BlockbenchWingModel cosmetic = entry == null ? null : modelIfReady(entry);
        if (cosmetic == null) return false;
        if (catalogMannequin == null) {
            catalogMannequin = new PlayerEntityModel(TexturedModelData.of(
                    PlayerEntityModel.getTexturedModelData(Dilation.NONE, false), 64, 64)
                    .createModel(), false);
            catalogMannequinState = new PlayerEntityRenderState();
        }
        PlayerEntityModel mannequin = catalogMannequin;
        float idleTime = (float) animationSeconds + (entry.name().hashCode() & 1023) * 0.013F;
        catalogMannequinState.age = idleTime * 20.0F;
        catalogMannequinState.relativeHeadYaw = (float) Math.sin(idleTime * 0.7F) * 2.0F;
        catalogMannequinState.pitch = (float) Math.sin(idleTime * 0.9F);
        mannequin.setAngles(catalogMannequinState);
        mannequin.rightArm.visible = mannequin.leftArm.visible = true;
        mannequin.rightLeg.visible = mannequin.leftLeg.visible = true;
        mannequin.rightPants.visible = mannequin.leftPants.visible = true;
        mannequin.rightArm.roll = .065F;
        mannequin.leftArm.roll = -.065F;
        mannequin.rightArm.yaw = mannequin.leftArm.yaw = 0;
        mannequin.rightLeg.roll = mannequin.leftLeg.roll = 0;
        switch (entry.type()) {
            case GLOVES, HAND_EFFECT -> {
                mannequin.rightArm.pitch = -.45F;
                mannequin.rightArm.yaw = -.18F;
                mannequin.rightArm.roll = .14F;
                mannequin.leftArm.pitch = -.22F;
                mannequin.leftArm.yaw = .10F;
                mannequin.leftArm.roll = -.14F;
            }
            case JACKET -> {
                mannequin.rightArm.pitch = mannequin.leftArm.pitch = -.10F;
                mannequin.rightArm.roll = .08F;
                mannequin.leftArm.roll = -.08F;
            }
            case BOOTS -> {
                mannequin.rightLeg.pitch = -.16F;
                mannequin.leftLeg.pitch = .14F;
            }
            default -> {
                mannequin.rightArm.pitch -= .08F;
                mannequin.leftArm.pitch -= .08F;
            }
        }
        CatalogFraming framing = catalogFraming(entry, cosmetic);
        float tilt = -framing.tiltX;
        float yaw = 180.0F - framing.yaw;
        Matrix4f rotation = new Matrix4f().scale(1, 1, -1).rotateX((float) Math.toRadians(tilt))
                .rotateY((float) Math.toRadians(yaw));
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        Vector3f corner = new Vector3f();
        for (int i = 0; i < 8; i++) {
            rotation.transformPosition((i & 1) == 0 ? framing.minX : framing.maxX,
                    (i & 2) == 0 ? framing.minY : framing.maxY,
                    (i & 4) == 0 ? framing.minZ : framing.maxZ, corner);
            minX = Math.min(minX, corner.x); maxX = Math.max(maxX, corner.x);
            minY = Math.min(minY, corner.y); maxY = Math.max(maxY, corner.y);
        }
        float scale = Math.min(width * framing.fill / (maxX - minX),
                height * framing.fill / (maxY - minY));
        boolean previousCatalogPreview = catalogPreview;
        catalogPreview = true;
        matrices.push();
        try {
            matrices.scale(scale, scale, -scale);
            matrices.translate(-(minX + maxX) * .5F, -(minY + maxY) * .5F, 0);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(tilt));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
            mannequin.render(matrices, consumers.getBuffer(mannequin.getLayer(
                    DefaultSkinHelper.getSteve().body().texturePath())), 0x00F000F0, OverlayTexture.DEFAULT_UV, -1);
            cosmetic.animate("idle", animationSeconds);
            renderCatalogCosmeticOnMannequin(matrices, consumers, mannequin, entry, cosmetic,
                    framing.targetY, framing.targetZ);
        } finally {
            catalogPreview = previousCatalogPreview;
            matrices.pop();
        }
        return true;
    }

    private static void renderCatalogCosmeticOnMannequin(MatrixStack matrices, VertexConsumerProvider consumers,
                                                         PlayerEntityModel mannequin,
                                                         CosmeticsState.CosmeticEntry entry,
                                                         BlockbenchWingModel cosmetic,
                                                         float targetY, float targetZ) {
        switch (entry.type()) {
            case HAT, HALO -> {
                matrices.push();
                try {
                    mannequin.head.applyTransform(matrices);
                    cosmetic.transformToAttachment(matrices, 0, -.5F, 0, 1, true, 0);
                    cosmetic.renderCatalog(matrices, consumers, 0x00F000F0, matrices.peek());
                } finally { matrices.pop(); }
            }
            case WING, TAIL, BACK, NECK, AURA -> {
                matrices.push();
                try {
                    mannequin.body.applyTransform(matrices);
                    cosmetic.transformToAttachment(matrices, 0, targetY, targetZ, 1, true, 0);
                    cosmetic.renderCatalog(matrices, consumers, 0x00F000F0, matrices.peek());
                } finally { matrices.pop(); }
            }
            case JACKET -> {
                matrices.push();
                try {
                    mannequin.body.applyTransform(matrices);
                    cosmetic.renderBodyAttachment("body_attachment", matrices, consumers, 0x00F000F0);
                } finally { matrices.pop(); }
                renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.rightArm, "right_arm_attachment", false);
                renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.leftArm, "left_arm_attachment", false);
            }
            case GLOVES, HAND_EFFECT -> {
                renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.rightArm, "right_arm_attachment", false);
                renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.leftArm, "left_arm_attachment", false);
            }
            case BOOTS -> {
                renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.rightLeg, "right_leg_attachment", false);
                renderAttachedLimb(matrices, consumers, 0x00F000F0, cosmetic, mannequin.leftLeg, "left_leg_attachment", false);
            }
            case PET, TRAIL -> {
                matrices.push();
                try {
                    previewWorldAttachment(matrices, entry, cosmetic);
                    cosmetic.renderCatalog(matrices, consumers, 0x00F000F0, matrices.peek());
                } finally { matrices.pop(); }
            }
        }
    }

    private static CatalogFraming catalogFraming(CosmeticsState.CosmeticEntry entry, BlockbenchWingModel cosmetic) {
        return switch (entry.type()) {
            case WING -> {
                float y = cosmetic.attachmentYForVisualCenter(wingCenterY(entry));
                float z = .14F + entry.attachmentDepthAdjustment();
                yield unionWithBounds(cosmetic.attachedBounds(y, z), -.50F, .50F, -.50F, 1.50F, -.30F, .30F,
                        -8, 0, .96F, y, z);
            }
            case HAT, HALO -> unionWithBounds(cosmetic.attachedBounds(-.5F, 0), -.50F, .50F, -.50F, .80F, -.30F, .30F,
                    -8, 150, .96F, -.5F, 0);
            case GLOVES -> new CatalogFraming(-.56F, .48F, -.08F, .86F, -.48F, .28F, -10, 148, .92F, 0, 0);
            case HAND_EFFECT -> new CatalogFraming(-.64F, .58F, -.14F, .96F, -.56F, .34F, -10, 148, .90F, 0, 0);
            case BOOTS -> new CatalogFraming(-.42F, .42F, .52F, 1.72F, -.44F, .34F, -10, 146, .92F, 0, 0);
            case JACKET -> new CatalogFraming(-.58F, .58F, -.44F, 1.18F, -.36F, .36F, -9, 156, .92F, 0, 0);
            case TAIL -> unionWithBounds(cosmetic.attachedBounds(.65F, .15F), -.42F, .42F, .14F, 1.28F, -.24F, .30F,
                    -10, 32, .88F, .65F, .15F);
            case NECK -> "shoulder_owl_pet".equalsIgnoreCase(entry.name())
                    ? unionWithBounds(cosmetic.attachedBounds(0, 0), -.45F, .38F, -.55F, .45F, -.30F, .28F, -8, 158, .90F, 0, 0)
                    : unionWithBounds(cosmetic.attachedBounds(0, 0), -.45F, .45F, -.48F, .85F, -.32F, .30F, -9, 154, .92F, 0, 0);
            case AURA -> unionWithBounds(cosmetic.attachedBounds(0, 0), -.50F, .50F, -.50F, 1.50F, -.30F, .30F,
                    -10, 152, .92F, 0, 0);
            case BACK -> unionWithBounds(cosmetic.attachedBounds(.22F, .15F), -.50F, .50F, -.40F, 1.40F, -.30F, .30F,
                    -8, 22, .92F, .22F, .15F);
            case PET -> unionWithBounds(cosmetic.attachedBounds(PET_SIDE, 1.47F - hoverHeight(entry), PET_BEHIND, 1),
                    -.50F, .50F, -.50F, 1.50F, -.30F, .30F, -8, 152, .92F, 1.47F - hoverHeight(entry), PET_BEHIND);
            case TRAIL -> {
                TrailMotion motion = TrailMotion.of(entry);
                float y = 1.5F - motion.height();
                yield unionWithBounds(cosmetic.attachedBounds(0, y, TRAIL_BEHIND, motion.scale),
                        -.50F, .50F, -.50F, 1.50F, -.30F, .30F, -8, 35, .92F, y, TRAIL_BEHIND);
            }
        };
    }

    private static CatalogFraming unionWithBounds(BlockbenchWingModel.Bounds attached,
                                                 float minX, float maxX, float minY, float maxY,
                                                 float minZ, float maxZ, float tiltX, float yaw,
                                                 float fill, float targetY, float targetZ) {
        return new CatalogFraming(Math.min(minX, attached.minX()), Math.max(maxX, attached.maxX()),
                Math.min(minY, attached.minY()), Math.max(maxY, attached.maxY()),
                Math.min(minZ, attached.minZ()), Math.max(maxZ, attached.maxZ()), tiltX, yaw, fill, targetY, targetZ);
    }

    private record CatalogFraming(float minX, float maxX, float minY, float maxY, float minZ, float maxZ,
                                  float tiltX, float yaw, float fill, float targetY, float targetZ) { }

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
        return catalogPreview || PREVIEW.get() != null;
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
        CachedModel cached = MODELS.get(entry.name());
        if (cached != null) return cached.model;
        requestModelWarmup(entry.name());
        return null;
    }

    private static synchronized BlockbenchWingModel model(CosmeticsState.CosmeticEntry entry) {
        try {
            if (isRenderingPreview()) return modelIfReady(entry);
            CachedModel cached = MODELS.get(entry.name());
            if (cached != null) return cached.model;
            if (FAILED_MODELS.contains(entry.name())) return null;

            Path file = entry.file().toAbsolutePath().normalize();
            ModelKey key = key(entry, file);
            if (PREWARMED.contains(key) || !Files.isRegularFile(file)) return null;

            BlockbenchWingModel loaded = null;
            try {
                loaded = BlockbenchWingModel.load(
                        file, key.textureVariant, key.type, key.attachmentGroup);
                loaded.registerTextures(Integer.toUnsignedString(key.hashCode(), 16));
                MODELS.put(entry.name(), new CachedModel(loaded));
                return loaded;
            } catch (Throwable error) {
                if (loaded != null) loaded.close();
                FAILED_MODELS.add(entry.name());
                LOG.error("Failed to load cosmetic '{}' from {}", entry.name(), file, error);
                return null;
            }
        } catch (Throwable error) {
            LOG.error("Failed to resolve cosmetic '{}'", entry.name(), error);
            return null;
        }
    }

    private static ModelKey key(CosmeticsState.CosmeticEntry entry, Path file) {
        String variant = entry.textureVariant() == null ? "" : entry.textureVariant();
        String attachment = entry.attachmentGroup() == null ? "" : entry.attachmentGroup();
        return new ModelKey(entry.name(), file, variant, entry.type(), attachment);
    }

    public static synchronized void prewarmCatalog(List<String> selections) {
        catalogPrewarmActive = true;
        for (String selection : selections) {
            if (CosmeticsState.isCape(selection)) requestCapeWarmup(selection);
            else requestModelWarmup(selection);
        }
        for (String cape : CosmeticsState.getInstance().capeSelections()) requestCapeWarmup(cape);
    }

    public static synchronized void requestModelWarmup(String selection) {
        if (!catalogPrewarmActive) return;
        CosmeticsState.CosmeticEntry entry = resolve(selection);
        if (entry == null || MODELS.containsKey(entry.name()) || FAILED_MODELS.contains(entry.name())) return;
        Path file = entry.file().toAbsolutePath().normalize();
        ModelKey key = key(entry, file);
        if (!REQUESTED.add(key)) return;
        long generation = catalogGeneration;
        PREWARMED.request(key, () -> {
            if (generation != catalogGeneration) return null;
            try {
                long stamp = Files.getLastModifiedTime(file).toMillis();
                return new PreparedModel(key, stamp, BlockbenchWingModel.load(
                        file, key.textureVariant, key.type, key.attachmentGroup));
            } catch (Throwable error) {
                LOG.error("Failed to prepare cosmetic {}", file, error);
                return null;
            }
        });
    }

    public static synchronized void requestCapeWarmup(String selection) {
        if (!catalogPrewarmActive) return;
        Path file = CosmeticsState.getInstance().capeFile(selection);
        if (file == null) return;
        CosmeticCape cached = CAPES.get(file);
        if (!REQUESTED.add(file)) return;
        long generation = catalogGeneration;
        PREWARMED.request(file, () -> {
            if (generation != catalogGeneration) return null;
            try {
                if (cached != null && Files.getLastModifiedTime(file).toMillis() == cached.stamp) return null;
                return new PreparedCape(new CosmeticCape(file));
            } catch (Throwable error) {
                LOG.error("Failed to prepare cape {}", file, error);
                return null;
            }
        });
    }

    public static synchronized int uploadPrewarmed(int budget) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (budget <= 0 || client == null) return 0;
        int uploaded = 0;
        for (PreparedAsset asset : PREWARMED.takeReady(budget)) {
            boolean installed = false;
            try {
                if (asset instanceof PreparedModel prepared) {
                    ModelKey key = prepared.key;
                    if (MODELS.containsKey(key.id) || Files.getLastModifiedTime(key.file).toMillis() != prepared.stamp) continue;
                    prepared.model.registerTextures(Integer.toUnsignedString(key.hashCode(), 16));
                    MODELS.put(key.id, new CachedModel(prepared.model));
                    FAILED_MODELS.remove(key.id);
                } else if (asset instanceof PreparedCape prepared) {
                    CosmeticCape cape = prepared.cape;
                    if (Files.getLastModifiedTime(cape.file).toMillis() != cape.stamp) continue;
                    cape.upload(client);
                    CosmeticCape old = CAPES.put(cape.file, cape);
                    installed = true;
                    if (old != null) old.close();
                }
                installed = true;
                uploaded++;
            } catch (Throwable error) {
                LOG.error("Failed to upload prewarmed cosmetic {}", asset, error);
            } finally {
                if (!installed) {
                    if (asset instanceof PreparedModel prepared) prepared.model.close();
                    else asset.close();
                }
            }
        }
        return uploaded;
    }

    public static synchronized void discardPrewarmed() {
        catalogPrewarmActive = false;
        catalogGeneration++;
        REQUESTED.clear();
        PREWARMED.discard();
    }

    private sealed interface PreparedAsset extends AutoCloseable {
        @Override void close();
    }

    private record PreparedModel(ModelKey key, long stamp, BlockbenchWingModel model) implements PreparedAsset {
        @Override public void close() { model.discardDecoded(); }
    }

    private record PreparedCape(CosmeticCape cape) implements PreparedAsset {
        @Override public void close() { cape.close(); }
    }

    private record ModelKey(String id, Path file, String textureVariant,
                            CosmeticsState.CosmeticType type, String attachmentGroup) { }

    private record CachedModel(BlockbenchWingModel model) { }

    private record PreviewOptions(String selection, float alpha, float bodyYaw,
                                  boolean hideEquipped, boolean highlight, ItemStack heldItem) { }

    public record RenderCost(long calls, long totalNanos) { }

    private static final class RenderCostCounter {
        private final LongAdder calls = new LongAdder();
        private final LongAdder totalNanos = new LongAdder();
    }
}
