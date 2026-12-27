package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.MessengerService.Friend;
import vorga.phazeclient.base.util.MessengerService.Message;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** The message store and block list publish immutable snapshots. Mouse hits use the last drawn layout. */
final class MessageTimeline {
    static final float MESSAGE_ROW = 22.0F;
    static final float MESSAGE_AVATAR_SIZE = 17.0F;
    static final float MESSAGE_TEXT_X = 22.0F;
    static final float MESSAGE_TEXT_TOP = 11.0F;
    static final float MESSAGE_TEXT_SIZE = 6.0F;
    static final float MESSAGE_LINE_STEP = 8.0F;
    static final float MESSAGE_ROW_GAP = MESSAGE_ROW - MESSAGE_TEXT_TOP - MESSAGE_LINE_STEP;
    static final float MESSAGE_TEXT_RIGHT_INSET = 2.0F;
    static final float ATTACH_HEIGHT = 26.0F;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());

    interface Width {
        float measure(String text, float size);
    }

    static final class Row {
        final Message message;
        final String avatarKey, senderKey, attachmentKey, time;
        final boolean hidden;
        final List<String> lines;
        final float height;
        float cardTextWidth = -1.0F;
        String cardLanguage, cardTitle, cardDetail;
        String actionLabel;
        float actionWidth;

        Row(Message message, boolean hidden, List<String> lines) {
            this.message = message;
            this.hidden = hidden;
            this.lines = lines;
            avatarKey = "message-avatar:" + message.id();
            senderKey = "sender:" + message.senderId();
            attachmentKey = "attachment:" + message.id();
            time = TIME.format(Instant.ofEpochMilli(message.createdAt()));
            height = MESSAGE_TEXT_TOP + MESSAGE_ROW_GAP + (card() ? ATTACH_HEIGHT + 2.0F : lines.size() * MESSAGE_LINE_STEP);
        }

        boolean card() {
            return !hidden && message.attachment() != null;
        }
    }

    private final Width metrics;
    private String chat;
    private List<Message> snapshot;
    private List<Friend> blocked;
    private String hiddenText;
    private float width, totalHeight, drawnTop;
    private double scroll;
    private List<Row> rows = List.of();

    MessageTimeline(Width metrics) {
        this.metrics = metrics;
    }

    void reset() {
        chat = null;
        snapshot = null;
        blocked = null;
        rows = List.of();
        totalHeight = 0;
        scroll = 0;
    }

    void scrollBy(double amount) {
        scroll = Math.max(0.0D, scroll + amount * MESSAGE_ROW);
    }

    boolean matches(String id, List<Message> list, List<Friend> muted, float rowWidth, String placeholder) {
        return list == snapshot && blocked == muted && rowWidth == width && Objects.equals(chat, id)
                && Objects.equals(placeholder, hiddenText);
    }

    void layout(String id, List<Message> list, List<Friend> muted, float rowWidth, String placeholder,
                float top, float bottom) {
        if (!matches(id, list, muted, rowWidth, placeholder)) {
            boolean same = Objects.equals(chat, id);
            boolean reuse = same && width == rowWidth && blocked == muted && Objects.equals(placeholder, hiddenText);
            float textWidth = Math.max(30.0F, rowWidth - MESSAGE_TEXT_X - MESSAGE_TEXT_RIGHT_INSET);
            List<Row> next = new ArrayList<>(list.size());
            float height = 0;
            int previous = 0;
            for (Message message : list) {
                // Messages are ordered by ID. Trimming the oldest row must not invalidate every remaining line.
                while (reuse && previous < rows.size() && rows.get(previous).message.id() < message.id()) previous++;
                Row row;
                if (reuse && previous < rows.size() && rows.get(previous).message == message) {
                    row = rows.get(previous++);
                } else {
                    boolean hidden = false;
                    for (Friend friend : muted) if (friend.id().equals(message.senderId())) { hidden = true; break; }
                    List<String> lines = !hidden && message.attachment() != null ? List.of()
                            : wrapText(hidden ? placeholder : message.text(), textWidth, MESSAGE_TEXT_SIZE);
                    row = new Row(message, hidden, lines);
                }
                next.add(row);
                height += row.height;
            }
            if (!same) scroll = 0;
            else if (scroll > 0 && reuse && !rows.isEmpty() && !next.isEmpty()) {
                // Anchor to the last retained message even at the history limit where total height can stay equal.
                long tail = rows.getLast().message.id();
                for (int i = next.size() - 1; i >= 0 && next.get(i).message.id() > tail; i--) scroll += next.get(i).height;
            }
            chat = id;
            snapshot = list;
            blocked = muted;
            width = rowWidth;
            hiddenText = placeholder;
            totalHeight = height;
            rows = next;
        }
        scroll = Math.max(0, Math.min(Math.max(0, totalHeight - (bottom - top)), scroll));
        drawnTop = bottom - totalHeight + (float) scroll;
    }

    int size() { return rows.size(); }
    Row row(int index) { return rows.get(index); }
    float top() { return drawnTop; }

    private List<String> wrapText(String text, float width, float size) {
        String value = text == null ? "" : text.replace('\r', ' ').replace('\n', ' ');
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : value.split(" ", -1)) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (metrics.measure(candidate, size) <= width) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            if (!line.isEmpty()) {
                lines.add(line.toString());
                line.setLength(0);
            }
            String rest = word;
            while (!rest.isEmpty() && metrics.measure(rest, size) > width) {
                int end = rest.offsetByCodePoints(0, 1);
                while (end < rest.length()) {
                    int next = rest.offsetByCodePoints(end, 1);
                    if (metrics.measure(rest.substring(0, next), size) > width) break;
                    end = next;
                }
                lines.add(rest.substring(0, end));
                rest = rest.substring(end);
            }
            line.append(rest);
        }
        if (!line.isEmpty() || lines.isEmpty()) lines.add(line.toString());
        return List.copyOf(lines);
    }
}
