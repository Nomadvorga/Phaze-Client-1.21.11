package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import vorga.phazeclient.api.system.font.msdf.MsdfBatch;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.mixins.DrawContextStateAccessor;
import java.util.ArrayList;
import java.util.List;

public final class PaperDollRenderer {
    private static final long AUTO_HIDE_LINGER_MS = 500;
    private static final float RADIANS = (float) (Math.PI / 180);
    private static final int MAX_ENTITIES = 8;
    static final int FULL_FRAME = Integer.MAX_VALUE;
    private static float lastPadding = Float.POSITIVE_INFINITY;
    private static long visibleUntilMs;
    private static boolean drawing;
    private PaperDollRenderer() { }
    public static boolean isDrawing() { return drawing; }
    static void setDrawing(boolean value) { drawing = value; }
    public static Entity subject(MinecraftClient client) {
        Entity camera = client.getCameraEntity(); return camera != null ? camera : client.player;
    }
    public static boolean isHidden(MinecraftClient client, PaperDoll doll, Entity subject) {
        if (doll.hideDuringF3.isValue() && client.getDebugHud().shouldShowDebugHud()) return true;
        if (doll.hideDuringScreens.isValue() && client.currentScreen != null) return true;
        if (doll.hideInF5.isValue() && !client.options.getPerspective().isFirstPerson()) return true;
        if (doll.autoHide.isValue() && subject instanceof LivingEntity living) {
            long now = Util.getMeasuringTimeMs();
            if (isBusy(living)) visibleUntilMs = now + AUTO_HIDE_LINGER_MS;
            else if (now > visibleUntilMs) return true;
        }
        return false;
    }
    private static boolean isBusy(LivingEntity entity) {
        return entity.isInSneakingPose() || entity.isSprinting() || entity.isGliding() || entity.isInSwimmingPose()
                || entity.hasVehicle() || entity.isBlocking() || entity.isUsingItem() || entity.handSwinging
                || entity.hurtTime > 0 || entity.isOnFire() || entity.inPowderSnow;
    }
    public static void draw(DrawContext context, PaperDoll doll, Entity subject, float feetX, float feetY, float size, float tickDelta) {
        lastPadding = Float.POSITIVE_INFINITY;
        if (subject == null || !Float.isFinite(feetX) || !Float.isFinite(feetY) || !Float.isFinite(size) || size <= 0) return;
        float turn = (float) Math.atan(-doll.lookingSides.getValue() / 40);
        float tilt = (float) Math.atan(doll.lookingUpDown.getValue() / 40);
        float yaw = 180 + turn * 40, bodyYaw = 180 + turn * 20, fixedPitch = -tilt * 20;
        MinecraftClient client = MinecraftClient.getInstance();
        int width = client.getWindow().getScaledWidth(), height = client.getWindow().getScaledHeight();
        if (width <= 0 || height <= 0) return;
        GuiBatch.use(context);
        // Drain the separate native stream. The root layer below keeps earlier GUI items behind the model.
        MsdfBatch.flush();
        if (subject instanceof LivingEntity living && (living.isGliding() || living.isUsingRiptide())) {
            float ticks = living.getGlidingTicks() + tickDelta;
            float progress = MathHelper.clamp(ticks * ticks / 100, 0, 1);
            feetY -= size * (1 + progress / 90) - size * 0.2F;
        }
        Entity root = subject.getRootVehicle();
        List<Snapshot> snapshots = collect(subject, root);
        boolean solo = root == subject;
        Vec3d rootPos = Vec3d.ZERO, subjectPos = Vec3d.ZERO;
        float sin = 0, cos = 1;
        if (!solo) {
            rootPos = root.getLerpedPos(tickDelta);
            subjectPos = subject.getLerpedPos(tickDelta);
            float realFacing = root instanceof LivingEntity living
                    ? MathHelper.lerpAngleDegrees(tickDelta, living.lastBodyYaw, living.bodyYaw) : root.getLerpedYaw(tickDelta);
            float turnBy = ((root instanceof LivingEntity ? bodyYaw : yaw) - realFacing) * RADIANS;
            sin = MathHelper.sin(turnBy);
            cos = MathHelper.cos(turnBy);
        }
        List<PaperDollGuiElementState.Part> parts = solo ? List.of() : new ArrayList<>(snapshots.size());
        var dispatcher = client.getEntityRenderDispatcher();
        boolean previousDrawing = drawing;
        drawing = true;
        try {
            for (int i = 0; i < snapshots.size(); i++) pose(snapshots.get(i), doll, yaw, bodyYaw, fixedPitch);
            for (int i = 0; i < snapshots.size(); i++) {
                Entity entity = snapshots.get(i).entity;
                EntityRenderState state = extractRenderState(dispatcher.getRenderer(entity), entity, tickDelta);
                if (solo) {
                    parts = List.of(new PaperDollGuiElementState.Part(state, 0, 0, 0));
                    continue;
                }
                Vec3d position = entity == root ? rootPos : entity == subject ? subjectPos : entity.getLerpedPos(tickDelta);
                double dx = position.x - rootPos.x, dz = position.z - rootPos.z;
                parts.add(new PaperDollGuiElementState.Part(state, dx * cos - dz * sin, position.y - subjectPos.y, dx * sin + dz * cos));
            }
        } finally {
            try {
                for (int i = snapshots.size() - 1; i >= 0; i--) snapshots.get(i).restore();
            } finally { drawing = previousDrawing; }
        }
        // Local first-person rendering suppresses attached cosmetics. Remote players, rides and
        // third-person outfits can extend arbitrarily far beyond the normal player silhouette.
        var pose = context.getMatrices();
        boolean local = solo && subject == client.player && client.options.getPerspective().isFirstPerson()
                && !CosmeticsRenderer.isRenderingPreview() && pose.m00() == 1 && pose.m11() == 1
                && pose.m01() == 0 && pose.m10() == 0 && pose.m20() == 0 && pose.m21() == 0;
        int side = local ? targetSide(parts.getFirst().state(), size) : FULL_FRAME;
        var element = PaperDollGuiElementState.place(parts, fixedPitch * RADIANS, feetX, feetY, size,
                width, height, side, pose, context.scissorStack.peekLast());
        if (element.bounds() == null) return;
        lastPadding = paddingUnits(side, size);
        var guiState = ((DrawContextStateAccessor) (Object) context).phaze$getGuiRenderState();
        guiState.createNewRootLayer();
        guiState.addSpecialElement(element);
    }

