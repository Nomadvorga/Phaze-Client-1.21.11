package vorga.phazeclient.implement.menu.components.implement.other;

import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.implement.menu.TextInput;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Dispatches keystrokes once the view has routed focus to the composer. */
final class MessengerInput {
    private final MessageComposer composer;
    private final MessengerMentions mentions;
    private final Runnable submit;
    private final Supplier<String> paste;
    private final Consumer<String> copy;

    MessengerInput(MessageComposer composer, MessengerMentions mentions, Runnable submit,
                   Supplier<String> paste, Consumer<String> copy) {
        this.composer = composer;
        this.mentions = mentions;
        this.submit = submit;
        this.paste = paste;
        this.copy = copy;
    }

    boolean keyPressed(int keyCode, int modifiers) {
        boolean enter = keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER;
        if (mentions.size() > 0) {
            if (keyCode == GLFW.GLFW_KEY_UP || keyCode == GLFW.GLFW_KEY_DOWN) {
                mentions.select(mentions.index() + (keyCode == GLFW.GLFW_KEY_UP ? -1 : 1));
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_TAB || enter) {
                mentions.apply(composer, mentions.index());
                return true;
            }
        }
        boolean control = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0;
        boolean extend = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0;
        switch (keyCode) {
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> submit.run();
            case GLFW.GLFW_KEY_BACKSPACE -> composer.delete(true);
            case GLFW.GLFW_KEY_DELETE -> composer.delete(false);
            case GLFW.GLFW_KEY_LEFT -> composer.moveBy(-1, extend);
            case GLFW.GLFW_KEY_RIGHT -> composer.moveBy(1, extend);
            case GLFW.GLFW_KEY_HOME -> composer.moveTo(0, extend);
            case GLFW.GLFW_KEY_END -> composer.moveTo(composer.text().length(), extend);
            default -> { return control && shortcut(keyCode); }
        }
        return true;
    }

    private boolean shortcut(int keyCode) {
        switch (keyCode) {
            case GLFW.GLFW_KEY_A -> composer.selectAll();
            case GLFW.GLFW_KEY_C -> {
                if (composer.hasSelection()) copy.accept(composer.selectedText());
            }
            case GLFW.GLFW_KEY_X -> {
                if (!composer.pending() && composer.hasSelection()) {
                    copy.accept(composer.selectedText());
                    composer.delete(true);
                }
            }
            case GLFW.GLFW_KEY_V -> {
                if (!composer.pending()) composer.replaceSelection(paste.get());
            }
            default -> { return false; }
        }
        return true;
    }

    boolean charTyped(int chr) {
        if (composer.pending() || !TextInput.printable(chr)) return false;
        composer.replaceSelection(Character.toString(chr));
        return true;
    }
}
