package vorga.phazeclient.mixins;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vorga.phazeclient.implement.features.modules.overlay.Saturation;

import java.util.Optional;

@Mixin(ItemStack.class)
public abstract class SaturationTooltipMixin {
    @Inject(method = "getTooltipData", at = @At("RETURN"), cancellable = true)
    private void phaze$foodTooltip(CallbackInfoReturnable<Optional<TooltipData>> result) {
        ItemStack stack = (ItemStack) (Object) this;
        if (result.getReturnValue().isPresent() || !stack.contains(DataComponentTypes.FOOD)) return;
        TooltipData tooltip = Saturation.getInstance().tooltip(stack);
        if (tooltip != null) result.setReturnValue(Optional.of(tooltip));
    }
}
