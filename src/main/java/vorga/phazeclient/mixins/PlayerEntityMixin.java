package vorga.phazeclient.mixins;

import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;

@Mixin(PlayerEntity.class)
public abstract class PlayerEntityMixin {

    @Inject(method = "playStepSound", at = @At("TAIL"))
    private void phaze$ankleBells(BlockPos pos, BlockState block, CallbackInfo ci) {
        if (!((Object) this instanceof ClientPlayerEntity player) || player.isTouchingWater()
                || player.isSilent() || player.isInvisible() || player.isSpectator()) return;
        if ("jingle_bell_anklet_boots".equals(CosmeticsState.getInstance().equippedSelection(CosmeticsState.CosmeticType.BOOTS))) {
            player.playSound(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, .16F, 1.55F);
        }
    }

    @Inject(method = "attack", at = @At("HEAD"))
    private void phaze$onAttack(Entity target, CallbackInfo ci) {
        if (!((Object) this instanceof net.minecraft.client.network.ClientPlayerEntity)) return;
        if (!(target instanceof PlayerEntity player)) return;
        if (target == (Object) this) return;
        ComboCounterHud.getInstance().onAttack(player.getId());
    }
}
