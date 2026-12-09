package vorga.phazeclient.implement.menu;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.KeyInput;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.implement.Rectangle;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.implement.update.UpdateCandidate;
import vorga.phazeclient.implement.update.UpdateService;

/** The main-menu update dialog, following Lunar's launcher and title-screen dialogs. */
final class MainMenuUpdateNotice {
    private static final Identifier CHECK_ICON = Identifier.of("phaze", "textures/menu/check.png");
    private static final Identifier DOWNLOAD_ICON = Identifier.of("phaze", "textures/menu/arrow_download.png");
    private static final Identifier CLOSE_ICON = Identifier.of("phaze", "textures/menu/cross.png");
    private static final int PANEL = 0xFF13141A;
    private static final int SURFACE = 0xFF22232C;
    private static final int TEXT_PRIMARY = 0xFFF2F3F8;
    private static final int TEXT_SECONDARY = 0xFFADB0BC;
    private static final int TEXT_MUTED = 0xFF9296A5;
    private static final int ACCENT = 0xFF08F461;
    private static final int[] FOCUS_ORDER = {3, 0, 2, 1};
    private static final ButtonPalette DOWNLOAD_PALETTE = new ButtonPalette(
            0xFF183A20, 0xFF285233, 0xFF112E17, 0xFF163E20, ACCENT, 0xFF46FF8B);
    private static final ButtonPalette LATER_PALETTE = new ButtonPalette(
            0xFF2B2C35, 0xFF3E404D, SURFACE, 0xFF30313C, TEXT_PRIMARY, TEXT_PRIMARY);
    private static final int ANIMATION_MS = 170;
    private static final float COMPACT_SCALE = 0.75F / 1.3F;
    private static final float PANEL_WIDTH = 600;
    private static final float PANEL_HEIGHT = 336;

    private final Rectangle rectangle = new Rectangle();
    private final Runnable download;
    private final Animation checkedAnimation = new DecelerateAnimation().setMs(ANIMATION_MS).setValue(1)
            .setDirectionAndFinish(Direction.BACKWARDS);
    private final Animation hoverAnimation = new DecelerateAnimation().setMs(ANIMATION_MS).setValue(1)
            .setDirectionAndFinish(Direction.BACKWARDS);
    private final Animation closeHoverAnimation = new DecelerateAnimation().setMs(ANIMATION_MS).setValue(1)
            .setDirectionAndFinish(Direction.BACKWARDS);
    private final Animation[] actionHoverAnimations = {
            new DecelerateAnimation().setMs(ANIMATION_MS).setValue(1).setDirectionAndFinish(Direction.BACKWARDS),
            new DecelerateAnimation().setMs(ANIMATION_MS).setValue(1).setDirectionAndFinish(Direction.BACKWARDS)
    };
    private boolean open;
    private boolean checked;
    private int focused = -1;
    private float progress;
    private Layout layout;
    private UpdateCandidate candidate;
    private String seenVersion;
    private final boolean fixedCandidate;

    MainMenuUpdateNotice(Runnable download) {
        this.download = download;
        this.fixedCandidate = false;
    }

    MainMenuUpdateNotice(Runnable download, UpdateCandidate initialCandidate) {
        this.download = download;
        this.fixedCandidate = true;
        this.candidate = initialCandidate;
        this.seenVersion = initialCandidate == null ? null : initialCandidate.version();
        this.open = initialCandidate != null && UpdateService.shouldShowNotice(initialCandidate.version());
    }

    boolean isOpen() {
        syncCandidate();
        return open && candidate != null && UpdateService.shouldShowNotice(candidate.version());
    }

    boolean isChecked() {
        return checked;
    }

    Layout currentLayout() {
        return layout;
    }

    UpdateCandidate candidate() {
        syncCandidate();
        return candidate;
    }

    void reset() {
        checked = false;
        focused = -1;
        progress = 0.0F;
        layout = null;
        open = candidate != null && UpdateService.shouldShowNotice(candidate.version());
        checkedAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        hoverAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        closeHoverAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        for (Animation animation : actionHoverAnimations) animation.setDirectionAndFinish(Direction.BACKWARDS);
    }

