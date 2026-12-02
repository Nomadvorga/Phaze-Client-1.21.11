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
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import net.minecraft.world.debug.gizmo.VisibilityConfigurable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import vorga.phazeclient.implement.features.modules.other.HitboxCustomizer;
import vorga.phazeclient.util.HitboxRenderStats;
import vorga.phazeclient.util.HitboxStyleCache;

@Mixin(EntityHitboxDebugRenderer.class)
public class EntityHitboxDebugRendererMixin {

    @Unique
    private final HitboxStyleCache phaze$hitboxStyles = new HitboxStyleCache();

    @Redirect(
            method = "drawHitbox(Lnet/minecraft/entity/Entity;FZ)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/debug/gizmo/GizmoDrawing;box(Lnet/minecraft/util/math/Box;Lnet/minecraft/client/render/DrawStyle;)Lnet/minecraft/world/debug/gizmo/VisibilityConfigurable;",
                    ordinal = 0),
            require = 0
    )
    private VisibilityConfigurable phaze$countSubmittedHitbox(Box box, DrawStyle style, Entity entity,
                                                              float tickDelta, boolean highlighted) {
        VisibilityConfigurable submitted = GizmoDrawing.box(box, style);
        if (HitboxRenderStats.isEnabled()) HitboxRenderStats.recordMainBox(entity.getId(), highlighted);
        return submitted;
    }

    // Replace the factory rather than its result at box(): no discarded vanilla style per entity.
    @Redirect(
            method = "drawHitbox(Lnet/minecraft/entity/Entity;FZ)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/render/DrawStyle;stroked(I)Lnet/minecraft/client/render/DrawStyle;",
                    ordinal = 0
            ),
            require = 0
    )
    private DrawStyle phaze$styleHitbox(int vanillaColor, Entity entity, float tickDelta, boolean highlighted) {
        HitboxCustomizer module = HitboxCustomizer.getInstance();
        if (module == null || !module.isEnabled()) {
            return DrawStyle.stroked(vanillaColor);
        }

        int stroke = module.getHitboxColor();
        boolean targeted = module.redInReach.isValue() && phaze$isCrosshairEntity(entity);
        if (targeted) {
            stroke = module.reachColor.getColor();
        }

        HitboxRenderStats.recordCustomStyle();
        boolean filled = module.isFillEnabled();
        return phaze$hitboxStyles.get(targeted, stroke, module.outlineThickness.getValue(),
                filled, filled ? module.getFillOpacity() : 0.0F);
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
