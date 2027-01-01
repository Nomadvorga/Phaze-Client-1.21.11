package vorga.phazeclient.implement.menu.components.implement.settings;

import vorga.phazeclient.implement.menu.TextInput;

import vorga.phazeclient.base.util.render.GuiMatrix;

import org.joml.Matrix3x2fStack;

import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.BraceCompletion;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.system.font.FontRenderer;
import vorga.phazeclient.implement.menu.font.GuiFonts;

import static vorga.phazeclient.api.system.font.Fonts.Type.INTER_BOLD;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.menu.MenuStyle;

@FieldDefaults(level = AccessLevel.PRIVATE)
public class TextComponent extends AbstractSettingComponent {

    static int ACTIVE_TEXT_COMPONENT_ID = 0;
    int myActivationId = -1;

    boolean typing;
    final TextSetting setting;
    float rectX, rectY, rectWidth, rectHeight;
    boolean dragging;
    int cursorPosition = 0;
    int selectionStart = -1;
    int selectionEnd = -1;
    long lastClickTime = 0;
    float xOffset = 0;
    String text = "";
    final BraceCompletion completion = new BraceCompletion();

    public TextComponent(TextSetting setting) {
        this(setting, setting);
    }

    protected TextComponent(TextSetting owner, TextSetting setting) {
        super(owner);
        this.setting = setting;
        this.text = setting.getText() != null ? setting.getText() : "";
        this.cursorPosition = text.length();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        updateVisibilityAnimation();

        if (typing && myActivationId != ACTIVE_TEXT_COMPONENT_ID) {
            clearFocus();
        }
        if (!typing && (setting.isNameOverride() || !setting.getTabCompletions().isEmpty())) {
            String stored = setting.getText() == null ? "" : setting.getText();
            if (!stored.equals(text)) {
                text = stored;
                cursorPosition = TextInput.boundary(text, cursorPosition);
                clearSelection();
                completion.reset();
            }
        }

        var labelFont = GuiFonts.getSize(14, INTER_BOLD);

        boolean isModified = setting.isModified();
        float textOffset = animatedTextOffset(isModified);

        Matrix3x2fStack matrix = context.getMatrices();

        height = ROW_HEIGHT;
        float hoverProgress = animatedCardHover(MathUtil.isHovered(mouseX, mouseY, x, y, width, height));
        renderSettingCard(context, typing ? 1.0f : 0.0f, hoverProgress);
        renderInput(context, mouseX, mouseY, x + width - 61.5F, y + height / 2 - 6.0F, 53.0F, 12.0F);

        resetIcon.position(x, y, height).alpha(currentAlpha).modified(isModified).render(context);

        float textX = x + 10 + textOffset;
        String labelText = label.singleLine(setting.getLocalizedName());
        label.render(matrix, labelFont, labelText, textX, centeredTextY(labelFont, labelText),
                rectX - 8.0F, y, height, primaryText());
        updateLabelHover(mouseX, mouseY);
    }

    protected final String inputText() { return text; }

    protected final void clearInput() {
        text = "";
        cursorPosition = 0;
        xOffset = 0;
        clearSelection();
        completion.reset();
    }

