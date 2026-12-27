package vorga.phazeclient.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.gui.hud.PlayerListHud;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardObjective;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.hud.ExordiumAnimationBridge;
import vorga.phazeclient.implement.features.modules.hud.TabEditor;
import vorga.phazeclient.implement.features.modules.graphics.Animations;
import vorga.phazeclient.implement.menu.MenuScreen;

@Mixin(InGameHud.class)
public class TabAnimationMixin {
    @Shadow @Final private MinecraftClient client;
    @Shadow @Final private PlayerListHud playerListHud;

    @Unique private boolean phaze$tabWasOpenedThisCycle = false;

    @Inject(method = "render", at = @At("HEAD"))
    private void phaze$tabSlideTick(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        TabEditor.getInstance().pollToggle(this.client);
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled()) {
            phaze$tabWasOpenedThisCycle = false;
            return;
        }
        if (this.client == null || this.client.options == null) {
            phaze$tabWasOpenedThisCycle = false;
            return;
        }
        if (this.client.options.hudHidden) {
            module.snapTabClosed();
            phaze$tabWasOpenedThisCycle = false;
            return;
        }

        boolean keyPressed = TabEditor.isListKeyDown(this.client);
        module.tickTabSlide(keyPressed);

        if (keyPressed) {
            if (phaze$vanillaTabListWouldRender()) phaze$tabWasOpenedThisCycle = true;
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void phaze$tabSlideRenderTail(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        if (this.client != null && this.client.currentScreen instanceof MenuScreen) {
            phaze$tabWasOpenedThisCycle = false;
            return;
        }
        Animations module = Animations.getInstance();
        if (module == null || !module.isTabSlideEnabled()) {
            phaze$tabWasOpenedThisCycle = false;
            return;
        }
        if (this.client == null || this.client.options == null || this.client.options.hudHidden) {
            phaze$tabWasOpenedThisCycle = false;
            return;
        }

        boolean keyPressed = TabEditor.isListKeyDown(this.client);
        if (keyPressed) {
            return;
        }
        if (!module.isTabSlideRendering(false)) {
            phaze$tabWasOpenedThisCycle = false;
            return;
        }
        if (!phaze$tabWasOpenedThisCycle) return;

        if (ExordiumAnimationBridge.renderClosingPlayerListFromCache()) {
            return;
        }

        this.playerListHud.setVisible(true);
        Scoreboard scoreboard = this.client.world == null ? null : this.client.world.getScoreboard();
        ScoreboardObjective objective = scoreboard == null ? null
                : scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.LIST);
        try {
            this.playerListHud.render(context, context.getScaledWindowWidth(), scoreboard, objective);
        } finally {
            this.playerListHud.setVisible(false);
        }
    }

    @WrapOperation(method = "renderPlayerList", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/option/KeyBinding;isPressed()Z"))
    private boolean phaze$tabToggle(KeyBinding key, Operation<Boolean> operation) {
        return TabEditor.isListKeyDown(this.client);
    }

    @Unique
    private boolean phaze$vanillaTabListWouldRender() {
        if (this.client == null || this.client.player == null) return false;
        if (!this.client.isInSingleplayer()) return true;
        if (this.client.player.networkHandler != null
                && this.client.player.networkHandler.getListedPlayerListEntries().size() > 1) return true;
        if (this.client.world != null) {
            Scoreboard scoreboard = this.client.world.getScoreboard();
            if (scoreboard != null
                    && scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.LIST) != null) return true;
        }
        return false;
    }
}
