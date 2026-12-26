package vorga.phazeclient.mixins;

import net.minecraft.entity.projectile.PersistentProjectileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PersistentProjectileEntity.class)
public interface PvpArrowAccessor {
    @Invoker("isInGround") boolean phaze$embedded();
}
