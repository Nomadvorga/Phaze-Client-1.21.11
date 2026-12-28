package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticCatalogIndex.CatalogItem;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static vorga.phazeclient.base.QuickImports.rectangle;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.CARD_CAPTION_HEIGHT;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.GAP;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.INSET;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.UNIT;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticViewState.CATEGORIES;

final class CosmeticCatalogPanel {
    private final CosmeticViewState ui;
    private final CosmeticPainter paint;

    private static final float LABEL_SIZE = 5.8F;
    private static final float CARD_LABEL_SIZE = 5.9F;
    private static final Identifier[] CATEGORY_ICONS = CATEGORIES.stream()
            .map(name -> Identifier.of("phaze", "textures/cosmetics/category_" + name.toLowerCase(Locale.ROOT) + ".png"))
            .toArray(Identifier[]::new);
    private final Animation[] categoryHoverAnimations = java.util.stream.IntStream.range(0, CATEGORIES.size())
            .mapToObj(index -> new DecelerateAnimation().setMs(160).setValue(1).setDirectionAndFinish(Direction.BACKWARDS))
            .toArray(Animation[]::new);
    private final Map<String, CardAnimations> cardAnimations = new HashMap<>();
    private final List<VisibleCard> visibleCards = new ArrayList<>(12);
    private boolean hasVisibleCatalogModels;

    long animationFrame() {
        return hasVisibleCatalogModels ? CosmeticsRenderer.catalogAnimationFrame() : 0;
    }

    CosmeticCatalogPanel(CosmeticViewState ui, CosmeticPainter paint) {
        this.ui = ui;
        this.paint = paint;
    }

    void close() {
        hasVisibleCatalogModels = false;
        visibleCards.clear();
    }

    void renderCategories(DrawContext context, Layout layout, int mouseX, int mouseY) {
        CosmeticCatalogIndex index = ui.catalogIndex();
        for (int i = 0; i < CATEGORIES.size(); i++) {
            String label = CATEGORIES.get(i);
            Rect tab = layout.categoryRect(i);
            boolean selected = label.equals(ui.category);
            boolean hovered = tab.contains(mouseX, mouseY);
            Animation hoverAnimation = categoryHoverAnimations[i];
            hoverAnimation.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
            float hoverProgress = hoverAnimation.getOutputFloat();
            if (selected || hoverProgress > 0.01F) {
                int fill = selected
                        ? MenuStyle.mix(MenuStyle.PANEL_CHIP | 0xFF000000, MenuStyle.TEXT_PRIMARY, 0.09F)
                        : MenuStyle.withAlpha(MenuStyle.TEXT_PRIMARY, hoverProgress * 0.055F);
                paint.fill(context, tab, fill, UNIT / 2.0F);
            }
            int textColor = selected ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED;
            UiMsdfIconAtlas.renderIconInkFitted(context, CATEGORY_ICONS[i], tab.x() + GAP, tab.centerY(),
                    GAP, GAP, paint.applyGlobalAlpha(textColor));
            String count = " (" + index.count(label) + ")";
            float countWidth = MsdfFonts.medium().getWidth(count, 5.6F);
            String caption = CosmeticPainter.fitText(MsdfFonts.medium(), categoryLabel(label), 5.6F,
                    tab.width() - 18 - countWidth) + count;
            paint.text(context, caption, 5.6F,
                    tab.x() + 16, MenuStyle.centerMsdfTextY(5.6F, tab.y(), tab.height()), textColor);
        }
    }

    private static String categoryLabel(String category) {
        return Lang.t("cosmetics.category." + category.toLowerCase(Locale.ROOT));
    }

