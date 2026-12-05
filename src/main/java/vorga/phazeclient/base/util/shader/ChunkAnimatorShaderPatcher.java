package vorga.phazeclient.base.util.shader;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ChunkAnimatorShaderPatcher {
    private static final String PATCH_MARKER = "u_PhazeChunkAnimMode";

    private static final Pattern POSITION_ASSIGN = Pattern.compile(
            "(vec3\\s+(\\w+)\\s*=\\s*)(\\w+)\\s*\\+\\s*(\\w+)(\\s*;)"
    );
    private static final Pattern VERTEX_INIT_CALL = Pattern.compile("_vert_init\\s*\\(\\s*\\)\\s*;");

    private static final String UNIFORMS =
            "\nuniform int u_PhazeChunkAnimMode;"
          + "\nuniform float u_PhazeSectionValue[256];"
          + "\nuniform vec3 u_PhazeChunkAnimDirection;\n";

    private static final String REGION_UNIFORMS =
            "\nuniform int u_PhazeChunkAnimMode;"
          + "\nuniform float u_PhazeRegionValue;"
          + "\nuniform vec3 u_PhazeChunkAnimDirection;\n";

    private ChunkAnimatorShaderPatcher() { }

    public static String patch(String original) {
        if (original == null || original.contains(PATCH_MARKER)) return original;

        int insertAt = findDeclarationInsertionPoint(original);
        if (insertAt < 0) return original;

        boolean hasDrawId = original.contains("_draw_id");
        String uniforms = hasDrawId ? UNIFORMS : REGION_UNIFORMS;
        String withUniforms = original.substring(0, insertAt) + uniforms + original.substring(insertAt);

        // Sodium decodes the packed vertex into _vert_position in _vert_init().
        // Iris' Sodium transformer also injects this call into shader-pack
        // terrain programs, so modify local chunk coordinates here rather than
        // relying on a particular shader pack's later world-position expression.
        if (withUniforms.contains("_vert_position") && VERTEX_INIT_CALL.matcher(withUniforms).find()) {
            String patched = patchAfterVertexInit(withUniforms, hasDrawId);
            return patched.equals(withUniforms) ? original : patched;
        }

        // Compatibility for older/custom sources that preserve the common
        // terrain position assignment but do not expose Sodium's init helper.
        Matcher position = POSITION_ASSIGN.matcher(original);
        if (!position.find() || (!original.contains("_draw_id")
                && !original.contains("u_RegionOffset") && !original.contains("translation"))) return original;
        String patched = replacePosition(withUniforms, hasDrawId);
        return patched.equals(withUniforms) ? original : patched;
    }

    private static String patchAfterVertexInit(String source, boolean hasDrawId) {
        Matcher matcher = VERTEX_INIT_CALL.matcher(source);
        if (!matcher.find()) return source;

        String progress = hasDrawId
                ? "u_PhazeSectionValue[int(_draw_id) & 255]"
                : "u_PhazeRegionValue";
        String animation = "\n    if (u_PhazeChunkAnimMode != 0) {\n"
                + "        float phazeValue = " + progress + ";\n"
                + "        if (u_PhazeChunkAnimMode == 1) {\n"
                + "            _vert_position += u_PhazeChunkAnimDirection * phazeValue;\n"
                + "        } else if (u_PhazeChunkAnimMode == 2) {\n"
                + "            _vert_position = mix(vec3(8.0), _vert_position, phazeValue);\n"
                + "        }\n"
                + "    }";
        return source.substring(0, matcher.end()) + animation + source.substring(matcher.end());
    }

    private static String replacePosition(String source, boolean hasDrawId) {
        Matcher matcher = POSITION_ASSIGN.matcher(source);
        Matcher selected = null;
        int bestScore = Integer.MIN_VALUE;
        while (matcher.find()) {
            String variable = matcher.group(2);
            String local = matcher.group(3);
            String translation = matcher.group(4);
            int score = switch (variable.toLowerCase(java.util.Locale.ROOT)) {
                case "position", "pos", "worldpos" -> 4;
                default -> 0;
            };
            if (local.toLowerCase(java.util.Locale.ROOT).contains("position")) score += 2;
            if (translation.toLowerCase(java.util.Locale.ROOT).matches(".*(translat|offset|region|chunk).*")) score += 3;
            if (score > bestScore) {
                selected = new MatcherSnapshot(matcher).matcher(source);
                bestScore = score;
            }
        }
        if (selected == null || bestScore < 4) return source;
        matcher = selected;
        matcher.find();
        String declaration = matcher.group(1) + matcher.group(3) + " + " + matcher.group(4) + matcher.group(5);
        String position = matcher.group(2);
        String offset = matcher.group(4);
        String animation = hasDrawId
                ? "    if (u_PhazeChunkAnimMode != 0) {\n"
                + "        float phazeValue = u_PhazeSectionValue[int(_draw_id) & 255];\n"
                + "        if (u_PhazeChunkAnimMode == 1) {\n"
                + "            " + position + " += u_PhazeChunkAnimDirection * phazeValue;\n"
                + "        } else if (u_PhazeChunkAnimMode == 2) {\n"
                + "            vec3 phazeChunkCenter = " + offset + " + vec3(8.0);\n"
                + "            " + position + " = mix(phazeChunkCenter, " + position + ", phazeValue);\n"
                + "        }\n"
                + "    }"
                : "    if (u_PhazeChunkAnimMode == 1) {\n"
                + "        " + position + " += u_PhazeChunkAnimDirection * u_PhazeRegionValue;\n"
                + "    } else if (u_PhazeChunkAnimMode == 2) {\n"
                + "        vec3 phazeChunkCenter = " + offset + " + vec3(8.0);\n"
                + "        " + position + " = mix(phazeChunkCenter, " + position + ", u_PhazeRegionValue);\n"
                + "    }";
        return source.substring(0, matcher.start()) + declaration + "\n" + animation + source.substring(matcher.end());
    }

    /** Preserves the selected regex match after the search matcher advances. */
    private record MatcherSnapshot(int start, int end) {
        MatcherSnapshot(Matcher matcher) { this(matcher.start(), matcher.end()); }
        Matcher matcher(String source) {
            Matcher matcher = POSITION_ASSIGN.matcher(source);
            matcher.region(start, end);
            return matcher;
        }
    }

    private static int findDeclarationInsertionPoint(String source) {
        int cursor = 0;
        while (cursor < source.length()) {
            int lineEnd = source.indexOf('\n', cursor);
            if (lineEnd < 0) lineEnd = source.length();
            String line = source.substring(cursor, lineEnd).trim();
            if (!line.isEmpty() && !line.startsWith("#") && !line.startsWith("//")) {
                return cursor;
            }
            cursor = Math.min(source.length(), lineEnd + 1);
        }
        return -1;
    }
}
