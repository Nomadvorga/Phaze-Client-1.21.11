package vorga.phazeclient.mixins;


import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.item.Items;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.systems.RenderSystem;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.implement.features.modules.hud.ReachHud;
import vorga.phazeclient.implement.features.modules.overlay.FakeFps;
import vorga.phazeclient.implement.features.modules.inventory.FastExp;
import vorga.phazeclient.implement.features.modules.overlay.HitRange;
import vorga.phazeclient.implement.features.modules.graphics.NoRender;
import vorga.phazeclient.implement.menu.MainMenuScreen;
import vorga.phazeclient.implement.menu.MenuUiSettings;

@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Unique
    private boolean phaze$redirectingMainMenuInRender;

    @Shadow private int itemUseCooldown;

    @Shadow public HitResult crosshairTarget;

    @Shadow @Mutable private static int currentFps;

    @Shadow public Screen currentScreen;

    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/option/InactivityFpsLimiter;update()I"))
    private int phaze$limitMaxMenuFps(int fps) {
        if (fps != MenuUiSettings.MAX_GUI_FPS_LIMIT || !MenuUiSettings.limitsMenuFps((MinecraftClient) (Object) this)) {
            return fps;
        }
        RenderSystem.limitDisplayFPS(fps);
        return Integer.MAX_VALUE;
    }

    @Inject(method = "hasOutline(Lnet/minecraft/entity/Entity;)Z",
            at = @At("HEAD"),
            cancellable = true)
    private void phaze$skipGlowOutline(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        NoRender mod = NoRender.getInstance();
        if (mod == null || !mod.isEnabled()) {
            return;
        }
        if (mod.glowing.isValue()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void phaze$updateHitRangeNearest(CallbackInfo ci) {
        HitRange config = HitRange.getInstance();
        if (!config.isEnabled() || !config.nearestOnly.isValue()) {
            return;
        }

        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null) {
            return;
        }

        PlayerEntity nearest = player.getEntityWorld().getClosestPlayer(
                player.getX(),
                player.getY(),
                player.getZ(),
                config.maxSearchDistance.getInt(),
                e -> !e.equals(player)
        );
        config.setNearest(nearest);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void phaze$ensureCustomMainMenuBeforeFrame(CallbackInfo ci) {
        MinecraftClient client = (MinecraftClient) (Object) this;
        if (!MainMenuScreen.isCustomMainMenuEnabled()) {
            return;
        }
        if (client.getOverlay() != null) {
            return;
        }

        if (this.currentScreen == null && client.world == null) {
            client.setScreen(new MainMenuScreen());
            return;
        }

        if (this.currentScreen instanceof TitleScreen
                && !(this.currentScreen instanceof MainMenuScreen)) {
            client.setScreen(new MainMenuScreen());
        }
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void phaze$ensureCustomMainMenuDuringRender(boolean tick, CallbackInfo ci) {
        if (this.phaze$redirectingMainMenuInRender) {
            return;
        }

        MinecraftClient client = (MinecraftClient) (Object) this;
        if (!MainMenuScreen.isCustomMainMenuEnabled()) {
            return;
        }
        if (client.getOverlay() != null) {
            return;
        }

        boolean shouldOpenMainMenu =
                (this.currentScreen == null && client.world == null)
                        || (this.currentScreen instanceof TitleScreen
                        && !(this.currentScreen instanceof MainMenuScreen));

        if (!shouldOpenMainMenu) {
            return;
        }

        this.phaze$redirectingMainMenuInRender = true;
        try {
            client.setScreen(new MainMenuScreen());
        } finally {
            this.phaze$redirectingMainMenuInRender = false;
        }
    }

    @WrapOperation(method = "doItemUse", require = 1, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/network/ClientPlayerInteractionManager;interactItem(Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/util/Hand;)Lnet/minecraft/util/ActionResult;"))
    private ActionResult phaze$experienceBottleCooldown(ClientPlayerInteractionManager manager, PlayerEntity player,
            Hand hand, Operation<ActionResult> original) {
        boolean bottle = player.getStackInHand(hand).isOf(Items.EXPERIENCE_BOTTLE);
        ActionResult result = original.call(manager, player, hand);
        if (bottle && result instanceof ActionResult.Success && FastExp.getInstance().isEnabled()) {
            itemUseCooldown = Math.min(itemUseCooldown, FastExp.getInstance().cooldownTicks());
        }
        return result;
    }

    @Inject(method = "getFramebuffer", at = @At("HEAD"), cancellable = true, require = 1)
    private void phaze$redirectFramebufferToBatchCapture(CallbackInfoReturnable<Framebuffer> cir) {
        Framebuffer capture = HudBuffer.getActiveCaptureFramebuffer();
        if (capture != null) {
            cir.setReturnValue(capture);
        }
    }

    @Inject(method = "doAttack", at = @At("HEAD"))
    private void phaze$reachHudAirSwingReset(CallbackInfoReturnable<Boolean> cir) {
        ReachHud reachHud = ReachHud.getInstance();
        if (!reachHud.isEnabled()) {
            return;
        }
        if (crosshairTarget == null || crosshairTarget.getType() != HitResult.Type.ENTITY) {
            reachHud.notifyAirSwing();
        }
    }

    @Inject(method = "getCurrentFps", at = @At("HEAD"), cancellable = true)
    private void phaze$fakeFps(CallbackInfoReturnable<Integer> cir) {
        FakeFps module = FakeFps.getInstance();
        if (module == null || !module.isEnabled()) {
            return;
        }
        int fake = module.getFakeFps();
        currentFps = fake;
        cir.setReturnValue(fake);
    }

    @Inject(method = "getWindowTitle", at = @At("HEAD"), cancellable = true)
    private void phaze$windowTitle(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue("Phaze Client* 1.21.11");
    }
}
