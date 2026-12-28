package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.Team;
import net.minecraft.scoreboard.number.StyledNumberFormat;
import net.minecraft.text.Text;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardSidebarEntry;
import vorga.phazeclient.implement.features.modules.chat.NickHider;

import java.util.ArrayList;
import java.util.Comparator;

final class ScoreboardRenderer {
    private ScoreboardRenderer() {}

    private static final HudColorTransition HEADER = new HudColorTransition();
    private static final int MAX_ROWS = 15;
    private static final String[] PREVIEW = {"Quartz", "Birch", "Copper", "Amethyst"};
    private static final ArrayList<ScoreboardEntry> VISIBLE = new ArrayList<>(MAX_ROWS);
    private static final Comparator<ScoreboardEntry> ORDER = Comparator.comparingInt(ScoreboardEntry::value)
            .reversed().thenComparing(ScoreboardEntry::owner, String.CASE_INSENSITIVE_ORDER);

    static void clear() { VISIBLE.clear(); }

    static void draw(
            DrawContext context,
            MinecraftClient client,
            ScoreboardHud module,
            HudFrame frame
    ) {
        if (!module.isEnabled() || client.world == null || client.player == null) {
            return;
        }

        if (module.hideScoreboard.isValue() && !frame.chatEditing()) return;
        var scoreboard = client.world.getScoreboard();
        var playerTeam = scoreboard.getScoreHolderTeam(client.player.getNameForScoreboard());
        var teamSlot = playerTeam == null ? null : ScoreboardDisplaySlot.fromFormatting(playerTeam.getColor());
        var objective = teamSlot == null ? null : scoreboard.getObjectiveForSlot(teamSlot);
        if (objective == null) objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null && !frame.chatEditing()) return;

        VISIBLE.clear();
        if (objective != null) {
            for (ScoreboardEntry entry : scoreboard.getScoreboardEntries(objective)) {
                if (!entry.hidden()) VISIBLE.add(entry);
            }
            VISIBLE.sort(ORDER);
        }
        boolean preview = VISIBLE.isEmpty();
        if (preview && !frame.chatEditing()) return;

        NickHider nickHider = NickHider.getInstance();
        boolean shouldHideNick = nickHider != null && nickHider.isEnabled();
        boolean showNumbers = module.showNumbers.isValue(), showZeros = module.showZeros.isValue();
        boolean showTitle = module.showTitle.isValue();
        var numberFormat = preview ? StyledNumberFormat.RED : objective.getNumberFormatOr(StyledNumberFormat.RED);
        int entryCount = preview ? PREVIEW.length : Math.min(MAX_ROWS, VISIBLE.size());
        var sidebarEntries = new ScoreboardSidebarEntry[entryCount];
        Text title = preview ? Text.literal("Phaze Client") : objective.getDisplayName();
        if (showTitle && shouldHideNick) title = nickHider.rewrite(title);
        var font = client.textRenderer;
        int titleWidth = showTitle ? font.getWidth(title) : 0;
        int maxContentWidth = titleWidth;
        int scoreGap = showNumbers ? font.getWidth(": ") : 0;
        for (int i = 0; i < entryCount; i++) {
            ScoreboardEntry entry = preview ? null : VISIBLE.get(i);
            Text name = preview ? Text.literal(PREVIEW[i])
                    : Team.decorateName(scoreboard.getScoreHolderTeam(entry.owner()), entry.name());
            if (!preview && shouldHideNick) name = nickHider.rewrite(name);
            Text score = null;
            int scoreWidth = 0;
            if (showNumbers) {
                score = preview ? Text.literal(Integer.toString(entryCount - i - 1)).withColor(0xFF5555)
                        : entry.formatted(numberFormat);
                if (showZeros || !isZeroScoreText(score)) scoreWidth = font.getWidth(score);
            }
            sidebarEntries[i] = new ScoreboardSidebarEntry(name, score, scoreWidth > 0, scoreWidth);
            int width = font.getWidth(name) + (scoreWidth > 0 ? scoreWidth + scoreGap : 0);
            maxContentWidth = Math.max(maxContentWidth, width);
        }
        VISIBLE.clear();

        float baseWidth = maxContentWidth + 2;
        int topInset = showTitle ? 10 : 1;
        float baseHeight = entryCount * 9.0f + topInset;

        boolean automatic = !module.isPositionInitialized();
        if (automatic) {
            float scale = module.getRenderHudScale();
            module.setSidebarWidth(baseWidth * scale);
            module.setHudX(Math.max(0, frame.screenWidth() - baseWidth * scale));
            module.setHudY(Math.max(0, (frame.screenHeight() - baseHeight * scale) * 0.5f));
            module.setPositionInitialized(false);
        }

        HudState origin = HudPanelPainter.renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);

        float scale = module.getRenderHudScale();
        int right = Math.round(baseWidth), bottom = entryCount * 9;
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.scale(frame.inverseGuiScale(), frame.inverseGuiScale());
            matrices.translate(origin.x, origin.y);
            matrices.scale(scale, scale);
            matrices.translate(0.0f, topInset);
            if (module.background.isValue()) {
                int header = showTitle ? HEADER.sample(module.headerColor.getColor(), frame.nowNs()) : 0;
                int rows = origin.background.sample(module.shouldUseVanillaColors() ? 0x50000000
                        : module.getResolvedBackgroundColor(client), frame.nowNs());
                origin.animating |= (showTitle && HEADER.active()) || origin.background.active();
                float quality = HudBackground.getOptimizedHudBlurQuality(module.backgroundBlurRadius.getValue());
                if (quality > 0) {
                    Blur.INSTANCE.renderCached(origin.shape(matrices, 0, -topInset, right, topInset + bottom, 0, quality));
                }
                renderScoreboardBackground(module, context, topInset, right, bottom, header, rows);
            }
            int color = module.textColor.getColor();
            boolean shadow = module.textShadow.isValue();
            if (showTitle) context.drawText(font, title, (right - titleWidth) / 2, 1 - topInset, color, shadow);
            for (int i = 0; i < entryCount; i++) {
                var row = sidebarEntries[i];
                context.drawText(font, row.name(), 2, i * 9, color, shadow);
                if (row.hasScore()) context.drawText(font, row.score(), right - row.scoreWidth(), i * 9, color, shadow);
            }
        } finally {
            matrices.popMatrix();
        }
    }

    private static void renderScoreboardBackground(
            ScoreboardHud module,
            DrawContext context,
            int topInset,
            int rightEdgeLocal,
            int verticalPosLocal,
            int titleBgColor,
            int rowBgColor
    ) {
        if (module.showTitle.isValue()) {
            context.fill(0, -topInset, rightEdgeLocal, -1, titleBgColor);
        }
        context.fill(0, -1, rightEdgeLocal, verticalPosLocal, rowBgColor);
        HudPaint.drawBorder(context, module, 0, -topInset, rightEdgeLocal, topInset + verticalPosLocal);
    }

    private static boolean isZeroScoreText(Text scoreText) {
        if (scoreText == null) {
            return false;
        }
        String raw = scoreText.getString();
        if (raw == null || raw.isEmpty()) {
            return false;
        }

        boolean sawDigit = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (Character.isDigit(c)) {
                sawDigit = true;
                if (c != '0') {
                    return false;
                }
                continue;
            }
            return false;
        }
        return sawDigit;
    }
}
