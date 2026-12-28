package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.FrameRepaint;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.implement.cosmetics.CosmeticPreviewResources;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;

import java.util.ArrayList;
import java.util.List;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticViewState.CATEGORIES;

/** Owns the locker lifecycle, shared geometry and the order of the menu layers. */
public final class CosmeticsViewComponent extends AbstractComponent {
    private final Animation pageAnimation = new DecelerateAnimation().setMs(180).setValue(1);
    private final CosmeticViewState ui = new CosmeticViewState();
    private final CosmeticInput input = new CosmeticInput(ui, this::playButtonClickSound);
    private final CosmeticPainter paint = new CosmeticPainter();
    private final CosmeticCatalogPanel catalog = new CosmeticCatalogPanel(ui, paint);
    private final CosmeticLoadoutPanel loadout = new CosmeticLoadoutPanel(ui, paint);
    private final CosmeticToolbar toolbar = new CosmeticToolbar(ui, paint);
    private Layout currentLayout;

    public CosmeticsViewComponent() {
        pageAnimation.setDirectionAndFinish(Direction.BACKWARDS);
    }

    public void open() {
        input.release();
        loadout.releasePlayerPreview();
        ui.begin();
        CosmeticPreviewResources.track(MinecraftClient.getInstance().getResourceManager());
        pageAnimation.setDirectionAndFinish(Direction.FORWARDS);
        CosmeticsState.getInstance().refreshCatalog();
        List<String> prewarmIds = new ArrayList<>();
        for (CosmeticsState.CosmeticEntry entry : CosmeticsState.getInstance().getCatalog()) {
            prewarmIds.add(entry.name());
        }
        CosmeticsRenderer.prewarmCatalog(prewarmIds);
    }

    public void close() {
        ui.close();
        input.release();
        catalog.close();
        toolbar.close();
        pageAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        try {
            loadout.releasePlayerPreview();
        } finally {
            CosmeticsRenderer.discardPrewarmed();
        }
    }

    public boolean isOpen() {
        return ui.open;
    }

    public long catalogAnimationFrame() {
        return ui.open ? catalog.animationFrame() : 0;
    }

    public boolean shouldRender() {
        return ui.open || pageAnimation.getOutputFloat() > 0.002F;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (!shouldRender()) return;
        if (input.dragging()) FrameRepaint.now();
        if (ui.search.focused()) FrameRepaint.blink(500L);

        Layout layout = layout();
        paint.alpha = globalAlpha * pageAnimation.getOutputFloat();
        paint.left = layout.x();
        int pointerX = ui.sortOpen ? INACTIVE_MOUSE : mouseX;
        int pointerY = ui.sortOpen ? INACTIVE_MOUSE : mouseY;
        toolbar.renderTitle(context, layout);
        catalog.renderCategories(context, layout, pointerX, pointerY);
        catalog.renderCatalog(context, layout, pointerX, pointerY);
        loadout.renderPreview(context, layout, pointerX, pointerY);
        loadout.renderItemPicker(context, layout, pointerX, pointerY);
        toolbar.renderToolbar(context, layout, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        return ui.open && button == 0 && input.click(layout(), mouseX, mouseY);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        return ui.open && button == 0 && input.drag(layout(), mouseX, mouseY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return button == 0 && input.release();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        return ui.open && input.scroll(layout(), mouseX, mouseY, amount);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        return ui.open && ui.search.type(chr);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return ui.open && input.key(keyCode, modifiers);
    }

    Layout layout() {
        if (currentLayout == null || !currentLayout.matches(x, y, width, height)) {
            currentLayout = CosmeticLayout.compute(x, y, width, height, CATEGORIES.size());
        }
        return currentLayout;
    }
}
