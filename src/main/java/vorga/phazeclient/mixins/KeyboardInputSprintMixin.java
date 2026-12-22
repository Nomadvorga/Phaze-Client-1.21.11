package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.input.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;
import vorga.phazeclient.implement.features.modules.other.AutoSprint;
import vorga.phazeclient.implement.features.modules.other.ShiftTap;

@Mixin(KeyboardInput.class)
public abstract class KeyboardInputSprintMixin {
    @ModifyExpressionValue(method = "tick", require = 1, allow = 1,
            slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/option/GameOptions;sneakKey:Lnet/minecraft/client/option/KeyBinding;"),
                    to = @At(value = "FIELD", target = "Lnet/minecraft/client/option/GameOptions;sprintKey:Lnet/minecraft/client/option/KeyBinding;")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/option/KeyBinding;isPressed()Z"))
    private boolean phaze$sneakInput(boolean held) {
        return ShiftTap.getInstance().sampleSneak() || held;
    }

    @ModifyExpressionValue(method = "tick", require = 1, allow = 1,
            slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/option/GameOptions;sprintKey:Lnet/minecraft/client/option/KeyBinding;")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/option/KeyBinding;isPressed()Z"))
    private boolean phaze$sprintInput(boolean held) {
        return held || AutoSprint.getInstance().isEnabled();
    }
}
