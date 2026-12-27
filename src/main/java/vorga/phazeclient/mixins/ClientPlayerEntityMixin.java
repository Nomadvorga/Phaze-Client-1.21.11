package vorga.phazeclient.mixins;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.base.util.HolyWorldFeatureControlService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.ServerUtil;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;
import vorga.phazeclient.implement.features.modules.hud.PvpHealthHud;
import vorga.phazeclient.implement.features.modules.graphics.ColorCorrection;
import vorga.phazeclient.implement.features.modules.camera.FreeLook;
import vorga.phazeclient.implement.features.modules.inventory.LockSlot;
import vorga.phazeclient.implement.features.modules.input.MouseClicker;
import vorga.phazeclient.implement.features.modules.overlay.TotemTracker;

@Mixin(ClientPlayerEntity.class)
public class ClientPlayerEntityMixin {

    @Inject(method = "updateHealth", at = @At("TAIL"))
    private void phaze$sampleHealth(float health, CallbackInfo ci) {
        PvpHealthHud.getInstance().onHealthUpdate((ClientPlayerEntity) (Object) this);
    }

    @Inject(method = "requestRespawn", at = @At("HEAD"))
    private void onRequestRespawn(CallbackInfo ci) {
        ComboCounterHud.getInstance().onWorldJoin();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void onTick(CallbackInfo ci) {
        phaze$detectHostChange();
        phaze$enforceServerLocks();
        FreeLook.getInstance().tick();
        MouseClicker.getInstance().onTick();

        TotemTracker.getInstance().pruneStaleEntries();

        vorga.phazeclient.implement.features.modules.overlay.TrapTimer.getInstance().tick();

        vorga.phazeclient.implement.features.modules.integration.FTHelper.getInstance().tickTrackedSnowballs();

        vorga.phazeclient.implement.features.modules.trajectory.Predictions.getInstance().tickTrails();

        net.minecraft.client.MinecraftClient mc =
                net.minecraft.client.MinecraftClient.getInstance();
        if (mc != null && mc.world != null) {
            vorga.phazeclient.implement.features.modules.hud.TpsHud.getInstance()
                    .recordSample(mc.world.getTime());
        }
    }

    private static void phaze$detectHostChange() {
        if (RemoteRulesService.getInstance().observeHost(ServerUtil.getCurrentServerHost())) {
            HolyWorldFeatureControlService.getInstance().onHostChange();
        }
    }

    @Inject(method = "dropSelectedItem", at = @At("HEAD"), cancellable = true)
    private void phaze$onDropSelectedItem(boolean entireStack, CallbackInfoReturnable<Boolean> cir) {
        LockSlot lockSlot = LockSlot.getInstance();
        if (lockSlot == null || !lockSlot.isEnabled()) {
            return;
        }
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        PlayerInventory inventory = self.getInventory();

        if (lockSlot.isHotbarSlotLocked(inventory.getSelectedSlot())) {
            cir.setReturnValue(false);
            cir.cancel();
        }
    }

    private static void phaze$enforceServerLocks() {
        HolyWorldFeatureControlService.enforceServerLocks();
    }
}
