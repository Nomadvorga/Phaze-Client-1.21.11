/**
 * Based on HitboxPlus by PingIsFun (https://github.com/PingIsFun/hitboxplus)
 * Licensed under MIT License
 * Original Copyright (c) 2022 PingIsFun
 * Modified for Phaze Client.
 */
package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.client.render.debug.EntityHitboxDebugRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import net.minecraft.world.debug.gizmo.VisibilityConfigurable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import vorga.phazeclient.api.system.render.Render3DUtil;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.implement.features.modules.other.HitboxCustomizer;
import vorga.phazeclient.util.HitboxRenderStats;

@Mixin(EntityHitboxDebugRenderer.class)
public class EntityHitboxDebugRendererMixin {

    @Redirect(
            method = "drawHitbox(Lnet/minecraft/entity/Entity;FZ)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/debug/gizmo/GizmoDrawing;box(Lnet/minecraft/util/math/Box;Lnet/minecraft/client/render/DrawStyle;)Lnet/minecraft/world/debug/gizmo/VisibilityConfigurable;",
                    ordinal = 0),
            require = 0
    )
    private VisibilityConfigurable phaze$renderBufferedHitbox(Box box, DrawStyle vanillaStyle, Entity entity,
                                                              float tickDelta, boolean highlighted) {
        HitboxCustomizer module = HitboxCustomizer.getInstance();
        if (module == null || !module.isEnabled() || !WorldOverlayRenderer.isRecording()) {
            return GizmoDrawing.box(box, vanillaStyle);
        }

        int color = module.getHitboxColor();
        boolean targeted = module.redInReach.isValue() && phaze$isCrosshairEntity(entity);
        if (targeted) color = module.reachColor.getColor();

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.gameRenderer == null || client.gameRenderer.getCamera() == null) {
            return GizmoDrawing.box(box, vanillaStyle);
        }
        Vec3d camera = client.gameRenderer.getCamera().getCameraPos();
        Box relative = box.offset(-camera.x, -camera.y, -camera.z);
        float fillOpacity = module.isFillEnabled() ? module.getFillOpacity() : 0.0F;
        Render3DUtil.drawBox(new MatrixStack(), relative, color, fillOpacity,
                module.outlineThickness.getValue(), true);
        HitboxRenderStats.recordCustomStyle();
        HitboxRenderStats.recordMainBox(entity.getId(), highlighted);
        return null;
    }

    @Redirect(
            method = "drawHitbox",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/debug/gizmo/GizmoDrawing;arrow(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;I)Lnet/minecraft/world/debug/gizmo/VisibilityConfigurable;",
                    ordinal = 0
            ),
            require = 0
    )
    private static VisibilityConfigurable phaze$hideVanillaLookLine(Vec3d from, Vec3d to, int color) {
        HitboxCustomizer module = HitboxCustomizer.getInstance();
        if (module != null && module.isEnabled() && !module.showLookLine.isValue()) {
            return null;
        }
        return GizmoDrawing.arrow(from, to, color);
    }

    @Redirect(
            method = "drawHitbox",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/debug/gizmo/GizmoDrawing;box(Lnet/minecraft/util/math/Box;Lnet/minecraft/client/render/DrawStyle;)Lnet/minecraft/world/debug/gizmo/VisibilityConfigurable;",
                    ordinal = 2
            ),
            require = 0
    )
    private static VisibilityConfigurable phaze$hideVanillaEyeLineBox(net.minecraft.util.math.Box box, DrawStyle style) {
        HitboxCustomizer module = HitboxCustomizer.getInstance();
        if (module != null && module.isEnabled() && !module.showLookLine.isValue()) {
            return null;
        }
        return GizmoDrawing.box(box, style);
    }

    private static boolean phaze$isCrosshairEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.crosshairTarget == null) {
            return false;
        }
        HitResult target = client.crosshairTarget;
        return target.getType() == HitResult.Type.ENTITY
                && target instanceof EntityHitResult hit
                && hit.getEntity() != null
                && hit.getEntity().getId() == entity.getId();
    }
}
