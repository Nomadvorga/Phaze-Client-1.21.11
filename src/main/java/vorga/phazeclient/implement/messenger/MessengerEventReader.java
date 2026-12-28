package vorga.phazeclient.implement.messenger;

import java.io.IOException;
import java.io.Reader;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Bounded SSE framing for one decoded response. No pending data crosses a disconnect. */
final class MessengerEventReader {
    private static final int MAX_LINE_CHARS = 256 * 1024;
    private static final int MAX_DATA_CHARS = 1024 * 1024;

    private final BiConsumer<String, String> events;
    private final StringBuilder line = new StringBuilder();
    private String event = "";
    private StringBuilder data;

    MessengerEventReader(BiConsumer<String, String> events) {
        this.events = events;
    }

    void read(Reader reader, BooleanSupplier current, Runnable activity) throws IOException {
        // readLine() can allocate an unbounded string. Both limits apply after decompression.
        char[] buffer = new char[8192];
        boolean first = true, afterCR = false;
        while (current.getAsBoolean()) {
            int count = reader.read(buffer);
            if (count < 0) return; // Only a blank line commits the event.
            if (count == 0) continue;
            activity.run();
            for (int i = 0; i < count; i++) {
                char ch = buffer[i];
                if (first) {
                    first = false;
                    if (ch == '\uFEFF') continue;
                }
                boolean skip = afterCR && ch == '\n';
                afterCR = ch == '\r';
                if (skip) continue;
                if (ch == '\n' || ch == '\r') {
                    if (!current.getAsBoolean()) return;
                    finishLine();
                    line.setLength(0);
                } else {
                    if (line.length() >= MAX_LINE_CHARS) throw new IOException("SSE line too long");
                    line.append(ch);
                }
            }
        }
    }

    private void finishLine() throws IOException {
        if (line.isEmpty()) {
            if (data != null) events.accept(event.isEmpty() ? "message" : event, data.toString());
            data = null;
            event = "";
            return;
        }
        if (line.charAt(0) == ':') return;
        int colon = line.indexOf(":");
        int nameLength = colon < 0 ? line.length() : colon;
        int start = colon < 0 ? line.length() : colon + 1;
        // Only one optional ASCII space belongs to the delimiter. All other whitespace is payload.
        if (start < line.length() && line.charAt(start) == ' ') start++;
        if (nameLength == 5 && line.indexOf("event") == 0) {
            event = line.substring(start);
        } else if (nameLength == 4 && line.indexOf("data") == 0) {
            if (data == null) data = new StringBuilder();
            else {
                if (data.length() + 1 + line.length() - start > MAX_DATA_CHARS) {
                    throw new IOException("SSE event too large");
                }
                data.append('\n');
            }
            data.append(line, start, line.length());
        }
    }
}
