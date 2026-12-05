package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.player.SkinTextures;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.testsupport.SkinLayersFixtureSkin;

@Mixin(AbstractClientPlayerEntity.class)
public abstract class SkinLayersFixtureSkinMixin {
    @Inject(method = "getSkin", at = @At("HEAD"), cancellable = true, require = 1)
    private void phazeTest$syntheticSkin(CallbackInfoReturnable<SkinTextures> cir) {
        if ((Object)this == MinecraftClient.getInstance().player && SkinLayersFixtureSkin.current != null)
            cir.setReturnValue(SkinLayersFixtureSkin.current);
    }
}
