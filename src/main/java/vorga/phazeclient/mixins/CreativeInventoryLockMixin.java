package vorga.phazeclient.mixins;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.inventory.LockSlot;

@Mixin(CreativeInventoryScreen.class)
public abstract class CreativeInventoryLockMixin {
    @Inject(method = "onMouseClick(Lnet/minecraft/screen/slot/Slot;IILnet/minecraft/screen/slot/SlotActionType;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void phaze$protectDrop(Slot slot, int slotId, int button, SlotActionType action, CallbackInfo ci) {
        if (action != SlotActionType.THROW || slot == null) return;
        var player = MinecraftClient.getInstance().player;
        if (player == null || slot.inventory != player.getInventory()) return;
        LockSlot lock = LockSlot.getInstance();
        int index = slot.getIndex();
        if (((CreativeInventoryScreen) (Object) this).isInventoryTabSelected()) {
            if (index == PlayerScreenHandler.OFFHAND_ID) {
                if (lock.isOffhandLocked()) ci.cancel();
                return;
            }
            index -= PlayerScreenHandler.HOTBAR_START;
        }
        if (lock.isHotbarSlotLocked(index)) ci.cancel();
    }
}
