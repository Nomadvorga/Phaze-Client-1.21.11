package vorga.phazeclient.mixins;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.api.system.cursor.CursorManager;

/**
 * Brackets custom-GUI requests on explicitly owned screen roots.
 * Minecraft applies the resulting DrawContext cursor after rendering.
 */
@Mixin(Screen.class)
public abstract class ScreenCursorMixin {

    /** {@code renderWithTooltip} is final, so overriding screens cannot skip the bracket. */
    @Inject(method = "renderWithTooltip", at = @At("HEAD"))
    private void phaze$cursorBeginFrame(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        if (CursorManager.ownsCursor(self)) CursorManager.beginFrame(self);
    }

    @Inject(method = "renderWithTooltip", at = @At("TAIL"))
    private void phaze$cursorEndFrame(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        if (CursorManager.ownsCursor(self)) CursorManager.endFrame(self, context);
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void phaze$cursorOnRemoved(CallbackInfo ci) {
        if (CursorManager.ownsCursor((Screen) (Object) this)) CursorManager.reset();
    }
}
