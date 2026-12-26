package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.text.Text;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardSidebarEntry;
import vorga.phazeclient.implement.features.modules.other.NickHider;

import static vorga.phazeclient.implement.hud.HudPaint.approachColorExp;

final class ScoreboardRenderer {
    private ScoreboardRenderer() {}

    private static int scoreboardAnimatedTitleColor = 0;
    private static int scoreboardAnimatedRowColor = 0;
    private static boolean scoreboardBackgroundColorsInitialized = false;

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
        var playerTeam = client.player == null ? null : scoreboard.getScoreHolderTeam(client.player.getNameForScoreboard());
        var teamSlot = playerTeam == null ? null : ScoreboardDisplaySlot.fromFormatting(playerTeam.getColor());
        var objective = teamSlot == null ? null : scoreboard.getObjectiveForSlot(teamSlot);
        if (objective == null) objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null && !frame.chatEditing()) return;

        var entries = objective == null ? java.util.List.<net.minecraft.scoreboard.ScoreboardEntry>of()
                : scoreboard.getScoreboardEntries(objective);
        var filteredEntries = entries.stream()
                .filter(entry -> !entry.hidden())
                .sorted((a, b) -> {
                    int byValue = Integer.compare(b.value(), a.value());
                    if (byValue != 0) return byValue;
                    return String.CASE_INSENSITIVE_ORDER.compare(a.owner(), b.owner());
                })
                .limit(15)
                .toList();
        boolean preview = filteredEntries.isEmpty();
        if (preview && !frame.chatEditing()) return;

        NickHider nickHider = NickHider.getInstance();
        boolean shouldHideNick = nickHider != null && nickHider.isEnabled();

        var numberFormat = objective == null ? net.minecraft.scoreboard.number.StyledNumberFormat.RED
                : objective.getNumberFormatOr(net.minecraft.scoreboard.number.StyledNumberFormat.RED);
        var sidebarEntries = new java.util.ArrayList<ScoreboardSidebarEntry>();
        for (var entry : filteredEntries) {
            var team = scoreboard.getScoreHolderTeam(entry.owner());
            var name = entry.name();
            net.minecraft.text.Text decoratedName = net.minecraft.scoreboard.Team.decorateName(team, name);
            if (shouldHideNick) {
                decoratedName = nickHider.rewrite(decoratedName);
            }
            var formattedScore = entry.formatted(numberFormat);
            int scoreWidth = client.textRenderer.getWidth(formattedScore);
            boolean hasScore = module.showNumbers.isValue() && scoreWidth > 0;

            sidebarEntries.add(new ScoreboardSidebarEntry(decoratedName, formattedScore, hasScore, scoreWidth));
        }

        if (preview) {
            String[] names = {"Quartz", "Birch", "Copper", "Amethyst"};
            for (int i = 0; i < names.length; i++) {
                Text score = Text.literal(Integer.toString(names.length - i - 1)).withColor(0xFF5555);
                sidebarEntries.add(new ScoreboardSidebarEntry(Text.literal(names[i]), score, module.showNumbers.isValue(),
                        client.textRenderer.getWidth(score)));
            }
        }
        Text title = preview ? Text.literal("Phaze Client") : objective.getDisplayName();
        if (shouldHideNick) {
            title = nickHider.rewrite(title);
        }
        int titleWidth = client.textRenderer.getWidth(title);
        int maxContentWidth = module.showTitle.isValue() ? titleWidth : 0;
        int scoreGap = client.textRenderer.getWidth(": ");
        int entryCount = sidebarEntries.size();

        for (var sidebarEntry : sidebarEntries) {
            int textWidth = client.textRenderer.getWidth(sidebarEntry.name());
            boolean hideZeroScore = sidebarEntry.hasScore()
                    && module.showNumbers.isValue()
                    && !module.showZeros.isValue()
                    && isZeroScoreText(sidebarEntry.score());
            int scoreWidth = (sidebarEntry.hasScore() && !hideZeroScore) ? sidebarEntry.scoreWidth() : 0;
            if (scoreWidth > 0) {
                maxContentWidth = Math.max(maxContentWidth, textWidth + scoreWidth + scoreGap);
            } else {
                maxContentWidth = Math.max(maxContentWidth, textWidth);
            }
        }

        float baseWidth = maxContentWidth + 2;
        int topInset = module.showTitle.isValue() ? 10 : 1;
        float baseHeight = entryCount * 9.0f + topInset;

        boolean automatic = !module.isPositionInitialized();
        if (automatic) {
            float scale = module.getRenderHudScale();
            module.setSidebarWidth(baseWidth * scale);
            module.setHudX(Math.max(0, frame.screenWidth() - baseWidth * scale));
            module.setHudY(Math.max(0, (frame.screenHeight() - baseHeight * scale) * 0.5f));
            module.setPositionInitialized(false);
        }

        HudState origin = CustomHudRenderer.renderRectHud(context, client, module, "", frame, baseWidth, baseHeight);

        float hudX = origin.x;
        float hudY = origin.y;
        float hudScale = module.getRenderHudScale();

        int rightEdgeLocal = Math.round(baseWidth);
        int textLeftLocal = 2;
        int verticalPosLocal = entryCount * 9;

        int targetTitleBgColor = module.headerColor.getColor();
        int targetRowBgColor = module.shouldUseVanillaColors()
                ? 0x50000000 : module.getResolvedBackgroundColor(client);

        int titleBgColor;
        int rowBgColor;
        if (!scoreboardBackgroundColorsInitialized) {
            scoreboardAnimatedTitleColor = targetTitleBgColor;
            scoreboardAnimatedRowColor = targetRowBgColor;
            scoreboardBackgroundColorsInitialized = true;
        } else {
            scoreboardAnimatedTitleColor = approachColorExp(scoreboardAnimatedTitleColor, targetTitleBgColor, 12.0f, frame.deltaSeconds());
            scoreboardAnimatedRowColor = approachColorExp(scoreboardAnimatedRowColor, targetRowBgColor, 12.0f, frame.deltaSeconds());
        }
        titleBgColor = scoreboardAnimatedTitleColor;
        rowBgColor = scoreboardAnimatedRowColor;

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(frame.inverseGuiScale(), frame.inverseGuiScale());
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(hudX, hudY);
        context.getMatrices().scale(hudScale, hudScale);
        context.getMatrices().translate(0.0f, topInset);

        if (module.background.isValue()) {
            int backgroundTopLocal = -topInset;
            int backgroundBottomLocal = verticalPosLocal;

            float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
            if (blurRadius > 0.0f) {
                float safeScale = Math.max(hudScale, 1.0f);
                float normalizedBlurRadius = blurRadius;
                float blurQuality = HudBackground.getOptimizedHudBlurQuality(normalizedBlurRadius);
                float blurWidth = rightEdgeLocal;
                float blurHeight = backgroundBottomLocal - backgroundTopLocal;
                long blurStateKey = HudBackground.makeHudBlurStateKey(
                        normalizedBlurRadius,
                        safeScale,
                        0.0f,
                        backgroundTopLocal,
                        blurWidth,
                        blurHeight
                );
                Blur.INSTANCE.registerHudBlurState(origin.blurSlot, blurStateKey);
                CustomHudRenderer.draw(context);
                if (blurQuality > 0.0f && blurWidth > 1.5f && blurHeight > 1.5f) {
                    Blur.INSTANCE.renderCached(ShapeProperties.create(context.getMatrices(),
                                    0.0f, backgroundTopLocal, blurWidth, blurHeight)
                            .round(0.0F)
                            .softness(0.0f)
                            .quality(blurQuality)
                            .color(0xFFFFFFFF)
                            .build());
                }
                renderScoreboardBackground(module, context, topInset, rightEdgeLocal, verticalPosLocal,
                        titleBgColor, rowBgColor);
            } else {
                renderScoreboardBackground(module, context, topInset, rightEdgeLocal, verticalPosLocal,
                        titleBgColor, rowBgColor);
            }
        }

        if (module.showTitle.isValue()) {
            int titleX = (rightEdgeLocal - titleWidth) / 2;
            var textRenderer = client.textRenderer;
            context.drawText(textRenderer, title, titleX, -topInset + 1, module.textColor.getColor(), module.textShadow.isValue());
        }

        for (int i = 0; i < entryCount; i++) {
            var sidebarEntry = sidebarEntries.get(i);
            int rowY = verticalPosLocal - (entryCount - i) * 9;

            var textRenderer = client.textRenderer;
            context.drawText(textRenderer, sidebarEntry.name(), textLeftLocal, rowY, module.textColor.getColor(), module.textShadow.isValue());

            if (module.showNumbers.isValue() && sidebarEntry.hasScore()) {
                if (!module.showZeros.isValue() && isZeroScoreText(sidebarEntry.score())) {
                    continue;
                }
                float scoreWidth = sidebarEntry.scoreWidth();
                float scoreX = rightEdgeLocal - scoreWidth;
                context.drawText(textRenderer, sidebarEntry.score(), (int) scoreX, rowY, module.textColor.getColor(), module.textShadow.isValue());
            }
        }

        context.getMatrices().popMatrix();
        context.getMatrices().popMatrix();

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
