package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.InactivityFpsLimiter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import vorga.phazeclient.implement.menu.MenuUiSettings;

@Mixin(InactivityFpsLimiter.class)
public class InactivityFpsLimiterMixin {
    @Shadow @Final private MinecraftClient client;

    @WrapMethod(method = "update")
    private int phaze$applyCustomGuiFpsLimit(Operation<Integer> original) {
        if (client != null && MenuUiSettings.limitsMenuFps(client) && client.getWindow() != null
                && !client.getWindow().isMinimized()) {
            return MenuUiSettings.getInstance().getGuiFpsLimit();
        }
        return original.call();
    }
}
