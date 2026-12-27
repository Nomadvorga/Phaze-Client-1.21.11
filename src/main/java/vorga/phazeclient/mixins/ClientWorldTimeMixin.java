package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import vorga.phazeclient.implement.features.modules.world.TimeChanger;

@Mixin(World.class)
public abstract class ClientWorldTimeMixin {
    // ClientWorld.tickTime increments Properties directly. Leave that clock and the server untouched.
    @ModifyReturnValue(method = "getTimeOfDay", at = @At("RETURN"), require = 1)
    private long phaze$displayTime(long actualTime) {
        if (!((Object) this instanceof ClientWorld)) return actualTime;
        return TimeChanger.getInstance().displayTime(actualTime);
    }
}