    private void syncCandidate() {
        if (fixedCandidate) return;
        UpdateCandidate available = UpdateService.available();
        if (available == null) return;
        if (!available.version().equals(seenVersion)) {
            candidate = available;
            seenVersion = available.version();
            if (UpdateService.shouldShowNotice(available.version())) {
                open = true;
                progress = 0.0F;
                focused = -1;
            }
        } else if (candidate == null) {
            candidate = available;
        }
    }

    void layout(float width, float height, float menuScale) {
        float scale = Math.max(0.05F, Math.min(menuScale * COMPACT_SCALE,
                Math.min((width - 16.0F) / PANEL_WIDTH, (height - 16.0F) / PANEL_HEIGHT)));
        layout = new Layout((width - PANEL_WIDTH * scale) / 2.0F,
                (height - PANEL_HEIGHT * scale) / 2.0F, scale);
    }

    void render(DrawContext context, float width, float height, float mouseX, float mouseY,
                float smoothing, float modalSmoothing) {
        syncCandidate();
        if (candidate == null || layout == null) return;
        progress += (1.0F - progress) * modalSmoothing;
        float alpha = 1.0F - (float) Math.pow(1.0F - progress, 3);
        box(context, 0, 0, width, height, 0, color(0x66000000, alpha));

        boolean moving = alpha < 0.98F;
        updateHover(mouseX, mouseY, moving, smoothing);
        drawPanelFrame(context, alpha);
        drawContent(context, alpha);
        drawButtons(context, alpha);
        drawCheckbox(context, alpha);
        drawClose(context, alpha);
    }

    private void drawPanelFrame(DrawContext context, float alpha) {
        box(context, layout.x(), layout.y(), layout.w(), layout.h(), 16 * layout.scale(), color(0xFF20212A, alpha));
        box(context, layout.x() + layout.scale(), layout.y() + layout.scale(),
                layout.w() - 2 * layout.scale(), layout.h() - 2 * layout.scale(),
                15 * layout.scale(), color(PANEL, alpha));
        box(context, layout.x() + layout.scale(), layout.y() + 244 * layout.scale(),
                layout.w() - 2 * layout.scale(), layout.scale(), 0, color(SURFACE, alpha));
    }

    private void drawContent(DrawContext context, float alpha) {
        float s = layout.scale();
        float contentX = layout.x() + 28 * s;
        leftText(context, MsdfFonts.medium(), "Обновление Phaze Client", 26 * s, contentX,
                layout.y() + 28 * s, color(TEXT_PRIMARY, alpha));
        drawVersion(context, contentX, layout.y() + 68 * s, 18 * s, alpha);
        leftText(context, MsdfFonts.medium(), "Установите новую версию, чтобы получить", 20 * s,
                contentX, layout.y() + 112 * s, color(TEXT_SECONDARY, alpha));
        leftText(context, MsdfFonts.medium(), "новые функции и исправления", 20 * s,
                contentX, layout.y() + 140 * s, color(TEXT_SECONDARY, alpha));
    }

    private void drawVersion(DrawContext context, float inkLeft, float y, float size, float alpha) {
        // The menu font has no bullet glyph; a slash keeps the two version labels readable.
        String version = "Phaze v" + candidate.version() + "  /  Minecraft " + candidate.minecraftVersion();
        float fittedSize = Math.min(size, size * (layout.w() - 56 * layout.scale())
                / Math.max(1, MsdfFonts.medium().getInkWidth(version, size)));
        leftText(context, MsdfFonts.medium(), version, fittedSize, inkLeft, y, color(TEXT_MUTED, alpha));
    }

