package vorga.phazeclient.mixins;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.memory.ObjectAllocator;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.graphics.MotionBlur;

@Mixin(WorldRenderer.class)
public abstract class WorldRendererMotionBlurMixin {
    @Shadow @Final private MinecraftClient client;

    @Unique private final Matrix4f phaze$currentProjection = new Matrix4f();

    @Inject(method = "render", at = @At("HEAD"))
    private void phaze$captureMotionBlurFrame(
            ObjectAllocator allocator, RenderTickCounter tickCounter,
            boolean renderBlockOutline, Camera camera, Matrix4f positionMatrix,
            Matrix4f projectionMatrix, Matrix4f frustumMatrix,
            GpuBufferSlice fogBuffer, Vector4f fogColor, boolean renderSky,
            CallbackInfo ci) {
        MotionBlur module = MotionBlur.getInstance();
        if (module == null || module.shader == null) return;
        if (!module.isEnabled() || module.getStrength() == 0) {
            module.shader.resetHistory();
            return;
        }

        float tickDelta = tickCounter.getTickProgress(true);
        float fov = ((GameRendererAccessor) client.gameRenderer)
                .invokeGetFov(camera, tickDelta, true);
        phaze$currentProjection.set(client.gameRenderer.getBasicProjectionMatrix(fov));

        module.shader.setFrameMotionBlur(client.world, client.currentScreen, camera.getCameraPos(),
                positionMatrix, phaze$currentProjection);
    }
}
