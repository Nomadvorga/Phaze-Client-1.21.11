package vorga.phazeclient.mixins;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.GlBackend;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.SplashOverlay;
import net.minecraft.client.texture.GlTexture;
import net.minecraft.resource.ResourceReload;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.lwjgl.opengl.GL30C;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.implement.menu.loading.BootstrapLoadingRenderer;
import vorga.phazeclient.implement.menu.loading.StartupPreloader;
import vorga.phazeclient.implement.menu.MenuUiSettings;

import java.util.Optional;
import java.util.function.Consumer;

/** Keeps vanilla reload ownership, but draws exclusively with our bootstrap shaders. */
@Mixin(SplashOverlay.class)
public abstract class SplashOverlayMixin {
    @Shadow @Final private MinecraftClient client;
    @Shadow @Final private ResourceReload reload;
    @Shadow private float progress;
    @Shadow private long reloadCompleteTime;
    @Shadow private long reloadStartTime;
    @Unique private boolean phaze$startupOverlay;

    @Inject(method = "<init>", at = @At("RETURN"), require = 1)
    private void phaze$captureInitialLoad(MinecraftClient client, ResourceReload reload,
                                          Consumer<Optional<Throwable>> exceptionHandler,
                                          boolean reloading, CallbackInfo ci) {
        // Other mods may change vanilla's reloading field after construction.
        phaze$startupOverlay = !reloading && !StartupPreloader.isComplete();
    }

    /** 1.21.11 moved the actual completion callback from render() into tick(). */
    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void phaze$waitForPreparation(CallbackInfo ci) {
        if (!phaze$startupOverlay || reloadCompleteTime != -1L
                || !reload.isComplete() || StartupPreloader.isComplete()) return;
        try { reload.throwException(); }
        catch (Throwable failure) { return; } // Vanilla delivers failures, including recovery overlays.
        ci.cancel();
    }

    @Inject(method = "render(Lnet/minecraft/client/gui/DrawContext;IIF)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void phaze$renderLoadingScreen(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        boolean custom = MenuUiSettings.isCustomLoadingScreenEnabled();
        if (custom && client.getOverlay() != (Object) this) {
            // A completed/failed reload may already have installed its recovery overlay.
            ci.cancel();
            return;
        }
        long now = Util.getMeasuringTimeMs();
        if (reloadCompleteTime == -1L && reload.isComplete()) {
            boolean failed = false;
            try {
                reload.throwException();
            } catch (Throwable throwable) {
                failed = true;
            }
            if (!failed && phaze$startupOverlay) {
                StartupPreloader.advance(client, context);
                if (custom) {
                    progress = Math.max(progress, 0.8F + 0.2F * StartupPreloader.progress());
                }
            }
            // Let vanilla tick() own completion and other mods' hooks (e.g. DashLoader).
            if (custom) reloadStartTime = now - 1001L;
        }

        if (!custom) return;
        ci.cancel();
        float alpha = 1.0F;
        if (reloadCompleteTime != -1L) {
            float elapsed = (now - reloadCompleteTime) / 1000.0F;
            if (client.currentScreen != null) {
                client.currentScreen.render(context, 0, 0, delta);
            }
            if (client.getOverlay() != (Object) this) return;
            // A short full-opacity hold shows the completed bar before fading.
            alpha = 1.0F - MathHelper.clamp((elapsed - 0.2F) / 0.4F, 0.0F, 1.0F);
            if (elapsed >= 0.6F) {
                if (client.getOverlay() == (Object) this) client.setOverlay(null);
                return;
            }
            progress = 1.0F;
        } else if (!reload.isComplete()) {
            float target = (phaze$startupOverlay ? 0.8F : 1.0F) * MathHelper.clamp(reload.getProgress(), 0.0F, 1.0F);
            progress = Math.max(progress, MathHelper.lerp(0.15F, progress, target));
        }

        // No ResourceManager / Minecraft ShaderLoader / vanilla text or fills.
        // Bundled atlases and our own programs are available even at progress 0.
        GuiBatch.use(context);
        GuiBatch.flush();
        phaze$renderIntoMainFramebuffer(alpha,
                reloadCompleteTime != -1L ? "Ready" : reload.isComplete() ? StartupPreloader.status()
                        : progress < 0.01F ? "Starting Phaze Client" : "Resource Loading");
    }

    /** The bootstrap renderer draws into the bound GL framebuffer; 1.21.11 binds the game's only inside render passes. */
    @Unique
    private void phaze$renderIntoMainFramebuffer(float alpha, String status) {
        Framebuffer target = client.getFramebuffer();
        if (!(RenderSystem.getDevice() instanceof GlBackend backend)
                || !(target.getColorAttachment() instanceof GlTexture color)) {
            phaze$drawLoadingScreen(client.getWindow().getFramebufferWidth(),
                    client.getWindow().getFramebufferHeight(), progress, alpha, status);
            return;
        }
        int previousRead = GlStateManager.getFrameBuffer(GL30C.GL_READ_FRAMEBUFFER);
        int previousDraw = GlStateManager.getFrameBuffer(GL30C.GL_DRAW_FRAMEBUFFER);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER,
                color.getOrCreateFramebuffer(backend.getBufferManager(), target.getDepthAttachment()));
        try {
            phaze$drawLoadingScreen(target.textureWidth, target.textureHeight, progress, alpha, status);
        } finally {
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, previousRead);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previousDraw);
        }
    }

    @Unique
    private void phaze$drawLoadingScreen(int width, int height, float progress, float alpha, String startupStatus) {
        if (phaze$startupOverlay) {
            BootstrapLoadingRenderer.render(width, height, progress, alpha, startupStatus);
        } else {
            BootstrapLoadingRenderer.renderReload(width, height, progress, alpha);
        }
    }
}
