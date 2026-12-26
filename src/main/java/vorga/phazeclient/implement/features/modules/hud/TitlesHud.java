package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.system.hud.HudScaleLimits;

public final class TitlesHud extends RectHudModule implements HudContent {
    private static final TitlesHud INSTANCE = new TitlesHud();
    public static TitlesHud getInstance() { return INSTANCE; }
    public interface Source { Frame phaze$currentTitle(); }
    public record Frame(Text title, Text subtitle, int remaining, int fadeIn, int stay, int fadeOut) {
        int alpha(float partialTick) {
            float left = remaining - partialTick;
            float fade = fadeOut == 0 ? 1 : left / fadeOut;
            if (fadeIn > 0) fade = Math.min(fade, (fadeIn + stay + fadeOut - left) / fadeIn);
            return (int) (255 * Math.clamp(fade, 0f, 1f));
        }
    }
    public final BooleanSetting preview = new BooleanSetting("Show in HUD Editor", "Preview and move the title in chat").setValue(false);
    public final BooleanSetting centered = new BooleanSetting("Keep Title Centered", "Keep the center fixed when a title changes width").setValue(true);
    public final BooleanSetting gui = new BooleanSetting("Use Minecraft GUI Scale", "Follow your GUI scale in addition to chat resizing").setValue(true);
    public final BooleanSetting title = new BooleanSetting("Show Title", "Draw the larger heading").setValue(true);
    public final BooleanSetting subtitle = new BooleanSetting("Show Subtitle", "Draw the second line").setValue(true);
    public final TextSetting previewTitle = new TextSetting("Preview Title", "Example heading in chat").setText("New Trail").setMax(64)
            .visible(() -> preview.isValue() && title.isValue());
    public final TextSetting previewSubtitle = new TextSetting("Preview Subtitle", "Example second line in chat").setText("Follow the lanterns").setMax(128)
            .visible(() -> preview.isValue() && subtitle.isValue());
    public final ColorSetting subtitleColor = new ColorSetting("Subtitle Color", "Color of the second line").value(0xFFFFFFFF).noAlpha().visible(subtitle::isValue);
    private Frame frame;
    private int alpha, width, previousWidth;
    private float factor;

    private TitlesHud() {
        super("titles_hud", "Titles", 0, 0, 1);
        settings().clear();
        background.setDefaultValue(false);
        background.reset();
        textColor.visible(title::isValue);
        setup(mainSection, centered, gui, textShadow,
                new SectionSetting("Title and Subtitle"), title, textColor, subtitle, subtitleColor,
                new SectionSetting("Preview"), preview, previewTitle, previewSubtitle);
        pair(title, textColor);
        pair(subtitle, subtitleColor);
    }
    @Override public String getIcon() { return "titles_hud.png"; }
    @Override public String getDescription() { return "Reposition Minecraft titles and subtitles while retaining their fade timing"; }

    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        if (!title.isValue() && !subtitle.isValue()) return null;
        if (editing && preview.isValue()) {
            frame = new Frame(Text.literal(previewTitle.getText()), Text.literal(previewSubtitle.getText()), 1, 0, 1, 0);
        } else {
            frame = ((Source) client.inGameHud).phaze$currentTitle();
        }
        if (frame == null) return null;
        alpha = frame.alpha(client.getRenderTickCounter().getTickProgress(false));
        if (alpha <= 8) return null;
        factor = gui.isValue() ? (float) client.getWindow().getScaleFactor() / HudScaleLimits.RENDER_MULTIPLIER : 1f;
        int top = title.isValue() ? 4 * client.textRenderer.getWidth(frame.title) : 0;
        int bottom = subtitle.isValue() && frame.subtitle != null ? 2 * client.textRenderer.getWidth(frame.subtitle) : 0;
        width = Math.round(Math.max(top, bottom) * factor);
        if (width == 0) return null;
        if (centered.isValue() && !followsHudAnchor() && previousWidth > 0 && width != previousWidth) {
            setHudX(getHudX() + (previousWidth - width) * getRenderHudScale() / 2);
        }
        previousWidth = width;
        return new Bounds(width, Math.round(72 * factor));
    }

    @Override public void paint(DrawContext ctx, MinecraftClient client, boolean editing) {
        if (title.isValue()) draw(ctx, client, frame.title, 4, 1, textColor.getColor());
        if (subtitle.isValue() && frame.subtitle != null) draw(ctx, client, frame.subtitle, 2, 50, subtitleColor.getColor());
    }
    private void draw(DrawContext ctx, MinecraftClient client, Text line, int scale, int y, int color) {
        var matrices = ctx.getMatrices();
        matrices.pushMatrix();
        try {
            float zoom = factor * scale;
            matrices.translate((width - client.textRenderer.getWidth(line) * zoom) * .5f, y * factor);
            matrices.scale(zoom, zoom);
            ctx.drawText(client.textRenderer, line, 0, 0, (alpha << 24) | (color & 0xFFFFFF), textShadow.isValue());
        } finally {
            matrices.popMatrix();
        }
    }
}
