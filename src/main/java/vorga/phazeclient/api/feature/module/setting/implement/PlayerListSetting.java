package vorga.phazeclient.api.feature.module.setting.implement;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class PlayerListSetting extends TextSetting {
    public static final int LIMIT = 32;
    private static final Pattern USERNAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private List<String> names = List.of();

    public PlayerListSetting(String id, String description) {
        super(id, description);
        setText("");
    }

    public List<String> names() { return names; }

    public boolean contains(String name) {
        for (String saved : names) if (saved.equalsIgnoreCase(name)) return true;
        return false;
    }

    public static boolean valid(String name) {
        return name != null && USERNAME.matcher(name).matches();
    }

    public boolean add(String input) {
        String name = input.strip();
        if (names.size() >= LIMIT || !valid(name) || contains(name)) return false;
        setText(names.isEmpty() ? name : getText() + "," + name);
        return true;
    }

    public void remove(String name) {
        var remaining = new ArrayList<>(names);
        if (remaining.removeIf(name::equalsIgnoreCase)) setText(String.join(",", remaining));
    }

    @Override public PlayerListSetting setText(String value) {
        var parsed = new ArrayList<String>();
        if (value != null) {
            for (String token : value.split(",", LIMIT + 1)) {
                String name = token.strip();
                if (valid(name) && parsed.stream().noneMatch(name::equalsIgnoreCase)) parsed.add(name);
                if (parsed.size() == LIMIT) break;
            }
        }
        names = List.copyOf(parsed);
        super.setText(String.join(",", names));
        return this;
    }
}
