package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

/** Client keyboard boundary shared by the composer and the smaller text fields. */
final class MessengerKeyboard {
    private MessengerKeyboard() {}

    static boolean shiftDown() {
        long handle = MinecraftClient.getInstance().getWindow().getHandle();
        return GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
    }

    static String paste() {
        return MinecraftClient.getInstance().keyboard.getClipboard();
    }

    static void copy(String value) {
        MinecraftClient.getInstance().keyboard.setClipboard(value);
    }
}
