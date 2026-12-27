package vorga.phazeclient.mixins;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.memory.ObjectAllocator;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.overlay.TntCountdown;

@Mixin(WorldRenderer.class)
public abstract class TntCountdownWorldRendererMixin {

    @Inject(method = "render", at = @At("HEAD"), require = 1)
    private void phaze$beginTntCountdownFrame(ObjectAllocator allocator, RenderTickCounter tickCounter,
                                               boolean outline, Camera camera, Matrix4f view, Matrix4f projection,
                                               Matrix4f cullingProjection, GpuBufferSlice fog, Vector4f fogColor,
                                               boolean sky, CallbackInfo ci) {
        TntCountdown.beginOverlayFrame();
    }

    @Inject(method = "render", at = @At("TAIL"), require = 1)
    private void phaze$recordTntCountdownLabels(ObjectAllocator allocator, RenderTickCounter tickCounter,
                                                 boolean outline, Camera camera, Matrix4f view, Matrix4f projection,
                                                 Matrix4f cullingProjection, GpuBufferSlice fog, Vector4f fogColor,
                                                 boolean sky, CallbackInfo ci) {
        TntCountdown.renderCapturedTimers(camera.getCameraPos(), camera.getRotation());
    }
}
