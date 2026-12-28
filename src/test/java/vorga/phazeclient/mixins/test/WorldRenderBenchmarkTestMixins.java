package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.text.Text;
import org.joml.Matrix4f;
import vorga.phazeclient.implement.features.modules.overlay.TntCountdown;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.debug.EntityHitboxDebugRenderer;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.benchmark.world.WorldRenderBenchmarkProbe;
import vorga.phazeclient.implement.features.modules.trajectory.PredictionsRenderer;
import vorga.phazeclient.implement.features.modules.inventory.ShulkerPreview;
import vorga.phazeclient.implement.hitrange.HitRangeCircleRenderer;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.api.system.draw.GpuDraw;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.implement.features.modules.overlay.HitRange;

public final class WorldRenderBenchmarkTestMixins {
    private WorldRenderBenchmarkTestMixins() { }

    @Mixin(value = TntCountdown.class, remap = false)
    public abstract static class Timers {
        @Inject(method = "renderTimer", at = @At("RETURN"))
        private static void count(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic) WorldRenderBenchmarkProbe.timers++;
        }
    }

    @Mixin(TextRenderer.class)
    public abstract static class Names {
        @Inject(method = "draw(Lnet/minecraft/text/Text;FFIZLorg/joml/Matrix4f;Lnet/minecraft/client/render/VertexConsumerProvider;Lnet/minecraft/client/font/TextRenderer$TextLayerType;II)V", at = @At("HEAD"))
        private void count(Text text, float x, float y, int color, boolean shadow, Matrix4f matrix,
                           VertexConsumerProvider consumers, TextRenderer.TextLayerType layer, int background, int light, CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic && layer == TextRenderer.TextLayerType.NORMAL
                    && text.getString().startsWith("Bench")) WorldRenderBenchmarkProbe.names++;
        }
    }

    @Mixin(MinecraftClient.class)
    public abstract static class ClientLoop {
        @Inject(method = "render(Z)V", at = @At("HEAD"))
        private void frameStart(boolean tick, CallbackInfo ci) { WorldRenderBenchmarkProbe.frameStart(); }
        @Inject(method = "render(Z)V", at = @At("RETURN"))
        private void frameEnd(boolean tick, CallbackInfo ci) {
            WorldRenderBenchmarkProbe.frameEnd((MinecraftClient) (Object) this);
        }
        @Inject(method = "tick()V", at = @At("HEAD"))
        private void fixtureTick(CallbackInfo ci) { WorldRenderBenchmarkProbe.tick(); }
    }

    @Mixin(value = PredictionsRenderer.class, remap = false)
    public abstract static class Predictions {
        @Inject(method = "render", at = @At("HEAD"))
        private static void enter(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic) {
                WorldRenderBenchmarkProbe.predictionCalls++;
                WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.PREDICTIONS;
            }
        }
        @Inject(method = "render", at = @At("RETURN"))
        private static void leave(CallbackInfo ci) { WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.NONE; }
    }

    @Mixin(value = vorga.phazeclient.base.util.PhazeBadgeUtil.class, remap = false)
    public abstract static class BadgeFixture {
        @Inject(method = "isCodeBadgeUser", at = @At("HEAD"), cancellable = true)
        private static void code(String name, CallbackInfoReturnable<Boolean> result) {
            if (WorldRenderBenchmarkProbe.codeBadgeFixture && "Bench0".equalsIgnoreCase(name)) result.setReturnValue(true);
        }

        @Inject(method = "isPhazeUser", at = @At("HEAD"), cancellable = true)
        private static void fixture(String name, CallbackInfoReturnable<Boolean> result) {
            if (WorldRenderBenchmarkProbe.badgeFixture && "Bench0".equalsIgnoreCase(name)) result.setReturnValue(true);
        }
    }

    @Mixin(value = WorldOverlayRenderer.class, remap = false)
    public abstract static class PredictionGeometry {
        @Inject(method = "captureLabelDepth", at = @At("HEAD"))
        private static void obstruction(CallbackInfo ci) { phaze$cover(-1); }
        @Inject(method = "captureLabelDepth", at = @At("RETURN"))
        private static void accessory(CallbackInfo ci) { phaze$cover(1); }
        @Unique private static void phaze$cover(int phase) {
            if (WorldRenderBenchmarkProbe.depthFixture != phase) return;
            // Synthetic occluder at the near plane. No changes to the colour attachment or models.
            com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(
                    MinecraftClient.getInstance().getFramebuffer().getDepthAttachment(), 0.0);
            WorldRenderBenchmarkProbe.depthWrites++;
        }

        @Inject(method = "flush()V", at = @At("HEAD"))
        private static void enter(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic && WorldRenderBenchmarkProbe.hitRangeCase) WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.HIT_RANGE;
        }
        @Inject(method = "flush()V", at = @At("RETURN"))
        private static void leave(CallbackInfo ci) { WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.NONE; }
    }

    @Mixin(value = GpuDraw.class, remap = false)
    public abstract static class GpuSubmissions {
        @Inject(method = "drawInternal", at = @At(value = "INVOKE",
                target = "Lcom/mojang/blaze3d/systems/RenderPass;drawIndexed(IIII)V", shift = At.Shift.AFTER))
        private static void submitted(CallbackInfo ci, @Local(argsOnly = true) BuiltBuffer built,
                                      @Local(argsOnly = true) com.mojang.blaze3d.pipeline.RenderPipeline pipeline) {
            if (WorldRenderBenchmarkProbe.diagnostic && pipeline.getLocation().getPath().startsWith("pipeline/nametag_")) {
                WorldRenderBenchmarkProbe.backdropDraws++;
                WorldRenderBenchmarkProbe.backdropVertices += built.getDrawParameters().vertexCount();
            }
            WorldRenderBenchmarkProbe.submittedWorldBuffer(built);
        }
    }

    @Mixin(targets = "vorga.phazeclient.implement.features.modules.trajectory.PredictionRenderBatch", remap = false)
    public abstract static class PredictionOutputs {
        @Unique private int phaze$emittedVertices;
        @Unique private int phaze$beforeLines, phaze$beforeSpheres;
        @Inject(method = "vertex", at = @At("RETURN"))
        private void emittedVertex(CallbackInfoReturnable<net.minecraft.client.render.BufferBuilder> cir) {
            if (WorldRenderBenchmarkProbe.diagnostic) phaze$emittedVertices++;
        }
        @Inject(method = "emitSegment", at = @At("RETURN"), require = 0)
        private void emittedPackedLine(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic) phaze$emittedVertices += 2;
        }
        @Inject(method = "trail", at = @At("HEAD"))
        private void beforeTrail(CallbackInfo ci) { if (WorldRenderBenchmarkProbe.diagnostic) phaze$beforeLines = phaze$emittedVertices; }
        @Inject(method = "trail", at = @At("RETURN"))
        private void trail(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic && phaze$emittedVertices > phaze$beforeLines) WorldRenderBenchmarkProbe.predictionTrails++;
        }
        @Inject(method = "sphere", at = @At("HEAD"))
        private void beforeMarker(CallbackInfo ci) { if (WorldRenderBenchmarkProbe.diagnostic) phaze$beforeSpheres = phaze$emittedVertices; }
        @Inject(method = "sphere", at = @At("RETURN"))
        private void marker(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic && phaze$emittedVertices > phaze$beforeSpheres) WorldRenderBenchmarkProbe.predictionMarkers++;
        }
    }

    @Mixin(value = HitRangeCircleRenderer.class, remap = false)
    public abstract static class Circles {
        @Inject(method = "drawCircle(Lnet/minecraft/client/util/math/MatrixStack;DDDILjava/lang/String;F)V", at = @At("RETURN"))
        private static void circle(MatrixStack matrices, double x, double y, double z, int id, String name,
                                   float offset, CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic && WorldOverlayRenderer.isRecording()
                    && MinecraftClient.getInstance().player != null && (HitRange.getInstance().color.getColor() >>> 24) != 0) {
                WorldRenderBenchmarkProbe.circle(id);
            }
        }
    }

    @Mixin(EntityHitboxDebugRenderer.class)
    public abstract static class Hitboxes {
        @Inject(method = "drawHitbox(Lnet/minecraft/entity/Entity;FZ)V", at = @At(value = "INVOKE",
                target = "Lnet/minecraft/world/debug/gizmo/GizmoDrawing;box(Lnet/minecraft/util/math/Box;Lnet/minecraft/client/render/DrawStyle;)Lnet/minecraft/world/debug/gizmo/VisibilityConfigurable;",
                ordinal = 0, shift = At.Shift.AFTER))
        private void hitbox(Entity entity, float tickDelta, boolean highlighted, CallbackInfo ci) {
            WorldRenderBenchmarkProbe.hitbox(entity.getId());
        }
    }

    @Mixin(EntityRenderManager.class)
    public abstract static class VisibleEntities {
        @Inject(method = "getAndUpdateRenderState", at = @At("RETURN"))
        private void extracted(Entity entity, float tickDelta, CallbackInfoReturnable<EntityRenderState> cir) {
            WorldRenderBenchmarkProbe.extracted(entity.getId(), cir.getReturnValue());
        }
        @Inject(method = "render(Lnet/minecraft/client/render/entity/state/EntityRenderState;Lnet/minecraft/client/render/state/CameraRenderState;DDDLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;)V", at = @At("HEAD"))
        private void entity(EntityRenderState state, CameraRenderState camera, double x, double y, double z,
                            MatrixStack matrices, OrderedRenderCommandQueue queue, CallbackInfo ci) {
            WorldRenderBenchmarkProbe.renderedState(state);
        }
    }

    @Mixin(InventoryScreen.class)
    public abstract static class VanillaInventory {
        @ModifyExpressionValue(method = {"init", "handledScreenTick"}, at = @At(value = "INVOKE",
                target = "Lnet/minecraft/client/network/ClientPlayerEntity;isInCreativeMode()Z"))
        private boolean retainVanillaScreen(boolean creative) {
            return WorldRenderBenchmarkProbe.forceVanillaInventory ? false : creative;
        }
    }

    private static final String RENDER_INVENTORY = "renderInventoryHud(Lnet/minecraft/client/gui/DrawContext;"
            + "Lnet/minecraft/client/MinecraftClient;Lvorga/phazeclient/implement/features/modules/hud/InventoryHud;"
            + "Lvorga/phazeclient/implement/hud/HudFrame;)V";

    @Mixin(targets = "vorga.phazeclient.implement.hud.HudPanelPainter", remap = false)
    public abstract static class Inventory {
        @Inject(method = RENDER_INVENTORY, at = @At("HEAD"))
        private static void enter(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic) {
                WorldRenderBenchmarkProbe.inventoryCalls++;
                WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.INVENTORY;
            }
        }
        @Inject(method = RENDER_INVENTORY, at = @At("RETURN"))
        private static void leave(CallbackInfo ci) { WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.NONE; }
    }

    @Mixin(value = BatchedHudBuffer.class, remap = false)
    public abstract static class InventoryDisplay {
        @ModifyExpressionValue(method = "blit(Lnet/minecraft/client/gui/DrawContext;)V", at = @At(value = "INVOKE",
                target = "Lvorga/phazeclient/api/system/hud/HudBlit;draw(Lnet/minecraft/client/gl/Framebuffer;Lcom/mojang/blaze3d/textures/FilterMode;)Z"))
        private boolean displayed(boolean drawn) {
            if (drawn && WorldRenderBenchmarkProbe.diagnostic && WorldRenderBenchmarkProbe.inventoryCase) WorldRenderBenchmarkProbe.cachedHudBlits++;
            return drawn;
        }
    }

    @Mixin(value = ShulkerPreview.class, remap = false)
    public abstract static class Shulker {
        @Inject(method = "renderPreview(Lnet/minecraft/client/gui/DrawContext;IILnet/minecraft/component/type/ContainerComponent;Lnet/minecraft/item/ItemStack;)V", at = @At("HEAD"))
        private void enter(CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic) {
                WorldRenderBenchmarkProbe.shulkerCalls++;
                WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.SHULKER;
            }
        }
        @Inject(method = "renderPreview(Lnet/minecraft/client/gui/DrawContext;IILnet/minecraft/component/type/ContainerComponent;Lnet/minecraft/item/ItemStack;)V", at = @At("RETURN"))
        private void leave(CallbackInfo ci) { WorldRenderBenchmarkProbe.scope = WorldRenderBenchmarkProbe.NONE; }
    }

    @Mixin(GuiRenderState.class)
    public abstract static class GuiSubmissions {
        @Inject(method = "addItem", at = @At("HEAD"))
        private void item(ItemGuiElementRenderState item, CallbackInfo ci) {
            if (!WorldRenderBenchmarkProbe.diagnostic) return;
            WorldRenderBenchmarkProbe.guiItems++;
            if (WorldRenderBenchmarkProbe.scope == WorldRenderBenchmarkProbe.INVENTORY) WorldRenderBenchmarkProbe.inventoryItems++;
            if (WorldRenderBenchmarkProbe.scope == WorldRenderBenchmarkProbe.SHULKER) WorldRenderBenchmarkProbe.shulkerItems++;
        }
        @Inject(method = "addSpecialElement", at = @At("HEAD"))
        private void special(SpecialGuiElementRenderState element, CallbackInfo ci) {
            if (WorldRenderBenchmarkProbe.diagnostic && element.getClass().getSimpleName().equals("PaperDollGuiElementState")) {
                WorldRenderBenchmarkProbe.dollElements++;
            }
        }
    }
}
