package vorga.phazeclient.mixins;

import vorga.phazeclient.implement.features.modules.hud.MarkersHud;
import vorga.phazeclient.implement.features.modules.hud.TotemCounterHud;
import net.minecraft.client.Keyboard;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.implement.features.modules.integration.AucHelper;
import vorga.phazeclient.implement.features.modules.inventory.AutoSwap;
import vorga.phazeclient.implement.features.modules.input.Binds;
import vorga.phazeclient.implement.features.modules.graphics.ChangeHand;
import vorga.phazeclient.implement.features.modules.world.ChunkAnimator;
import vorga.phazeclient.implement.features.modules.inventory.ElytraUtility;
import vorga.phazeclient.implement.features.modules.inventory.FastSwap;
import vorga.phazeclient.implement.features.modules.camera.FreeLook;
import vorga.phazeclient.implement.features.modules.camera.Zoom;

@Mixin(Keyboard.class)
public abstract class KeyboardMixin {

    @Inject(method = "onKey", at = @At("HEAD"))
    private void phaze$onKeyAucHelper(long window, int action, KeyInput input, CallbackInfo ci) {
        AucHelper.getInstance().onBindPressed(input.key(), action);
    }

    @Inject(method = "onKey", at = @At("HEAD"), cancellable = true)
    private void phaze$onKeyAutoSwap(long window, int action, KeyInput input, CallbackInfo ci) {
        if (!AutoSwap.getInstance().isEnabled() || !AutoSwap.getInstance().canActivateInGame()) {
            return;
        }
        int key = input.key();
        int bindKey = AutoSwap.getInstance().keybind.getKey();
        if (bindKey == key && bindKey != GLFW.GLFW_KEY_UNKNOWN && action == GLFW.GLFW_PRESS) {
            AutoSwap.getInstance().activateDirectSwap();
            ci.cancel();
        }
    }

    @Inject(method = "onKey", at = @At("HEAD"))
    private void phaze$onKeyBinds(long window, int action, KeyInput input, CallbackInfo ci) {
        MarkersHud.getInstance().onInput(input.key(), action);
        TotemCounterHud.getInstance().onInput(input.key(), action);
        Binds.getInstance().onKey(input.key(), action);
        vorga.phazeclient.implement.features.modules.hud.CoordinatesHud.getInstance().onCopyKey(input.key(), action);
        if (action == GLFW.GLFW_PRESS && input.key() >= 0) {
            var client = net.minecraft.client.MinecraftClient.getInstance();
            if (client.currentScreen == null && client.player != null) {
                vorga.phazeclient.implement.features.modules.chat.ChatHelper.getInstance().onVisibilityKey(input.key());
                vorga.phazeclient.implement.features.modules.hud.NametagHud.getInstance().onKey(input.key());
            }
        }
    }

    @Inject(method = "onKey", at = @At("HEAD"))
    private void phaze$onKeyFastSwap(long window, int action, KeyInput input, CallbackInfo ci) {
        FastSwap.getInstance().onKey(input.key(), action);
    }

    @Inject(method = "onKey", at = @At("HEAD"))
    private void phaze$onKeyElytraUtility(long window, int action, KeyInput input, CallbackInfo ci) {
        ElytraUtility module = ElytraUtility.getInstance();
        if (module == null) {
            return;
        }
        module.onBindStateChanged(input.key(), action);
    }

    @Inject(method = "onKey", at = @At("HEAD"), cancellable = true)
    private void phaze$onKeyZoom(long window, int action, KeyInput input, CallbackInfo ci) {
        int key = input.key();

        FreeLook freeLook = FreeLook.getInstance();
        if (freeLook != null && freeLook.isEnabled()) {
            freeLook.onBindStateChanged(key, action);
        }

        ChangeHand changeHand = ChangeHand.getInstance();
        if (changeHand != null && changeHand.isEnabled()) {
            changeHand.onBindStateChanged(key, action);
        }

        if (Zoom.getInstance().onInput(MinecraftClient.getInstance(), window, key, action)) ci.cancel();
    }

    @Inject(
            method = "processF3(Lnet/minecraft/client/input/KeyInput;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/render/WorldRenderer;reload()V",
                    shift = At.Shift.AFTER
            )
    )
    private void phaze$chunkAnimatorOnF3A(KeyInput input, CallbackInfoReturnable<Boolean> cir) {
        ChunkAnimator.getInstance().onF3AReload();
    }
}
