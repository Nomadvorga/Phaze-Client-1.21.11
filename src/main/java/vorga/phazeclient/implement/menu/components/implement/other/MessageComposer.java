package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.implement.menu.TextInput;

import java.util.function.Consumer;

/** UI-thread editor. Network callbacks publish a result only to their own send attempt. */
final class MessageComposer {
    private static final int MAX_INPUT_CODEPOINTS = 255;
    private static final long SEND_COOLDOWN_MS = 5_000L;
    private String input = "";
    private int cursor;
    private int selectionAnchor;
    private long nextSendAt;
    private Pending pending;

    enum Result { SENT, FAILED, UPLOAD_FAILED }

    static final class Pending implements Consumer<Boolean> {
        private volatile Result result;

        @Override
        public void accept(Boolean success) {
            result = Boolean.TRUE.equals(success) ? Result.SENT : Result.FAILED;
        }

        void uploadFailed() {
            result = Result.UPLOAD_FAILED;
        }
    }

    String text() { return input; }
    int cursor() { return cursor; }
    boolean pending() { return pending != null; }
    long remaining(long now) { return Math.max(0L, nextSendAt - now); }
    boolean idle(long now) { return !pending() && remaining(now) == 0L; }
    boolean canSend(long now) { return idle(now) && !input.isBlank(); }

    Pending beginSend() {
        if (pending()) throw new IllegalStateException("Message already pending");
        pending = new Pending();
        return pending;
    }

    Result applyResult(long now) {
        if (pending == null) return null;
        Result result = pending.result;
        if (result == null) return null;
        pending = null;
        if (result == Result.SENT) {
            reset();
            nextSendAt = now + SEND_COOLDOWN_MS;
        }
        return result;
    }

    void reset() {
        pending = null;
        input = "";
        cursor = selectionAnchor = 0;
    }

    void selectAll() {
        selectionAnchor = 0;
        cursor = input.length();
    }

    void moveTo(int position, boolean extend) {
        cursor = TextInput.boundary(input, position);
        if (!extend) selectionAnchor = cursor;
    }

    void moveBy(int direction, boolean extend) {
        if (direction < 0 ? cursor > 0 : cursor < input.length()) {
            moveTo(input.offsetByCodePoints(cursor, direction), extend);
        } else if (!extend) {
            selectionAnchor = cursor;
        }
    }

    void delete(boolean backwards) {
        if (pending()) return;
        if (!hasSelection()) moveBy(backwards ? -1 : 1, true);
        if (hasSelection()) replace(selectionStart(), selectionEnd(), "");
    }

    void replaceSelection(String value) {
        if (value == null || value.isEmpty()) return;
        String filtered = TextInput.filter(value.replace('\r', ' ').replace('\n', ' '), MAX_INPUT_CODEPOINTS + 1);
        if (!filtered.isEmpty()) replace(selectionStart(), selectionEnd(), filtered);
    }

    boolean applyMention(int mentionAt, String username) {
        if (mentionAt < 0 || mentionAt >= input.length() || input.charAt(mentionAt) != '@' || cursor < mentionAt) return false;
        int end = cursor;
        while (end < input.length() && isNameChar(input.charAt(end))) end++;
        if (end < input.length() && input.charAt(end) == ' ') end++;
        return replace(mentionAt, end, "@" + username + " ");
    }

    private boolean replace(int start, int end, String value) {
        if (pending()) return false;
        String candidate = input.substring(0, start) + value + input.substring(end);
        if (candidate.codePointCount(0, candidate.length()) > MAX_INPUT_CODEPOINTS) return false;
        input = candidate;
        moveTo(start + value.length(), false);
        return true;
    }

    boolean hasSelection() {
        return selectionStart() != selectionEnd();
    }

    int selectionStart() {
        return Math.min(cursor, selectionAnchor);
    }

    int selectionEnd() {
        return Math.max(cursor, selectionAnchor);
    }

    String selectedText() {
        return input.substring(selectionStart(), selectionEnd());
    }

    static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }
}
