package vorga.phazeclient.implement.menu.components.implement.other;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A menu belongs to one precise editor snapshot. Escape dismisses only that snapshot. */
final class MessengerMentions {
    record Candidate(String id, String username) {}

    private static final int LIMIT = 5;
    private final Consumer<MessengerMentions> collect;
    private final Predicate<String> isSelf;
    private final List<Candidate> matches = new ArrayList<>(LIMIT);
    private String input;
    private int cursor;
    private String conversation;
    private int at = -1;
    private int index;

    MessengerMentions(Consumer<MessengerMentions> collect, Predicate<String> isSelf) {
        this.collect = collect;
        this.isSelf = isSelf;
    }

    boolean update(MessageComposer editor, String chatId) {
        if (chatId == null || editor.pending() || editor.hasSelection()) {
            reset();
            return false;
        }
        if (input == editor.text() && cursor == editor.cursor() && Objects.equals(chatId, conversation)) {
            return !matches.isEmpty();
        }
        int previousAt = at;
        at = editor.mentionStart();
        if (at != previousAt || !Objects.equals(chatId, conversation)) index = 0;
        input = editor.text();
        cursor = editor.cursor();
        conversation = chatId;
        matches.clear();
        if (at >= 0) collect.accept(this);
        if (index >= matches.size()) index = 0;
        return !matches.isEmpty();
    }

    /** Sources are already in display order. Stop scanning as soon as the menu is full. */
    boolean offer(String id, String username) {
        if (matches.size() >= LIMIT) return true;
        if (id == null || username == null || username.isEmpty() || isSelf.test(id)
                || !input.regionMatches(true, at + 1, username, 0, cursor - at - 1)) return false;
        for (int i = 0; i < matches.size(); i++) {
            if (matches.get(i).username().equalsIgnoreCase(username)) return false;
        }
        matches.add(new Candidate(id, username));
        return matches.size() == LIMIT;
    }

    int size() { return matches.size(); }
    Candidate get(int row) { return matches.get(row); }
    int index() { return index; }
    void select(int row) { index = Math.floorMod(row, matches.size()); }

    boolean apply(MessageComposer editor, int row) {
        if (input != editor.text() || cursor != editor.cursor() || row < 0 || row >= matches.size()) return false;
        if (!editor.applyMention(at, get(row).username())) return false;
        reset();
        return true;
    }

    void dismiss() {
        matches.clear();
        index = 0;
    }

    void reset() {
        if (input == null) return;
        dismiss();
        input = null;
        conversation = null;
        at = -1;
    }
}