    void renderCatalog(DrawContext context, Layout layout, int mouseX, int mouseY) {
        hasVisibleCatalogModels = false;
        List<CatalogItem> items = ui.items();
        visibleCards.clear();
        Rect viewport = layout.catalog();
        double maxScroll = layout.catalogMaxScroll(items.size());
        ui.scroll.advance(maxScroll);
        double offset = ui.scroll.offset();

        Main.getInstance().getScissorManager().push(
                GuiMatrix.mat4(context.getMatrices()),
                viewport.x(), viewport.y(), viewport.width(), viewport.height()
        );
        try {
            if (items.isEmpty()) {
                String empty = CosmeticPainter.fitText(MsdfFonts.medium(), Lang.t("cosmetics.empty"), LABEL_SIZE,
                        viewport.width() - INSET * 2.0F);
                MsdfRenderer.renderText(
                        MsdfFonts.medium(), empty, LABEL_SIZE, paint.applyGlobalAlpha(MenuStyle.TEXT_MUTED),
                        GuiMatrix.mat4(context.getMatrices()),
                        MenuStyle.centerMsdfTextX(MsdfFonts.medium(), empty, LABEL_SIZE, viewport.x(), viewport.width()),
                        MenuStyle.centerMsdfTextY(LABEL_SIZE, viewport.y(), viewport.height()), 0.0F
                );
            }
            int limit = layout.cardLimit(offset, items.size());
            for (int i = layout.firstCard(offset); i < limit; i++) {
                CatalogItem item = items.get(i);
                Rect bounds = layout.cardRect(i, offset);
                float cardX = bounds.x();
                float cardY = bounds.y();
                float cardW = bounds.width();
                float cardH = bounds.height();
                if (bounds.bottom() < viewport.y() || bounds.y() > viewport.bottom()) {
                    continue;
                }
                boolean available = CosmeticsState.getInstance().isAvailable(item.id());
                boolean selected = item.id().equalsIgnoreCase(ui.previewSelection);
                boolean equipped = CosmeticsState.getInstance().isEquipped(item.id());
                boolean hovered = viewport.contains(mouseX, mouseY)
                        && layout.cardVisualRect(i, offset).contains(mouseX, mouseY);
                CardAnimations animations = cardAnimations.computeIfAbsent(
                        item.normalizedId(), ignored -> new CardAnimations(hovered, selected)
                );
                animations.hover.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
                animations.selection.setDirection(selected ? Direction.FORWARDS : Direction.BACKWARDS);
                float hoverProgress = animations.hover.getOutputFloat();
                float selectionProgress = animations.selection.getOutputFloat();

                int fill = !available ? MenuStyle.CARD_DISABLED : equipped ? 0xFF10301A : MenuStyle.CARD_INNER;
                fill = MenuStyle.mix(fill, MenuStyle.TEXT_PRIMARY, hoverProgress * 0.07F);
                fill = MenuStyle.mix(fill, MenuStyle.CHIP_ACTIVE, selectionProgress * 0.06F);
                paint.fill(context, new Rect(cardX, cardY, cardW, cardH - CARD_CAPTION_HEIGHT),
                        fill | 0xFF000000, UNIT);

                String label = item.label();
                int textColor = !available ? MenuStyle.TEXT_MUTED : MenuStyle.TEXT_PRIMARY;
                visibleCards.add(new VisibleCard(
                        item, cardX, cardY, cardW, cardH,
                        available, equipped, hoverProgress, label, textColor
                ));
            }

            BatchedRectangle.flushIfBatching();
            for (VisibleCard card : visibleCards) {
                if (!card.available) continue;
                Rect thumbnail = layout.thumbnailRect(new Rect(card.x(), card.y(), card.width(), card.height()));
                Main.getInstance().getScissorManager().push(GuiMatrix.mat4(context.getMatrices()),
                        card.x(), card.y(), card.width(), card.height() - CARD_CAPTION_HEIGHT);
                try {
                    renderCatalogModelPreview(context, card.item.id(),
                            thumbnail.x(), thumbnail.y(), thumbnail.width(), thumbnail.height());
                } finally {
                    BatchedRectangle.flushIfBatching();
                    Main.getInstance().getScissorManager().pop();
                }
            }

            for (VisibleCard card : visibleCards) {
                paint.drawWrappedText(context, card.label, MsdfFonts.medium(), CARD_LABEL_SIZE,
                        card.x() + UNIT, card.y() + card.height() - CARD_CAPTION_HEIGHT + UNIT,
                        card.width() - GAP, card.textColor);

                if (!card.equipped && !card.available) {
                    String missing = CosmeticPainter.fitText(MsdfFonts.bold(), Lang.t("cosmetics.missing_suffix"),
                            4.2F, card.width() - GAP * 2.0F);
                    MsdfRenderer.renderText(
                            MsdfFonts.bold(), missing, 4.2F, paint.applyGlobalAlpha(MenuStyle.TEXT_MUTED),
                            GuiMatrix.mat4(context.getMatrices()),
                            card.x() + card.width() - MsdfFonts.bold().getWidth(missing, 4.2F) - GAP,
                            card.y() + UNIT, 0.0F
                    );
                }
            }

            BatchedRectangle.flushIfBatching();
            context.getMatrices().pushMatrix();
            try {
                context.getMatrices().translate(0.0F, 0.0F);
                for (VisibleCard card : visibleCards) {
                    if (card.equipped) {
                        renderEquippedBadge(context, card.x(), card.y(), card.width(), card.height() - CARD_CAPTION_HEIGHT);
                    }
                    if (card.hoverProgress > 0.002F) {
                        rectangle.render(ShapeProperties.create(context.getMatrices(), card.x() + 0.5F, card.y() + 0.5F,
                                        card.width() - 1, card.height() - CARD_CAPTION_HEIGHT - 1)
                                .round(UNIT - 0.5F).color(0).thickness(1.6F)
                                .outlineColor(paint.applyGlobalAlpha(MenuStyle.withAlpha(MenuStyle.TEXT_MUTED,
                                        card.hoverProgress * 0.75F))).build());
                    }
                }
                BatchedRectangle.flushIfBatching();
            } finally {
                context.getMatrices().popMatrix();
            }
        } finally {
            BatchedRectangle.flushIfBatching();
            Main.getInstance().getScissorManager().pop();
        }
        renderCatalogScrollbar(context, layout, maxScroll);
    }

