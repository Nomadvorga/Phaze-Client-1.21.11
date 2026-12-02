package vorga.phazeclient.base.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.text.CharacterVisitor;
import net.minecraft.text.MutableText;
import net.minecraft.text.OrderedText;
import net.minecraft.text.StringVisitable;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;
import org.joml.Matrix4f;
import org.joml.Vector2f;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

public final class PhazeBadgeUtil {
    public static final Identifier BADGE_ICON =
            Identifier.of("phaze", "textures/gui/phaze_user_badge.png");
    public static final Identifier CODE_BADGE_ICON =
            Identifier.of("phaze", "textures/gui/phaze_code_badge.png");
    public static final float TAB_BADGE_SIZE = 8.0F;
    private static final BadgeTexture[] USER_TEXTURES = {
            new BadgeTexture(BADGE_ICON, 16),
            new BadgeTexture(Identifier.of("phaze", "textures/gui/phaze_user_badge_small.png"), 12)
    };
    private static final BadgeTexture[] CODE_TEXTURES = {
            new BadgeTexture(CODE_BADGE_ICON, 16),
            new BadgeTexture(Identifier.of("phaze", "textures/gui/phaze_code_badge_small.png"), 12)
    };
    // 1.21.11 represents the font as a StyleSpriteSource, rather than a bare identifier.
    public static final StyleSpriteSource.Font BADGE_FONT =
            new StyleSpriteSource.Font(Identifier.of("phaze", "badge"));
    public static final int NO_BADGE = 0;
    public static final int USER_BADGE = 1;
    public static final int CODE_BADGE = 2;
    private static final char USER_MARK = '\uE000';
    private static final char CODE_MARK = '\uE001';
    private static final Pattern LEADING_TAGS = Pattern.compile("^(?:\\[[^\\]]*]\\s*)+");
    private static int firstMark;
    private static final CharacterVisitor FIRST_MARK = (index, style, codePoint) -> {
        firstMark = BADGE_FONT.equals(style.getFont()) ? markBadge(codePoint) : NO_BADGE;
        return false;
    };

    private PhazeBadgeUtil() {
    }

    public static boolean isPhazeUser(String username) {
        return RemoteRulesService.getInstance().isKnownClientUser(username);
    }

    public static boolean isCodeBadgeUser(String username) {
        return username != null
                && ("nomadvorgayt".equalsIgnoreCase(username)
                || "nomadvorga".equalsIgnoreCase(username));
    }

    public static boolean hasBadge(Text text) {
        return text != null && text.visit(
                (style, part) -> BADGE_FONT.equals(style.getFont()) ? StringVisitable.TERMINATE_VISIT : Optional.empty(),
                Style.EMPTY
        ).isPresent();
    }

    /** Compatibility for the 1.21.11 label renderer; spaces no longer count as a badge. */
    public static boolean hasBadgePadding(Text text) {
        return hasBadge(text);
    }

    /** A visible wrapped line identifies its own badge, without ticks or per-frame bookkeeping. */
    public static int badgeAt(OrderedText line) {
        firstMark = NO_BADGE;
        if (line != null) line.accept(FIRST_MARK);
        return firstMark;
    }

    public static Text withBadge(Text text, boolean codeBadge) {
        return withBadge(text, codeBadge, 0);
    }

    public static Text withBadge(Text text, boolean codeBadge, int extraSpaces) {
        if (text == null || hasBadge(text)) {
            return text;
        }
        MutableText prefixed = Text.empty().append(badgeSlot(codeBadge));
        if (extraSpaces > 0) prefixed.append(Text.literal(" ".repeat(extraSpaces)));
        return prefixed.append(text);
    }

