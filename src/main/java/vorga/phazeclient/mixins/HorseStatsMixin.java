package vorga.phazeclient.mixins;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.HorseScreen;
import net.minecraft.client.gui.screen.ingame.MountScreen;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.MountScreenHandler;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.HorseStatsHud;

@Mixin(MountScreen.class)
public abstract class HorseStatsMixin extends HandledScreen<MountScreenHandler> {
    @Shadow protected LivingEntity mount;
    @Shadow @Final protected int slotColumnCount;

    protected HorseStatsMixin(MountScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
    }

    @Inject(method = "drawBackground", at = @At("TAIL"))
    private void phaze$drawHorseStats(DrawContext context, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        if (!((Object) this instanceof HorseScreen) || !(mount instanceof AbstractHorseEntity horse)) return;
        HorseStatsHud stats = HorseStatsHud.getInstance();
        if (stats.isEnabled()) {
            stats.draw(context, textRenderer, horse, slotColumnCount > 0, x, y, titleX + textRenderer.getWidth(title));
        }
    }
}