    private void renderEquippedBadge(DrawContext context, float cardX, float cardY, float cardW, float cardH) {
        String worn = Lang.t("cosmetics.equipped");
        Rect bar = new Rect(cardX, cardY + cardH - 12, cardW, 12);
        paint.fill(context, bar, 0xFF075912, UNIT);
        paint.fill(context, new Rect(bar.x(), bar.y(), bar.width(), UNIT), 0xFF075912, 0);
        float textWidth = MsdfFonts.medium().getWidth(worn, 5.2F);
        float checkX = bar.centerX() - (textWidth + 10) * 0.5F + 3;
        paint.fill(context, new Rect(checkX - 3, bar.centerY() - 3, 6, 6), 0xFF00DF60, 3);
        paint.stroke(context, checkX - 1.5F, bar.centerY(), checkX - 0.3F, bar.centerY() + 1.2F, 0xFF075912);
        paint.stroke(context, checkX - 0.3F, bar.centerY() + 1.2F, checkX + 1.7F, bar.centerY() - 1.4F, 0xFF075912);
        paint.text(context, worn, 5.2F, checkX + 6,
                MenuStyle.centerMsdfTextY(5.2F, bar.y(), bar.height()), 0xFF00DF60);
    }

    private void renderCatalogScrollbar(DrawContext context, Layout layout, double maxScroll) {
        if (maxScroll <= 0.0D) return;
        Rect thumb = layout.catalogScrollThumb(maxScroll, ui.scroll.offset());
        paint.fill(context, new Rect(thumb.x() + 3, thumb.y(), 2, thumb.height()),
                ui.scroll.dragging() ? MenuStyle.TEXT_MUTED : MenuStyle.BORDER_LIGHT, 1);
    }

    private void renderCatalogModelPreview(DrawContext context, String selection,
                                           float previewX, float previewY, float previewW, float previewH) {
        if (paint.alpha < 0.02F) return;
        hasVisibleCatalogModels = true;
        CosmeticsRenderer.requestModelWarmup(selection);
        CosmeticsRenderer.renderCatalogModel(context, selection, previewX, previewY, previewW, previewH, paint.alpha);
    }

    private record VisibleCard(
            CatalogItem item,
            float x,
            float y,
            float width,
            float height,
            boolean available,
            boolean equipped,
            float hoverProgress,
            String label,
            int textColor
    ) {
    }

    private static final class CardAnimations {
        private final Animation hover = new DecelerateAnimation().setMs(150).setValue(1);
        private final Animation selection = new DecelerateAnimation().setMs(180).setValue(1);

        private CardAnimations(boolean hovered, boolean selected) {
            hover.setDirectionAndFinish(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
            selection.setDirectionAndFinish(selected ? Direction.FORWARDS : Direction.BACKWARDS);
        }
    }
}