    private void updateHover(float mouseX, float mouseY, boolean moving, float smoothing) {
        boolean hovered = !moving && layout.control(0).contains(mouseX, mouseY);
        hoverAnimation.setDirection(hovered || focused == 0 ? Direction.FORWARDS : Direction.BACKWARDS);
        if (hovered) CursorManager.requestHand();
        for (int i = 0; i < actionHoverAnimations.length; i++) {
            boolean actionHovered = !moving && layout.control(i + 1).contains(mouseX, mouseY);
            actionHoverAnimations[i].setDirection(actionHovered || focused == i + 1
                    ? Direction.FORWARDS : Direction.BACKWARDS);
            if (actionHovered) CursorManager.requestHand();
        }
        boolean closeHovered = !moving && layout.control(3).contains(mouseX, mouseY);
        closeHoverAnimation.setDirection(closeHovered || focused == 3 ? Direction.FORWARDS : Direction.BACKWARDS);
        if (closeHovered) CursorManager.requestHand();
        // Keep the dialog's response compatible with the menu's frame-time smoothing.
        if (smoothing <= 0.0F) hoverAnimation.setDirectionAndFinish(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
    }

    private void drawCheckbox(DrawContext context, float alpha) {
        float s = layout.scale();
        float state = checkedAnimation.getOutputFloat();
        float hover = hoverAnimation.getOutputFloat();
        Bounds check = layout.control(0);
        String label = "Не напоминать об этой версии";
        float textSize = 18 * s;
        float checkSize = 20 * s;
        float checkY = check.y() + (check.h() - checkSize) / 2;
        float checkX = check.x();
        int border = MenuStyle.mix(MenuStyle.mix(0xFF555762, 0xFF8B8E9A, hover), ACCENT, state);
        if (focused == 0) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), checkX - 4 * s, checkY - 4 * s,
                            checkSize + 8 * s, checkSize + 8 * s).round(8 * s).softness(1).thickness(s)
                    .outlineColor(color(TEXT_SECONDARY, alpha)).color(0).build());
        }
        box(context, checkX, checkY, checkSize, checkSize, 5 * s, color(border, alpha));
        box(context, checkX + s, checkY + s, checkSize - 2 * s, checkSize - 2 * s,
                4 * s, color(MenuStyle.mix(SURFACE, DOWNLOAD_PALETTE.fill(), state), alpha));
        if (state > 0.01F) {
            UiMsdfIconAtlas.renderIconInkFitted(context, CHECK_ICON, checkX + checkSize / 2,
                    checkY + checkSize / 2, 12 * s, 12 * s, color(ACCENT, alpha * state));
        }
        leftText(context, MsdfFonts.medium(), label, textSize, checkX + checkSize + 12 * s,
                check.y() + (check.h() - textSize * 0.7F) / 2,
                color(MenuStyle.mix(TEXT_SECONDARY, TEXT_PRIMARY, hover), alpha));
    }

    private void drawButtons(DrawContext context, float alpha) {
        button(context, layout.control(1), "Скачать", DOWNLOAD_ICON, DOWNLOAD_PALETTE,
                actionHoverAnimations[0].getOutputFloat(), focused == 1, layout.scale(), alpha);
        button(context, layout.control(2), "Позже", null, LATER_PALETTE,
                actionHoverAnimations[1].getOutputFloat(), focused == 2, layout.scale(), alpha);
    }

    private void drawClose(DrawContext context, float alpha) {
        float s = layout.scale();
        Bounds close = layout.control(3);
        float hover = closeHoverAnimation.getOutputFloat();
        box(context, close.x(), close.y(), close.w(), close.h(), 8 * s, color(SURFACE, alpha * hover));
        if (focused == 3) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), close.x(), close.y(), close.w(), close.h())
                    .round(8 * s).softness(1).thickness(s)
                    .outlineColor(color(TEXT_SECONDARY, alpha)).color(0).build());
        }
        UiMsdfIconAtlas.renderIconInkFitted(context, CLOSE_ICON, close.x() + close.w() / 2,
                close.y() + close.h() / 2, 20 * s, 20 * s,
                color(MenuStyle.mix(TEXT_SECONDARY, TEXT_PRIMARY, hover), alpha));
    }

    void mouseClicked(float x, float y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || layout == null || !isOpen()) return;
        if (1.0F - Math.pow(1.0F - progress, 3) < 0.98F) return;
        for (int index = 0; index < FOCUS_ORDER.length; index++) {
            if (layout.control(index).contains(x, y)) {
                focused = -1;
                activate(index);
                return;
            }
        }
    }

    void keyPressed(KeyInput input) {
        if (!isOpen()) return;
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
            activate(2);
        } else if (input.key() == GLFW.GLFW_KEY_TAB) {
            boolean backwards = (input.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;
            int position = -1;
            for (int i = 0; i < FOCUS_ORDER.length; i++) {
                if (FOCUS_ORDER[i] == focused) position = i;
            }
            focused = FOCUS_ORDER[position < 0 ? (backwards ? FOCUS_ORDER.length - 1 : 0)
                    : Math.floorMod(position + (backwards ? -1 : 1), FOCUS_ORDER.length)];
        } else if (focused >= 0 && (input.key() == GLFW.GLFW_KEY_ENTER
                || input.key() == GLFW.GLFW_KEY_KP_ENTER || input.key() == GLFW.GLFW_KEY_SPACE)) {
            activate(focused);
        }
    }

    private void activate(int index) {
        if (index == 0) {
            checked = !checked;
            checkedAnimation.setDirection(checked ? Direction.FORWARDS : Direction.BACKWARDS);
            return;
        }
        if (candidate != null && checked) UpdateService.ignore(candidate.version());
        UpdateService.dismissNoticeUntilRestart();
        open = false;
        if (index == 1) {
            download.run();
        }
    }

    private void button(DrawContext context, Bounds bounds, String label, Identifier icon,
                        ButtonPalette palette, float hover, boolean focused, float scale, float alpha) {
        float radius = 8 * scale;
        rectangle.render(ShapeProperties.create(context.getMatrices(), bounds.x(), bounds.y(), bounds.w(), bounds.h())
                .round(radius).softness(1).thickness(scale)
                .outlineColor(color(MenuStyle.mix(palette.outline(), palette.hoverOutline(), hover), alpha))
                .color(color(MenuStyle.mix(palette.fill(), palette.hoverFill(), hover), alpha)).build());
        if (focused) {
            rectangle.render(ShapeProperties.create(context.getMatrices(), bounds.x() - 4 * scale, bounds.y() - 4 * scale,
                             bounds.w() + 8 * scale, bounds.h() + 8 * scale).round(radius + 4 * scale).softness(1).thickness(scale)
                    .outlineColor(color(TEXT_SECONDARY, alpha)).color(0).build());
        }
        float textSize = 20 * scale;
        float iconHeight = 20 * scale;
        float iconWidth = icon == null ? 0 : iconHeight * UiMsdfIconAtlas.resolveAspectRatio(icon)
                * UiMsdfIconAtlas.ink(icon).width() / Math.max(0.0001F, UiMsdfIconAtlas.ink(icon).height());
        float gap = icon == null ? 0 : 8 * scale;
        MsdfFont font = MsdfFonts.medium();
        float totalWidth = iconWidth + gap + font.getInkWidth(label, textSize);
        float left = bounds.x() + (bounds.w() - totalWidth) / 2;
        float centerY = bounds.y() + bounds.h() / 2;
        int textColor = color(MenuStyle.mix(palette.text(), palette.hoverText(), hover), alpha);
        if (icon != null) {
            UiMsdfIconAtlas.renderIconInkFitted(context, icon, left + iconWidth / 2, centerY,
                    iconWidth, iconHeight, textColor);
        }
        leftText(context, font, label, textSize, left + iconWidth + gap,
                centerY - textSize * 0.35F, textColor);
    }

    private void box(DrawContext context, float x, float y, float w, float h, float radius, int color) {
        rectangle.render(ShapeProperties.create(context.getMatrices(), x, y, w, h)
                .round(Math.max(0, radius)).softness(1).color(color).build());
    }

    private static void leftText(DrawContext context, MsdfFont font, String text, float size,
                                 float inkLeft, float y, int color) {
        MsdfRenderer.renderText(font, text, size, color, GuiMatrix.mat4(context.getMatrices()),
                inkLeft - font.getInkLeft(text, size), y, 0);
    }

    private static int color(int color, float alpha) {
        return MenuStyle.withAlpha(color, alpha);
    }

    record Bounds(float x, float y, float w, float h) {
        boolean contains(float px, float py) {
            return px >= x && px <= x + w && py >= y && py <= y + h;
        }
    }

    private record ButtonPalette(int outline, int hoverOutline, int fill, int hoverFill, int text, int hoverText) {}

    record Layout(float x, float y, float scale) {
        float w() { return PANEL_WIDTH * scale; }
        float h() { return PANEL_HEIGHT * scale; }

        Bounds control(int index) {
            return switch (index) {
                case 0 -> bounds(28, 188, 328, 32);
                case 1 -> bounds(416, 264, 156, 44);
                case 2 -> bounds(292, 264, 112, 44);
                case 3 -> bounds(540, 24, 32, 32);
                default -> throw new IllegalArgumentException("Unknown update notice control: " + index);
            };
        }

        private Bounds bounds(float left, float top, float width, float height) {
            return new Bounds(x + left * scale, y + top * scale, width * scale, height * scale);
        }
    }
}
