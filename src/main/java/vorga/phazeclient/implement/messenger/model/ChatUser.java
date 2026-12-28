package vorga.phazeclient.implement.messenger.model;

public record ChatUser(String id, String username) {
    public static final String ADMIN_USER_ID = "000000000000000000000000000000ad";

    public static boolean isAdmin(String id) {
        return ADMIN_USER_ID.equals(id);
    }

    public boolean matches(String userId) {
        return userId != null && userId.equals(id);
    }

    public boolean mentionedIn(String text) {
        if (text == null || username == null || username.isEmpty()) return false;
        String name = username;
        int from = 0;
        while (true) {
            int at = text.indexOf('@', from);
            if (at < 0) return false;
            int end = at + 1 + name.length();
            boolean before = at == 0 || !isNameChar(text.charAt(at - 1));
            boolean after = end >= text.length() || !isNameChar(text.charAt(end));
            if (before && end <= text.length() && after && text.regionMatches(true, at + 1, name, 0, name.length())) return true;
            from = at + 1;
        }
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }
}
