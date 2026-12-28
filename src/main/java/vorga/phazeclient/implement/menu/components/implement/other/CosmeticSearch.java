package vorga.phazeclient.implement.menu.components.implement.other;

import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.implement.menu.TextInput;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Single-line catalog filter. Changes invalidate the scroll position, focus changes do not. */
final class CosmeticSearch {
    private static final int LIMIT = 128;
    private final Runnable onEdit;
    private String query = "";
    private boolean focused;
    private boolean selectAll;

    CosmeticSearch(Runnable onEdit) {
        this.onEdit = onEdit;
    }

    String query() { return query; }
    boolean focused() { return focused; }
    boolean selected() { return selectAll; }

    void focus(boolean value) {
        focused = value;
        selectAll = false;
    }

    private void edit(String value) {
        query = value;
        selectAll = false;
        onEdit.run();
    }

    boolean type(int codePoint) {
        if (!focused) return false;
        if (TextInput.printable(codePoint) && (selectAll || query.codePointCount(0, query.length()) < LIMIT)) {
            edit((selectAll ? "" : query) + Character.toString(codePoint));
        }
        return true;
    }

    boolean key(int key, boolean control, Supplier<String> paste, Consumer<String> copy) {
        if (!focused) return false;
        if (control && key == GLFW.GLFW_KEY_A) {
            selectAll = true;
        } else if (control && selectAll && (key == GLFW.GLFW_KEY_C || key == GLFW.GLFW_KEY_X)) {
            copy.accept(query);
            if (key == GLFW.GLFW_KEY_X) edit("");
        } else if (key == GLFW.GLFW_KEY_BACKSPACE && !query.isEmpty()) {
            edit(selectAll ? "" : query.substring(0, query.offsetByCodePoints(query.length(), -1)));
        } else if (control && key == GLFW.GLFW_KEY_V) {
            String clipboard = TextInput.filter(paste.get(), LIMIT);
            if (!clipboard.isEmpty()) edit(TextInput.filter((selectAll ? "" : query) + clipboard, LIMIT));
        } else if (key == GLFW.GLFW_KEY_ENTER) {
            focus(false);
        }
        return true;
    }
}