    /** Extra pixels beyond the draggable panel for the most recently submitted native target. */
    static float capturePadding(float pixelScale) { return lastPadding * pixelScale; }

    static float paddingUnits(int side, float size) {
        if (side == FULL_FRAME) return Float.POSITIVE_INFINITY;
        float scale = size / PaperDoll.BASE_DOLL_SIZE;
        // Both axes are centered on (feetX, feetY - size). The panel is narrower than it is tall.
        return (Math.max(0, (side - PaperDoll.panelWidth(scale)) * .5F) + 2) / scale;
    }

    static int targetSide(EntityRenderState state, float size) {
        if (!(state instanceof PlayerEntityRenderState player) || state.getClass() != PlayerEntityRenderState.class
                || player.hasVehicle || player.isGliding || player.usingRiptide || player.leaningPitch > 0
                || player.deathTime > 0 || player.flipUpsideDown
                || player.pose != EntityPose.STANDING && player.pose != EntityPose.CROUCHING
                || !(player.baseScale > 0 && player.baseScale <= 1 && player.ageScale > 0 && player.ageScale <= 1)) {
            return FULL_FRAME;
        }
        // Two blocks cover a posed player from the mid-body pivot through an extended hand.
        // Include transformed item vertices so packs with enlarged or offset models stay visible.
        double radius = Math.max(itemRadius(player.leftHandItemState), itemRadius(player.rightHandItemState));
        radius = Math.max(radius, Math.max(itemRadius(player.headItemRenderState), itemRadius(player.spyglassState)));
        double pixels = (2 + radius) * 2 * size + 4;
        if (!Double.isFinite(pixels) || pixels >= Integer.MAX_VALUE - 16) return FULL_FRAME;
        // Buckets keep the color/depth textures stable during subpixel drags and small resizes.
        return ((int) Math.ceil(pixels) + 15) & ~15;
    }

