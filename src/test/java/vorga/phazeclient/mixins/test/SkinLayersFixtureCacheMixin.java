package vorga.phazeclient.mixins.test;

import net.minecraft.client.texture.PlayerSkinCache;
import net.minecraft.component.type.ProfileComponent;
import net.minecraft.entity.player.SkinTextures;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.testsupport.SkinLayersFixtureSkin;

/** Routes only the synthetic fixture profile to its local texture. */
@Mixin(PlayerSkinCache.class)
public abstract class SkinLayersFixtureCacheMixin {
    @Inject(method = "get", at = @At("HEAD"), cancellable = true, require = 1)
    private void phazeTest$profileSkin(ProfileComponent profile, CallbackInfoReturnable<PlayerSkinCache.Entry> cir) {
        if (SkinLayersFixtureSkin.current != null && profile.getGameProfile().id().equals(SkinLayersFixtureSkin.profileId)) {
            cir.setReturnValue(((PlayerSkinCache)(Object)this).new Entry(profile.getGameProfile(),
                    SkinLayersFixtureSkin.current, SkinTextures.SkinOverride.EMPTY));
        }
    }
}
