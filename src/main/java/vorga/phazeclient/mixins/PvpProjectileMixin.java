package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.PvpProjectileHud;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class PvpProjectileMixin {
    @Inject(method = "onEntitySpawn", at = @At("TAIL"))
    private void phaze$noteShot(EntitySpawnS2CPacket packet, CallbackInfo ci) {
        PvpProjectileHud.getInstance().onSpawn(MinecraftClient.getInstance(), packet.getEntityId());
    }

    @Inject(method = "onEntityDamage", at = @At("TAIL"))
    private void phaze$noteImpact(EntityDamageS2CPacket packet, CallbackInfo ci) {
        PvpProjectileHud.getInstance().onDamage(MinecraftClient.getInstance(), packet.sourceDirectId(), packet.sourceCauseId());
    }
}
