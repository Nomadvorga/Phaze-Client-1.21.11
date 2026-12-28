package vorga.phazeclient.implement.menu.components.implement.other;

import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.base.util.MessengerPrefs;
import vorga.phazeclient.base.util.MessengerService;

import java.util.function.Supplier;

/** Coordinates focus and keyboard priority across the note, nickname, group name and message draft. */
final class MessengerFields {
    private final MessengerService service;
    private final MessengerActions actions;
    private final MessengerFeedback feedback;
    private final Supplier<MessengerPrefs> preferences;
    final MessageComposer composer = new MessageComposer();
    boolean inputFocused;
    boolean draggingSelection;
    boolean attachOpen;
    private String noteUserId;
    final MessengerTextField nickField = new MessengerTextField(21,
            codePoint -> codePoint < 128 && (Character.isLetterOrDigit(codePoint) || codePoint == '_' || codePoint == '#'));
    final MessengerTextField noteField = new MessengerTextField(MessengerPrefs.NOTE_MAX, codePoint -> true);

    MessengerFields(MessengerService service, MessengerActions actions, MessengerFeedback feedback,
                    Supplier<MessengerPrefs> preferences) {
        this.service = service;
        this.actions = actions;
        this.feedback = feedback;
        this.preferences = preferences;
    }

    boolean editingNote() { return noteUserId != null; }

    String note(String userId) { return preferences.get().note(userId); }

    void startNoteEdit(String userId) {
        noteUserId = userId;
        noteField.setValue(preferences.get().note(userId));
        noteField.setFocused(true);
        inputFocused = false;
    }

    void finishNoteEdit() {
        String userId = noteUserId;
        if (userId == null) return;
        noteUserId = null;
        noteField.setFocused(false);
        if (!service.isSelf(userId)) preferences.get().setNote(userId, noteField.value());
    }

    void addFriendByNick() {
        String draft = nickField.value();
        String nick = draft.strip();
        if (nick.isEmpty() || actions.nick.pending()) return;
        service.addFriendByUsername(nick, actions.nick.begin((success, status) -> {
            feedback.showFriendResult(success, status);
            if (success && draft.equals(nickField.value())) nickField.setValue("");
        }));
    }

    private static boolean blur(MessengerTextField field) {
        field.setFocused(false);
        return false;
    }

    boolean click(double mouseX, double mouseY, MessengerForms forms, boolean nickVisible) {
        if (noteUserId != null && !noteField.contains(mouseX, mouseY)) finishNoteEdit();
        boolean nameVisible = forms.hasName();
        boolean nameHit = nameVisible ? forms.name().mouseClicked(mouseX, mouseY) : blur(forms.name());
        boolean nickHit = nickVisible ? nickField.mouseClicked(mouseX, mouseY) : blur(nickField);
        boolean noteHit = noteUserId != null && noteField.mouseClicked(mouseX, mouseY);
        if (nameHit || nickHit || noteHit) {
            inputFocused = false;
            return true;
        }
        return false;
    }

    boolean keyPressed(int keyCode, int modifiers, MessengerForms forms) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (noteUserId != null) {
                finishNoteEdit();
                return true;
            }
            if (forms.name().focused() || nickField.focused()) {
                forms.name().setFocused(false);
                nickField.setFocused(false);
                return true;
            }
            return false;
        }
        boolean enter = keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER;
        if (noteUserId != null) {
            if (enter) finishNoteEdit();
            else noteField.keyPressed(keyCode, modifiers);
            return true;
        }
        if (forms.name().focused()) {
            if (enter) forms.submit();
            else if (!forms.pending()) forms.name().keyPressed(keyCode, modifiers);
            return true;
        }
        if (nickField.focused()) {
            if (enter) addFriendByNick();
            else nickField.keyPressed(keyCode, modifiers);
            return true;
        }
        return false;
    }

    boolean charTyped(int chr, MessengerForms forms) {
        MessengerTextField field = noteUserId != null ? noteField
                : forms.name().focused() ? forms.name() : nickField.focused() ? nickField : null;
        if (field != null) {
            if (field != forms.name() || !forms.pending()) field.charTyped(chr);
            return true;
        }
        return false;
    }
}
