package vorga.phazeclient.implement.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** Shared scalar rules for profiles, HUD transforms and the module clipboard. */
final class ConfigScalars {
    private ConfigScalars() {}

    // Gson also unwraps single-element arrays in getAs*(). A setting must be a scalar.
    private static JsonPrimitive scalar(JsonElement value) {
        if (value == null || !value.isJsonPrimitive()) throw new IllegalArgumentException("Expected a scalar");
        return value.getAsJsonPrimitive();
    }

    static String text(JsonElement value) {
        return scalar(value).getAsString();
    }

    static boolean bool(JsonElement value) {
        String text = text(value);
        if ("true".equalsIgnoreCase(text)) return true;
        if ("false".equalsIgnoreCase(text)) return false;
        throw new IllegalArgumentException("Expected true or false");
    }

    static float finite(JsonElement value) {
        float number = scalar(value).getAsFloat();
        if (!Float.isFinite(number)) throw new IllegalArgumentException("Expected a finite number");
        return number;
    }

    static double finiteDouble(JsonElement value) {
        double number = scalar(value).getAsDouble();
        if (!Double.isFinite(number)) throw new IllegalArgumentException("Expected a finite number");
        return number;
    }

    static int integer(JsonElement value) {
        return exactInt(value, Integer.MAX_VALUE);
    }

    // Older exports may encode the same ARGB bits as a signed or unsigned decimal.
    static int argb(JsonElement value) {
        return exactInt(value, 0xffff_ffffL);
    }

    private static int exactInt(JsonElement value, long maximum) {
        try {
            long result = scalar(value).getAsBigDecimal().longValueExact();
            if (result < Integer.MIN_VALUE || result > maximum) throw new IllegalArgumentException("Integer out of range");
            return (int) result;
        } catch (ArithmeticException | NumberFormatException ex) {
            throw new IllegalArgumentException("Expected an exact integer", ex);
        }
    }
}