    protected final void renderInput(DrawContext context, int mouseX, int mouseY,
                                     float left, float top, float inputWidth, float inputHeight) {
        if (typing && myActivationId != ACTIVE_TEXT_COMPONENT_ID) clearFocus();
        Matrix3x2fStack matrix = context.getMatrices();
        FontRenderer font = GuiFonts.getSize(12);
        rectX = left;
        rectY = top;
        rectWidth = inputWidth;
        rectHeight = inputHeight;
        if (MathUtil.isHovered(mouseX, mouseY, rectX, rectY, rectWidth, rectHeight)
                || (hasTypingFocus() && mouseX != INACTIVE_MOUSE)) {
            vorga.phazeclient.api.system.cursor.CursorManager.requestBeam();
        }

        rectangle.render(ShapeProperties.create(matrix, rectX, rectY, rectWidth, rectHeight)
                .round(2).thickness(1.1F)
                .outlineColor(MenuStyle.withAlpha(typing ? MenuStyle.CHIP_ACTIVE : MenuStyle.BORDER, currentAlpha))
                .color(MenuStyle.withAlpha(MenuStyle.PANEL_CHIP, currentAlpha))
                .build());

        if (dragging && mouseX != INACTIVE_MOUSE) {
            cursorPosition = getCursorIndexAt(mouseX);
            if (selectionStart == -1) selectionStart = cursorPosition;
            selectionEnd = cursorPosition;
        }

        updateXOffset(font, cursorPosition);

        String displayText = text.isEmpty() ? (setting.getText() == null ? "" : setting.getText()) : text;
        float inputTextY = centeredTextY(font, displayText.isEmpty() ? "I" : displayText, rectY, rectHeight);
        float cursorTop = inputTextY - 2.5F;
        float cursorHeight = Math.max(7.0F, renderedTextHeight(font, "I"));

        ScissorManager scissorManager = Main.getInstance().getScissorManager();
        scissorManager.push(GuiMatrix.mat4(matrix),
                rectX + 1, rectY + 1, rectWidth - 2, rectHeight - 2);
        try {
        if (typing && selectionStart != -1 && selectionEnd != -1 && selectionStart != selectionEnd) {
            int start = Math.max(0, Math.min(getStartOfSelection(), text.length()));
            int end = Math.max(0, Math.min(getEndOfSelection(), text.length()));
            if (start < end) {
                float selectionXStart = rectX + 3 - xOffset + font.getStringWidth(text.substring(0, start)) - MenuStyle.SELECTION_PADDING;
                float selectionXEnd = rectX + 3 - xOffset + font.getStringWidth(text.substring(0, end)) + MenuStyle.SELECTION_PADDING;
                float selectionWidth = selectionXEnd - selectionXStart;

                float selSelH = Math.max(8.0F, cursorHeight + 2.0F);
                float selSelY = rectY + (rectHeight - selSelH) * 0.5F;
                rectangle.render(ShapeProperties.create(matrix, selectionXStart, selSelY, selectionWidth, selSelH)
                        .color(MenuStyle.withAlpha(MenuStyle.CHIP_ACTIVE, currentAlpha))
                        .build());
            }
        }

        font.drawString(matrix, text, rectX + 3 - xOffset, inputTextY,
                MenuStyle.withAlpha(typing ? MenuStyle.TEXT_PRIMARY : MenuStyle.TEXT_MUTED, currentAlpha));

        if (!typing && text.isEmpty()) {
            text = setting.getText() == null ? "" : setting.getText();
            font.drawString(matrix, text, rectX + 3, inputTextY, mutedText());
        }

        long currentTime = System.currentTimeMillis();
        boolean focused = typing && (currentTime % 1000 < 500);
        if (typing) vorga.phazeclient.api.system.animation.FrameRepaint.blink(500L);

        if (focused && (selectionStart == -1 || selectionStart == selectionEnd)) {
            float cursorX = font.getStringWidth(text.substring(0, cursorPosition));
            rectangle.render(ShapeProperties.create(matrix, rectX + 3 - xOffset + cursorX, cursorTop, 0.5F, cursorHeight)
                    .color(MenuStyle.withAlpha(0xFFFFFFFF, currentAlpha))
                    .build());
        }

        } finally {
            scissorManager.pop();
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {

        if (!dragging) {
            return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        completion.reset();
        if (button == 0 && resetIcon.isHovered(mouseX, mouseY)) {
            playButtonClickSound();
            setting.reset();
            text = setting.getText() != null ? setting.getText() : "";
            cursorPosition = text.length();
            clearSelection();
            xOffset = 0;
            return true;
        }

        boolean insideRect = MathUtil.isHovered(mouseX, mouseY, rectX, rectY, rectWidth, rectHeight);
        if (insideRect && button == 0) {
            playButtonClickSound();

            ACTIVE_TEXT_COMPONENT_ID++;
            myActivationId = ACTIVE_TEXT_COMPONENT_ID;
            typing = true;
            long currentTime = System.currentTimeMillis();
            if (currentTime - lastClickTime < 250) {
                selectionStart = 0;
                selectionEnd = text.length();
            } else {
                typing = true;
                dragging = true;
                lastClickTime = currentTime;
                cursorPosition = getCursorIndexAt(mouseX);
                selectionStart = cursorPosition;
                selectionEnd = cursorPosition;
            }
            return true;
        } else {

            clearFocus();
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean isHover(double mouseX, double mouseY) {
        if (!setting.isVisible()) {
            return false;
        }
        if (MathUtil.isHovered(mouseX, mouseY, rectX, rectY, rectWidth, rectHeight)) {
            return true;
        }
        return MathUtil.isHovered(mouseX, mouseY, x + 9, y + 6, width - rectWidth - 18, height - 12);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragging = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        completion.reset();
        if (hasTypingFocus() && TextInput.printable(chr)) {
            int start = hasSelection() ? getStartOfSelection() : cursorPosition;
            int end = hasSelection() ? getEndOfSelection() : cursorPosition;
            replaceText(start, end, Character.toString(chr));
            if (!setting.getTabCompletions().isEmpty()) return true;
        }
        return super.charTyped(chr, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (hasTypingFocus()) {
            if (keyCode == GLFW.GLFW_KEY_TAB && !setting.getTabCompletions().isEmpty()
                    && !hasSelection()
                    && (modifiers & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_SUPER)) == 0) {
                BraceCompletion.Result result = completion.complete(text, cursorPosition,
                        (modifiers & GLFW.GLFW_MOD_SHIFT) != 0, setting.getTabCompletions(), setting.getMax());
                if (result != null) {
                    text = result.text();
                    cursorPosition = result.cursor();
                    clearSelection();
                    persistCompletionText();
                    return true;
                }
            } else if (keyCode != GLFW.GLFW_KEY_LEFT_SHIFT && keyCode != GLFW.GLFW_KEY_RIGHT_SHIFT) {
                completion.reset();
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE && !setting.getTabCompletions().isEmpty()) {
                clearFocus();
                return true;
            }

            KeyInput input = new KeyInput(keyCode, scanCode, modifiers);
            if (input.hasCtrlOrCmd()) switch (keyCode) {
                case GLFW.GLFW_KEY_A -> selectAllText();
                case GLFW.GLFW_KEY_V -> { pasteFromClipboard(); return true; }
                case GLFW.GLFW_KEY_C -> { copyToClipboard(); return true; }
            }
            else switch (keyCode) {
                case GLFW.GLFW_KEY_BACKSPACE, GLFW.GLFW_KEY_DELETE, GLFW.GLFW_KEY_ENTER -> handleTextModification(keyCode);
                case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT -> moveCursor(keyCode, input.hasShift());
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    public boolean isTyping() {
        return hasTypingFocus();
    }

    public void clearFocus() {
        typing = false;
        dragging = false;
        lastClickTime = 0;
        clearSelection();
        completion.reset();
    }

    public void clearFocusIfOutside(double mouseX, double mouseY) {
        if (!MathUtil.isHovered(mouseX, mouseY, rectX, rectY, rectWidth, rectHeight)) clearFocus();
    }

    private boolean hasTypingFocus() {
        return typing && myActivationId == ACTIVE_TEXT_COMPONENT_ID && setting.isVisible();
    }

    private void persistCompletionText() {
        if (!setting.getTabCompletions().isEmpty() && text.length() <= setting.getMax()
                && !text.equals(setting.getText())) setting.setText(text);
    }

    private void pasteFromClipboard() {
        String clipboardText = TextInput.filter(client().keyboard.getClipboard(), Integer.MAX_VALUE);
        if (!clipboardText.isEmpty()) {
            replaceText(hasSelection() ? getStartOfSelection() : cursorPosition,
                    hasSelection() ? getEndOfSelection() : cursorPosition, clipboardText);
        }
    }

    private void copyToClipboard() {
        if (hasSelection()) {
            GLFW.glfwSetClipboardString(window().getHandle(), getSelectedText());
        }
    }

    private void selectAllText() {
        selectionStart = 0;
        selectionEnd = text.length();
    }

    private void deleteSelectedText() {
        replaceText(getStartOfSelection(), getEndOfSelection(), "");
    }

    private void handleTextModification(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) {
            if (hasSelection()) {
                deleteSelectedText();
            } else if (keyCode == GLFW.GLFW_KEY_DELETE) {
                if (cursorPosition < text.length()) replaceText(cursorPosition, text.offsetByCodePoints(cursorPosition, 1), "");
            } else if (cursorPosition > 0) {
                replaceText(text.offsetByCodePoints(cursorPosition, -1), cursorPosition, "");
            }
        } else if (keyCode == GLFW.GLFW_KEY_ENTER) {
            if (text.length() >= setting.getMin() && text.length() <= setting.getMax()) {
                setting.setText(text);
                typing = false;
            }
        }
    }

    private void moveCursor(int keyCode, boolean shiftDown) {
        if (shiftDown && selectionStart == -1) selectionStart = cursorPosition;
        if (keyCode == GLFW.GLFW_KEY_LEFT && cursorPosition > 0) {
            cursorPosition = text.offsetByCodePoints(cursorPosition, -1);
        } else if (keyCode == GLFW.GLFW_KEY_RIGHT && cursorPosition < text.length()) {
            cursorPosition = text.offsetByCodePoints(cursorPosition, 1);
        }
        updateSelectionAfterCursorMove(shiftDown);
    }

    private void updateSelectionAfterCursorMove(boolean shiftDown) {
        if (shiftDown) {
            selectionEnd = cursorPosition;
        } else {
            clearSelection();
        }
    }

    private void replaceText(int start, int end, String replacement) {
        if (start < 0) start = 0;
        if (end > text.length()) end = text.length();
        if (start > end) start = end;

        if (!replacement.isEmpty() && replacement.length() > setting.getMax() - (text.length() - (end - start))) return;
        text = text.substring(0, start) + replacement + text.substring(end);
        cursorPosition = start + replacement.length();
        clearSelection();
        persistCompletionText();
    }

    private boolean hasSelection() {
        return selectionStart != -1 && selectionEnd != -1 && selectionStart != selectionEnd;
    }

    private String getSelectedText() {
        return text.substring(getStartOfSelection(), getEndOfSelection());
    }

    private int getStartOfSelection() {
        return Math.min(selectionStart, selectionEnd);
    }

    private int getEndOfSelection() {
        return Math.max(selectionStart, selectionEnd);
    }

    private void clearSelection() {
        selectionStart = -1;
        selectionEnd = -1;
    }

    private int getCursorIndexAt(double mouseX) {
        FontRenderer font = GuiFonts.getSize(12, INTER_BOLD);
        float relativeX = (float) mouseX - rectX - 3 + xOffset;
        int position = 0;
        while (position < text.length()) {
            int next = text.offsetByCodePoints(position, 1);
            float textWidth = font.getStringWidth(text.substring(0, next));
            if (textWidth > relativeX) {
                break;
            }
            position = next;
        }
        return position;
    }

    private void updateXOffset(FontRenderer font, int cursorPosition) {
        float cursorX = font.getStringWidth(text.substring(0, cursorPosition));
        if (cursorX < xOffset) {
            xOffset = cursorX;
        } else if (cursorX - xOffset > rectWidth - 7) {
            xOffset = cursorX - (rectWidth - 7);
        }
    }
}
