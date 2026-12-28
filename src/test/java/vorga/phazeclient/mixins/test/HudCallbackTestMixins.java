package vorga.phazeclient.mixins.test;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vorga.phazeclient.implement.features.modules.hud.HudEditorInput;
import vorga.phazeclient.implement.hud.CustomHudRenderer;

/** Explicit -PhudEditorCallbacks for the complete suite or -PhudEditorOnly. Native input remains the default. */
public final class HudCallbackTestMixins {
    private HudCallbackTestMixins() {}

    @Mixin(Mouse.class)
    public abstract static class Buttons implements HudEditorInput.ButtonState {
        @Unique private boolean phazeTest$held;

        @Inject(method = "onMouseButton(JLnet/minecraft/client/input/MouseInput;I)V", at = @At("HEAD"))
        private void phazeTest$observe(long window, MouseInput input, int action, CallbackInfo ci) {
            if (input.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && window == MinecraftClient.getInstance().getWindow().getHandle()) {
                phazeTest$held = action == GLFW.GLFW_PRESS;
            }
        }

        @Override
        public boolean phazeTest$leftDown() { return phazeTest$held; }
    }

    @Mixin(value = CustomHudRenderer.class, remap = false)
    public abstract static class Poll {
        // Fabric dispatches Minecraft callbacks without changing GLFW's physical button state.
        @Redirect(method = {"mousePressed", "sampleFrame"}, require = 3, allow = 3,
                at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwGetMouseButton(JI)I"))
        private static int phazeTest$button(long window, int button) {
            MinecraftClient client = MinecraftClient.getInstance();
            if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || window != client.getWindow().getHandle()) {
                return GLFW.glfwGetMouseButton(window, button);
            }
            var state = (HudEditorInput.ButtonState) (Object) client.mouse;
            return state.phazeTest$leftDown() ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE;
        }
    }
}
