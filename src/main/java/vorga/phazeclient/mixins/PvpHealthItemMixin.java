package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.implement.features.modules.hud.PvpHealthHud;
import vorga.phazeclient.implement.features.modules.hud.PvpProjectileHud;

@Mixin(ItemStack.class)
public abstract class PvpHealthItemMixin {
    // Vanilla supplies the original stack here even when the last item was consumed.
    @Inject(method = "applyRemainderAndCooldown", at = @At("HEAD"))
    private void phaze$trackUsedItems(LivingEntity user, ItemStack original, CallbackInfoReturnable<ItemStack> cir) {
        if (user instanceof ClientPlayerEntity && user == MinecraftClient.getInstance().player) {
            PvpHealthHud.getInstance().onItemUsed(original);
            PvpProjectileHud.getInstance().onItemUsed(original);
        }
    }
}
