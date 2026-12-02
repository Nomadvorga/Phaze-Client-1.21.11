package vorga.phazeclient.api.feature.module.setting;

import java.util.List;
import java.util.Locale;

/** Stateful Tab cycling within one brace-delimited variable, independent of the GUI. */
public final class BraceCompletion {
    public record Result(String text, int cursor) { }

    private String previousText;
    private int previousCursor = -1;
    private int start;
    private int end;
    private String suffix;
    private List<String> matches = List.of();
    private int index;

    public void reset() {
        previousText = null;
        previousCursor = -1;
        matches = List.of();
    }

    /** Null means ordinary Tab handling should continue. The caret may also follow a closing brace. */
    public Result complete(String text, int cursor, boolean backwards, List<String> tokens, int maximumLength) {
        if (text == null || cursor < 0 || cursor > text.length() || tokens.isEmpty()) {
            reset();
            return null;
        }
        boolean cycling = text.equals(previousText) && cursor == previousCursor && !matches.isEmpty();
        if (!cycling) {
            reset();
            int searchFrom = cursor > 0 && text.charAt(cursor - 1) == '}' ? cursor - 2 : cursor - 1;
            start = text.lastIndexOf('{', searchFrom);
            if (start < 0) return null;
            int closing = text.indexOf('}', start + 1);
            if (closing >= 0 && cursor > closing + 1) return null;
            end = closing < 0 ? cursor : closing + 1;
            String body = text.substring(start + 1, closing < 0 ? cursor : closing);
            int fallback = body.indexOf('|');
            String prefix = fallback < 0 ? body : body.substring(0, fallback);
            if (cursor < start + 1 || (fallback >= 0 && cursor > start + 1 + fallback && cursor != end)
                    || !prefix.matches("[A-Za-z_]*")) return null;
            suffix = fallback < 0 ? "}" : body.substring(fallback) + "}";
            String normalized = prefix.toLowerCase(Locale.ROOT);
            matches = tokens.stream().filter(token -> token.startsWith("{") && token.endsWith("}"))
                    .map(token -> token.substring(1, token.length() - 1))
                    .filter(token -> token.startsWith(normalized)).toList();
            if (matches.isEmpty()) return null;
            index = backwards ? matches.size() - 1 : 0;
        } else {
            index = Math.floorMod(index + (backwards ? -1 : 1), matches.size());
        }
        String variable = "{" + matches.get(index);
        String replacement = variable + suffix;
        if (text.length() - (end - start) + replacement.length() > maximumLength) {
            reset();
            return new Result(text, cursor);
        }
        String completed = text.substring(0, start) + replacement + text.substring(end);
        end = start + replacement.length();
        previousText = completed;
        previousCursor = start + variable.length();
        return new Result(completed, previousCursor);
    }
}
