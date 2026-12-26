package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.PvpMeleeHud;

@Mixin(LivingEntity.class)
public abstract class PvpDamageMixin {
    @Inject(method = "onDamaged", at = @At("HEAD"))
    private void phaze$observeMeleeDamage(DamageSource source, CallbackInfo ci) {
        if ((Object) this instanceof PlayerEntity victim && victim.getEntityWorld().isClient()) {
            PvpMeleeHud.getInstance().onDamage(MinecraftClient.getInstance().player, victim, source);
        }
    }
}
