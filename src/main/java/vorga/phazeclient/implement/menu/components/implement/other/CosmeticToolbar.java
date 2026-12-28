package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.GAP;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.UNIT;

final class CosmeticToolbar {
    private final CosmeticViewState ui;
    private final CosmeticPainter paint;

    private static final float SORT_LABEL_SIZE = 6.2F;
    private static final float SORT_OPTION_SIZE = 6.9F;
    private static final float TITLE_SIZE = 8.4F;
    private static final Identifier ICON_SORT_AZ = Identifier.of("phaze", "textures/cosmetics/sort_descending.png");
    private static final Identifier ICON_SORT_ZA = Identifier.of("phaze", "textures/cosmetics/sort_ascending.png");
    private final Animation sortAnimation = new DecelerateAnimation().setMs(250).setValue(1)
            .setDirectionAndFinish(Direction.BACKWARDS);

    CosmeticToolbar(CosmeticViewState ui, CosmeticPainter paint) {
        this.ui = ui;
        this.paint = paint;
    }

    void close() {
        sortAnimation.setDirectionAndFinish(Direction.BACKWARDS);
    }

    void renderTitle(DrawContext context, Layout layout) {
        var matrices = context.getMatrices();
        MsdfRenderer.renderText(
                MsdfFonts.bold(), Lang.t("cosmetics.locker"), TITLE_SIZE, paint.applyGlobalAlpha(MenuStyle.TEXT_PRIMARY),
                GuiMatrix.mat4(matrices), layout.heading().x(), layout.heading().y(), 0.0F
        );
        boolean hasPlayer = MinecraftClient.getInstance().player != null;
        if (hasPlayer) renderLoadoutHead(context, layout.previewPanel().x(), layout.heading().y());
        paint.text(context, Lang.t("cosmetics.loadout"), 7.2F,
                layout.previewPanel().x() + (hasPlayer ? 13 : 0), layout.heading().y() + 1, MenuStyle.TEXT_PRIMARY);
    }

    private void renderLoadoutHead(DrawContext context, float x, float y) {
        MinecraftClient client = MinecraftClient.getInstance();
        Identifier skin = client.player.getSkin().body().texturePath();
        for (int u : new int[]{8, 40}) {
            context.drawTexture(net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED, skin, Math.round(x), Math.round(y),
                    u, 8, 9, 9, 8, 8, 64, 64, paint.applyGlobalAlpha(-1));
        }
    }

    void renderToolbar(DrawContext context, Layout layout, int mouseX, int mouseY) {
        paint.fill(context, layout.search(), MenuStyle.PANEL_CHIP, UNIT);
        String searchQuery = ui.search.query();
        String query = searchQuery.isEmpty() ? Lang.t("setting.search_placeholder") : searchQuery;
        paint.text(context, CosmeticPainter.fitText(MsdfFonts.medium(), query, 5.4F, layout.search().width() - 16), 5.4F,
                layout.search().x() + GAP, MenuStyle.centerMsdfTextY(5.4F, layout.search().y(), layout.search().height()),
                searchQuery.isEmpty() ? MenuStyle.TEXT_MUTED : MenuStyle.TEXT_PRIMARY);
        if (ui.search.focused() && ui.search.selected() && !searchQuery.isEmpty()) {
            paint.fill(context, new Rect(layout.search().x() + GAP, layout.search().y() + 4,
                    Math.min(layout.search().width() - 16, MsdfFonts.medium().getWidth(searchQuery, 5.4F)), 9),
                    MenuStyle.withAlpha(MenuStyle.CHIP_ACTIVE, 0.25F), 1);
        }
        if (ui.search.focused() && !ui.search.selected() && (System.currentTimeMillis() / 500) % 2 == 0) {
            float caret = Math.min(layout.search().right() - UNIT,
                    layout.search().x() + GAP + MsdfFonts.medium().getWidth(searchQuery, 5.4F));
            paint.fill(context, new Rect(caret, layout.search().y() + 5, 0.6F, 8), MenuStyle.TEXT_PRIMARY, 0);
        }
        float sortHover = paint.hoverProgress("sort", layout.sort().contains(mouseX, mouseY));
        paint.fill(context, layout.sort(), paint.buttonSurface(false, sortHover), UNIT);
        UiMsdfIconAtlas.renderIconInkFitted(context, ui.sortDescending ? ICON_SORT_ZA : ICON_SORT_AZ,
                layout.sort().x() + 9.5F, layout.sort().centerY(), 6.5F, 6.5F, paint.applyGlobalAlpha(MenuStyle.TEXT_MUTED));
        paint.text(context, ui.sortDescending ? "Z-A" : "A-Z", SORT_LABEL_SIZE, layout.sort().x() + 15,
                MenuStyle.centerMsdfTextY(SORT_LABEL_SIZE, layout.sort().y(), layout.sort().height()), MenuStyle.TEXT_PRIMARY);
        sortAnimation.setDirection(ui.sortOpen ? Direction.FORWARDS : Direction.BACKWARDS);
        float progress = sortAnimation.getOutputFloat();
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(layout.sort().right() - 8.5F, layout.sort().centerY());
            context.getMatrices().scale(0.55F, 0.55F);
            context.getMatrices().rotate((float) Math.PI * progress);
            paint.stroke(context, -2, -1, 0, 1, MenuStyle.TEXT_MUTED);
            paint.stroke(context, 0, 1, 2, -1, MenuStyle.TEXT_MUTED);
        } finally {
            context.getMatrices().popMatrix();
        }
        if (progress > 0.002F) {
            renderSortPopup(context, layout, mouseX, mouseY, progress);
        }
    }

    private void renderSortPopup(DrawContext context, Layout layout, int mouseX, int mouseY, float progress) {
        Rect menu = layout.sortMenu();
        String[] labels = {Lang.t("cosmetics.sort_ascending"),
                Lang.t("cosmetics.sort_descending")};
        float[] hovers = new float[2];
        for (int i = 0; i < hovers.length; i++) {
            Rect option = layout.sortOption(i);
            hovers[i] = paint.hoverProgress("sort-option:" + i, ui.sortOpen && option.contains(mouseX, mouseY));
        }
        BatchedRectangle.flushIfBatching();
        float inheritedAlpha = paint.alpha;
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(0, -UNIT * (1 - progress));
            paint.alpha *= progress;
            paint.fill(context, menu, paint.buttonSurface(false, 0), UNIT);
            for (int i = 0; i < 2; i++) {
                Rect option = layout.sortOption(i);
                if (hovers[i] > 0) paint.fill(context, option, paint.buttonSurface(false, hovers[i]), UNIT);
                UiMsdfIconAtlas.renderIconInkFitted(context, i == 0 ? ICON_SORT_AZ : ICON_SORT_ZA,
                        option.x() + 8, option.centerY(), 6.5F, 6.5F, paint.applyGlobalAlpha(MenuStyle.TEXT_PRIMARY));
                paint.text(context, labels[i], SORT_OPTION_SIZE, option.x() + 13,
                        MenuStyle.centerMsdfTextY(SORT_OPTION_SIZE, option.y(), option.height()), MenuStyle.TEXT_PRIMARY);
            }
            BatchedRectangle.flushIfBatching();
        } finally {
            paint.alpha = inheritedAlpha;
            context.getMatrices().popMatrix();
        }
    }
}