    /** Keep decorative/blank opening lines above the slot beside the actual sender. */
    public static Text withChatBadge(Text text, String sender, boolean codeBadge) {
        if (text == null || hasBadge(text)) return text;
        int lineStart = senderLineStart(text.getString(), sender);
        if (lineStart <= 0) return withBadge(text, codeBadge);
        MutableText out = Text.empty();
        int[] offset = {0};
        text.visit((style, part) -> {
            int start = offset[0];
            offset[0] += part.length();
            if (lineStart >= start && lineStart < offset[0]) {
                int cut = lineStart - start;
                if (cut > 0) out.append(Text.literal(part.substring(0, cut)).setStyle(style));
                out.append(badgeSlot(codeBadge));
                out.append(Text.literal(part.substring(cut)).setStyle(style));
            } else if (!part.isEmpty()) {
                out.append(Text.literal(part).setStyle(style));
            }
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    static int senderLineStart(String flat, String sender) {
        String needle = sender == null || sender.isBlank() ? null : sender.toLowerCase(Locale.ROOT);
        int firstContent = -1;
        int start = 0;
        while (start <= flat.length()) {
            int end = flat.indexOf('\n', start);
            if (end < 0) end = flat.length();
            String line = Formatting.strip(flat.substring(start, end));
            if (line != null && !line.isBlank()) {
                if (firstContent < 0) firstContent = start;
                if (needle != null && line.toLowerCase(Locale.ROOT).contains(needle)) return start;
            }
            start = end + 1;
        }
        return Math.max(firstContent, 0);
    }

    public static String extractChatSender(String flat) {
        if (flat == null || flat.isBlank()) {
            return null;
        }

        String trimmed = stripBadgePadding(flat).stripLeading();
        if (trimmed.startsWith("<")) {
            int close = trimmed.indexOf('>');
            if (close > 1) {
                return sanitizeUsername(trimmed.substring(1, close));
            }
        }

        int separator = findHeaderSeparator(trimmed, 80);
        if (separator < 0) {
            return findKnownUserNearChatStart(trimmed);
        }

        String header = trimmed.substring(0, separator).trim();
        String detected = findKnownUserNearChatStart(header);
        if (detected != null) {
            return detected;
        }

        header = LEADING_TAGS.matcher(header).replaceFirst("").trim();
        int trailingTag = header.lastIndexOf(']');
        if (trailingTag >= 0 && trailingTag + 1 < header.length()) {
            header = header.substring(trailingTag + 1).trim();
        }

        if (header.isEmpty()) {
            return null;
        }

        String[] tokens = header.split("\\s+");
        return tokens.length == 0 ? null : sanitizeUsername(tokens[tokens.length - 1]);
    }

    public static String extractNametagIdentity(String flat) {
        if (flat == null || flat.isBlank()) {
            return null;
        }
        String trimmed = stripBadgePadding(flat).trim();
        int suffix = trimmed.indexOf(" | ");
        if (suffix > 0) {
            trimmed = trimmed.substring(0, suffix);
        }
        String direct = sanitizeUsername(trimmed);
        if (direct != null && isPhazeUser(direct)) {
            return direct;
        }

        String embedded = PhazePlayerPresence.getInstance().findKnownUserInText(trimmed);
        if (embedded != null) {
            return embedded;
        }

        return direct;
    }

    public static int alphaWhite(int color) {
        return (color & 0xFF000000) | 0x00FFFFFF;
    }

    public static void drawGuiBadge(DrawContext context, float x, float y, float size, int color) {
        drawGuiBadge(context, x, y, size, color, false);
    }

    public static void drawGuiBadge(DrawContext context, float x, float y, float size, int color, boolean codeBadge) {
        MinecraftClient client = MinecraftClient.getInstance();
        float guiScale = client == null ? 1.0F : (float) client.getWindow().getScaleFactor();
        Matrix3x2fStack matrices = context.getMatrices();
        float poseScale = (float) Math.hypot(matrices.m00(), matrices.m01());
        float wantedPixels = size * poseScale * guiScale;
        BadgeTexture texture = USER_TEXTURES[0];
        int texelPixels = 1;
        float bestError = Float.MAX_VALUE;
        for (BadgeTexture candidate : codeBadge ? CODE_TEXTURES : USER_TEXTURES) {
            int scale = Math.max(1, Math.round(wantedPixels / candidate.size()));
            float error = Math.abs(scale * candidate.size() - wantedPixels);
            if (error < bestError) {
                bestError = error;
                texture = candidate;
                texelPixels = scale;
            }
        }
        int drawPixels = texture.size() * texelPixels;
        Vector2f center = matrices.transformPosition(x + size / 2.0F, y + size / 2.0F, new Vector2f());
        int left = Math.round(center.x * guiScale - drawPixels / 2.0F);
        int top = Math.round(center.y * guiScale - drawPixels / 2.0F);

        // DrawContext snapshots the 2D pose into the new GUI draw state at submission.
        matrices.pushMatrix();
        try {
            matrices.identity().scale(1.0F / guiScale, 1.0F / guiScale);
            context.drawTexture(RenderPipelines.GUI_TEXTURED, texture.id(), left, top, 0.0F, 0.0F,
                    drawPixels, drawPixels, texture.size(), texture.size(), texture.size(), texture.size(),
                    alphaWhite(color));
        } finally {
            matrices.popMatrix();
        }
    }

    public static void drawChatBadgeAsText(DrawContext context, TextRenderer renderer, float x, float y, int color) {
        drawChatBadgeAsText(context, renderer, x, y, color, false);
    }

    public static void drawChatBadgeAsText(
            DrawContext context, TextRenderer renderer, float x, float y, int color, boolean codeBadge
    ) {
        float size = renderer == null ? 8.0F : Math.max(8.0F, renderer.fontHeight - 1.0F);
        drawGuiBadge(context, Math.round(x), Math.round(y + 1.0F), size, color, codeBadge);
    }

    public static void drawWorldBadge(
            Matrix4f matrix,
            VertexConsumerProvider vertexConsumers,
            TextRenderer.TextLayerType layerType,
            float x,
            float y,
            float size,
            int light,
            int color,
            boolean codeBadge
    ) {
        VertexConsumer vertexConsumer = vertexConsumers.getBuffer(resolveTextRenderLayer(layerType, codeBadge));
        int badgeColor = alphaWhite(color);
        vertexConsumer.vertex(matrix, x, y, 0.0F).color(badgeColor).texture(0.0F, 0.0F).light(light);
        vertexConsumer.vertex(matrix, x, y + size, 0.0F).color(badgeColor).texture(0.0F, 1.0F).light(light);
        vertexConsumer.vertex(matrix, x + size, y + size, 0.0F).color(badgeColor).texture(1.0F, 1.0F).light(light);
        vertexConsumer.vertex(matrix, x + size, y, 0.0F).color(badgeColor).texture(1.0F, 0.0F).light(light);
    }

    private static String stripBadgePadding(String text) {
        if (text == null || (text.indexOf(USER_MARK) < 0 && text.indexOf(CODE_MARK) < 0)) {
            return text;
        }
        return text.replace(String.valueOf(USER_MARK), "").replace(String.valueOf(CODE_MARK), "");
    }

    private static MutableText badgeSlot(boolean codeBadge) {
        return Text.literal(String.valueOf(codeBadge ? CODE_MARK : USER_MARK))
                .setStyle(Style.EMPTY.withFont(BADGE_FONT));
    }

    private static int markBadge(int codePoint) {
        return codePoint == CODE_MARK ? CODE_BADGE : codePoint == USER_MARK ? USER_BADGE : NO_BADGE;
    }

    private static int findHeaderSeparator(String text, int maxChars) {
        int limit = Math.min(text.length(), maxChars);
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c == ':' || c == '»' || c == '>' || c == '\u203A' || c == '\u2192' || c == '\u279C' || c == '\u27A4' || c == '\u27A1') {
                return i;
            }
        }
        return -1;
    }

    private static String findKnownUserNearChatStart(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String head = text.substring(0, Math.min(text.length(), 96)).trim();
        if (head.isEmpty()) {
            return null;
        }
        return PhazePlayerPresence.getInstance().findKnownUserInText(head);
    }

    private static String sanitizeUsername(String raw) {
        if (raw == null) {
            return null;
        }

        int start = 0;
        int end = raw.length();
        while (start < end && !isUsernameChar(raw.charAt(start))) {
            start++;
        }
        while (end > start && !isUsernameChar(raw.charAt(end - 1))) {
            end--;
        }
        if (start >= end) {
            return null;
        }

        String candidate = raw.substring(start, end).trim();
        return candidate.isEmpty() ? null : candidate.toLowerCase(Locale.ROOT);
    }

    private static boolean isUsernameChar(char c) {
        return c == '_' || Character.isLetterOrDigit(c);
    }

    private static Identifier badgeIcon(boolean codeBadge) {
        return codeBadge ? CODE_BADGE_ICON : BADGE_ICON;
    }

    private static RenderLayer resolveTextRenderLayer(TextRenderer.TextLayerType layerType, boolean codeBadge) {

        return switch (layerType) {
            case SEE_THROUGH -> RenderLayers.textSeeThrough(badgeIcon(codeBadge));
            case POLYGON_OFFSET -> RenderLayers.textPolygonOffset(badgeIcon(codeBadge));
            case NORMAL -> RenderLayers.text(badgeIcon(codeBadge));
        };
    }

    private record BadgeTexture(Identifier id, int size) {
    }
}
