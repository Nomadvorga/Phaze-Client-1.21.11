package vorga.phazeclient.implement.messenger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared wire conventions for waypoint attachments and the current world. */
final class MessengerWorldKeys {
    static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} #().-]{0,23}");
    private static final Pattern LEGACY_FUNTIME = Pattern.compile("Анархия-(\\d{1,4})");

    private MessengerWorldKeys() {}

    static String keyOf(String host) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(("phaze-server-v1:" + host).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception unavailable) {
            return null;
        }
    }

    static String normalize(String label) {
        if (label == null) return null;
        Matcher legacy = LEGACY_FUNTIME.matcher(label);
        return legacy.matches() ? "Анархия " + legacy.group(1) : label;
    }

    static boolean isValidLabel(String label) {
        return label != null && LABEL.matcher(label).matches();
    }
}
