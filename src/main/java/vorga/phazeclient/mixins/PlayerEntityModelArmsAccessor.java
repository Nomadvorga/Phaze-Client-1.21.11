package vorga.phazeclient.mixins;

import net.minecraft.client.render.entity.model.PlayerEntityModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PlayerEntityModel.class)
public interface PlayerEntityModelArmsAccessor {
    @Accessor("thinArms") boolean phaze$hasThinArms();
}