    private static double itemRadius(ItemRenderState item) {
        if (item.isEmpty()) return 0;
        var bounds = item.getModelBoundingBox();
        double x = Math.max(Math.abs(bounds.minX), Math.abs(bounds.maxX));
        double y = Math.max(Math.abs(bounds.minY), Math.abs(bounds.maxY));
        double z = Math.max(Math.abs(bounds.minZ), Math.abs(bounds.maxZ));
        return Math.sqrt(x * x + y * y + z * z);
    }
    static <T extends Entity, S extends EntityRenderState> S extractRenderState(EntityRenderer<? super T, S> renderer,
                                                                              T entity, float tickDelta) {
        S state = renderer.createRenderState();
        renderer.updateRenderState(entity, state, tickDelta);
        state.light = LightmapTextureManager.MAX_LIGHT_COORDINATE;
        state.shadowPieces.clear(); state.outlineColor = EntityRenderState.NO_OUTLINE;
        state.displayName = null; state.leashDatas = null; state.positionOffset = null;
        if (state instanceof PlayerEntityRenderState playerState) {
            playerState.field_53536 = 0; playerState.field_53537 = 0; playerState.field_53538 = 0;
            playerState.applyFlyingRotation = false; playerState.flyingRotation = 0;
        }
        return state;
    }
    private static List<Snapshot> collect(Entity subject, Entity root) {
        if (root == subject) return List.of(new Snapshot(subject));
        List<Snapshot> result = new ArrayList<>(MAX_ENTITIES);
        result.add(new Snapshot(root));
        for (Entity passenger : root.getPassengerList()) {
            if (result.size() >= MAX_ENTITIES - 1) break;
            if (passenger != subject) result.add(new Snapshot(passenger));
        }
        result.add(new Snapshot(subject)); return result;
    }
    private static void pose(Snapshot snapshot, PaperDoll doll, float yaw, float bodyYaw, float fixedPitch) {
        Entity entity = snapshot.entity;
        boolean pitchLocked = doll.pitchLocked();
        if (entity instanceof LivingEntity living) {
            boolean gliding = living.isGliding(), spinning = living.isUsingRiptide();
            if (gliding || spinning) entity.setVelocity(Vec3d.ZERO);
            pitchLocked |= gliding && doll.lockElytraRotation.isValue() || spinning && doll.lockSpinningRotation.isValue();
            living.bodyYaw = living.lastBodyYaw = bodyYaw;
            if (doll.headLocked()) living.headYaw = living.lastHeadYaw = yaw;
            else if (doll.headFollowsBody()) {
                living.headYaw = yaw + snapshot.headYaw - snapshot.bodyYaw;
                living.lastHeadYaw = yaw + snapshot.lastHeadYaw - snapshot.lastBodyYaw;
            } else {
                living.headYaw = yaw + snapshot.headYaw - snapshot.yaw;
                living.lastHeadYaw = yaw + snapshot.lastHeadYaw - snapshot.lastYaw;
            }
        }
        entity.setYaw(yaw); entity.lastYaw = yaw;
        if (pitchLocked) { entity.setPitch(fixedPitch); entity.lastPitch = fixedPitch; }
    }
    private static final class Snapshot {
        final Entity entity;
        final float yaw, lastYaw, pitch, lastPitch, bodyYaw, lastBodyYaw, headYaw, lastHeadYaw;
        final Vec3d velocity;
        Snapshot(Entity entity) {
            this.entity = entity; yaw = entity.getYaw(); lastYaw = entity.lastYaw;
            pitch = entity.getPitch(); lastPitch = entity.lastPitch; velocity = entity.getVelocity();
            if (entity instanceof LivingEntity living) {
                bodyYaw = living.bodyYaw; lastBodyYaw = living.lastBodyYaw; headYaw = living.headYaw; lastHeadYaw = living.lastHeadYaw;
            } else { bodyYaw = lastBodyYaw = headYaw = lastHeadYaw = 0; }
        }
        void restore() {
            entity.setYaw(yaw); entity.lastYaw = lastYaw; entity.setPitch(pitch); entity.lastPitch = lastPitch; entity.setVelocity(velocity);
            if (entity instanceof LivingEntity living) {
                living.bodyYaw = bodyYaw; living.lastBodyYaw = lastBodyYaw; living.headYaw = headYaw; living.lastHeadYaw = lastHeadYaw;
            }
        }
    }
}
