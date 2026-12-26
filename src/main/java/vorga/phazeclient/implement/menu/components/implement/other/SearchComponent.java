package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.implement.menu.TextInput;

import vorga.phazeclient.base.util.render.GuiMatrix;

import org.joml.Matrix3x2fStack;

import lombok.Getter;
import lombok.Setter;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.FrameRepaint;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFont;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;

public class SearchComponent extends AbstractComponent {
    public static boolean typing = false;
    private int cursorPosition = 0;
    private int selectionStart = -1;
    private int selectionEnd = -1;
    private boolean dragging = false;
    private long lastClickTime = 0;
    private float xOffset = 0;
    @Getter
    private String text = "";
    @Setter
    @Getter
    private ModuleCategory previousCategory = ModuleCategory.ALL;

    private float animatedWidth = 82;
    private static final float COLLAPSED_WIDTH = 82;
    private static final float EXPANDED_WIDTH = 82;
    private static final float ICON_SIZE = 7;
    private static final float ICON_X_INSET = 4.0F;
    private static final float SEARCH_HEIGHT = 14;
    private static final float SEARCH_TEXT_SIZE = 6.0F;
    private static final float MSDF_GLYPH_TRACKING = 0.05F * 0.5F * SEARCH_TEXT_SIZE;
    private static final Identifier SEARCH_ICON = Identifier.ofVanilla("textures/search.png");
    private static final float INPUT_SCISSOR_RIGHT_INSET = 2.0F;
    private final Animation hoverAnimation = new DecelerateAnimation().setMs(200).setValue(0.15f);
    private final Animation selectAnimation = new DecelerateAnimation().setMs(200).setValue(1);

    public float getAnimationProgress() {
        float denominator = EXPANDED_WIDTH - COLLAPSED_WIDTH;
        if (Math.abs(denominator) < 0.001f) {
            return 1.0f;
        }
        return (animatedWidth - COLLAPSED_WIDTH) / denominator;
    }

    public void setText(String text) {
        this.text = text;
        cursorPosition = text.length();
        clearSelection();
    }

    public void setCursorPosition(int position) {
        this.cursorPosition = TextInput.boundary(text, position);
    }

    private boolean hasSelection() {
        return selectionStart != -1 && selectionEnd != -1 && selectionStart != selectionEnd;
    }

    private int selStart() { return Math.min(selectionStart, selectionEnd); }
    private int selEnd() { return Math.max(selectionStart, selectionEnd); }

    private void clearSelection() {
        selectionStart = -1;
        selectionEnd = -1;
    }

    private void deleteSelectedText() {
        if (hasSelection()) {
            int s = selStart();
            int e = selEnd();
            text = text.substring(0, s) + text.substring(e);
            cursorPosition = s;
            clearSelection();
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        Matrix3x2fStack matrix = context.getMatrices();
        MsdfFont font = MsdfFonts.bold();

        if (dragging && typing && mouseX != INACTIVE_MOUSE) {
            cursorPosition = getCursorIndexAt(mouseX);
            if (selectionStart == -1) selectionStart = cursorPosition;
            selectionEnd = cursorPosition;
        }

        updateXOffset(font, cursorPosition);

        float targetWidth = typing ? EXPANDED_WIDTH : COLLAPSED_WIDTH;
        animatedWidth = MathHelper.lerp(delta * 0.5F, animatedWidth, targetWidth);
        if (Math.abs(animatedWidth - targetWidth) > 0.02F) FrameRepaint.now();
        if (typing) FrameRepaint.blink(500L);

        width = animatedWidth;
        height = SEARCH_HEIGHT;

        boolean isSearchSelected = MenuScreen.INSTANCE.getCategory() == ModuleCategory.SEARCH;

        boolean isHovered = MathUtil.isHovered(mouseX, mouseY, x, y, width, height);
        hoverAnimation.setDirection(isHovered ? Direction.FORWARDS : Direction.BACKWARDS);

        if (isHovered || (typing && mouseX != INACTIVE_MOUSE)) {
            vorga.phazeclient.api.system.cursor.CursorManager.requestBeam();
        }

        selectAnimation.setDirection(isSearchSelected ? Direction.FORWARDS : Direction.BACKWARDS);

        float hoverProgress = hoverAnimation.getOutputFloat();
        float selectProgress = selectAnimation.getOutputFloat();

        int outlineColor = MenuStyle.mix(MenuStyle.BORDER, MenuStyle.CHIP_ACTIVE, selectProgress);
        outlineColor = MenuStyle.mix(outlineColor, MenuStyle.CHIP_ACTIVE, hoverProgress * 0.5F);
        int iconColor = MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, selectProgress);

        rectangle.render(ShapeProperties.create(matrix, x, y, width, height)
                .round(2).thickness(3.0F).softness(1).outlineColor(applyGlobalAlpha(outlineColor)).color(0).build());

        float iconX;
        float iconY = y + (height - ICON_SIZE) / 2;

        if (animatedWidth < EXPANDED_WIDTH - 1) {
            float progress = (animatedWidth - COLLAPSED_WIDTH) / (EXPANDED_WIDTH - COLLAPSED_WIDTH);
            float collapsedIconX = x + ICON_X_INSET;
            float expandedIconX = x + ICON_X_INSET;
            iconX = MathHelper.lerp(progress, collapsedIconX, expandedIconX);
        } else {
            iconX = x + ICON_X_INSET;
        }

        UiMsdfIconAtlas.renderIcon(context, SEARCH_ICON, iconX, iconY, ICON_SIZE, ICON_SIZE,
                applyGlobalAlpha(iconColor), true);

        float animationProgress = getAnimationProgress();
        float textAlpha = Math.max(0, Math.min(1.0F, (animationProgress - 0.2F) / 0.6F));
        float textInset = inputTextXOffset(font);
        float textX = x + textInset - xOffset;

        if (textAlpha > 0.01F) {
            String displayText = text;
            float inputTextY = MenuStyle.centerMsdfTextY(SEARCH_TEXT_SIZE, y, height);

            ScissorManager scissor = Main.getInstance().getScissorManager();
            float clipInset = textInset - vorga.phazeclient.api.system.font.msdf.MsdfTextMetrics.PEN_OFFSET_X - MenuStyle.SELECTION_PADDING;
            scissor.push(GuiMatrix.mat4(matrix), x + clipInset, y,
                    width - clipInset - INPUT_SCISSOR_RIGHT_INSET, height);

                if (typing && hasSelection()) {
                    int s = Math.max(0, Math.min(selStart(), text.length()));
                    int e = Math.max(0, Math.min(selEnd(), text.length()));
                    if (s < e) {
                        var selection = MenuStyle.selection(font, SEARCH_TEXT_SIZE, text, s, e);
                    float selX0 = textX + selection.x();
                    float selX1 = selX0 + selection.width();
                    float selH = 8.0F;
                        float selY = y + (height - selH) * 0.5F;
                        rectangle.render(ShapeProperties.create(matrix, selX0, selY, selX1 - selX0, selH)
                                .color(MenuStyle.withAlpha(MenuStyle.CHIP_ACTIVE, applyGlobalAlpha(textAlpha)))
                                .build());
                    }
                }

                if (!text.isEmpty() && typing) {
                    String searchText = text.toLowerCase(java.util.Locale.ROOT);

                    int autocompleteAlpha = (int) (applyGlobalAlpha(textAlpha) * 0x77) << 24;
                    int autocompleteColor = autocompleteAlpha | 0x777777;

                    Main.getInstance().getModuleProvider().getModules().stream()
                            .filter(Module::isVisible)
                            .filter(mod -> mod.getLocalizedName().toLowerCase(java.util.Locale.ROOT).startsWith(searchText))
                            .findFirst()
                            .ifPresentOrElse(module -> {
                                String completion = module.getLocalizedName();
                                String remainingText = completion.substring(text.length());
                                float textWidth = getRenderedTextWidth(font, text);
                                drawMsdfText(context, remainingText, textX + textWidth, inputTextY, autocompleteColor);
                            }, () -> findFirstMatchingSetting(searchText).ifPresent(setting -> {
                                String completion = setting.getLocalizedName();
                                String remainingText = completion.substring(text.length());
                                float textWidth = getRenderedTextWidth(font, text);
                                drawMsdfText(context, remainingText, textX + textWidth, inputTextY, autocompleteColor);
                            }));
                }

                if (displayText.isEmpty() && !typing) {
                    drawMsdfText(context, Lang.translate("Search"), x + textInset, inputTextY,
                            MenuStyle.withAlpha(MenuStyle.TEXT_MUTED, applyGlobalAlpha(textAlpha)));
                } else {
                    drawMsdfText(context, displayText, textX, inputTextY,
                            MenuStyle.withAlpha(0xFFFFFFFF, applyGlobalAlpha(textAlpha)));
                }

                scissor.pop();

                long currentTime = System.currentTimeMillis();
                boolean focused = typing && (currentTime % 1000 < 500);

                if (focused && textAlpha > 0.5F && !hasSelection()) {
                    float cursorX = font.getWidth(text.substring(0, cursorPosition), SEARCH_TEXT_SIZE);
                    int cursorColor = (int) (applyGlobalAlpha(textAlpha) * 255) << 24 | 0xFFFFFF;
                    float cursorHeight = 7.0F;
                    rectangle.render(ShapeProperties.create(matrix, x + textInset - xOffset + cursorX, y + (height - cursorHeight) * 0.5F, 0.5F, cursorHeight)
                            .color(cursorColor).build());
                }
            }
    }

    private static float inputTextXOffset(MsdfFont font) {
        UiMsdfIconAtlas.IconInk ink = UiMsdfIconAtlas.ink(SEARCH_ICON);
        return 2.0F * ICON_X_INSET + ICON_SIZE * (ink.left() + ink.right())
                - font.getInkLeft("Search", SEARCH_TEXT_SIZE);
    }

    private static float getRenderedTextWidth(MsdfFont font, String value) {
        return font.getWidth(value, SEARCH_TEXT_SIZE) + value.length() * MSDF_GLYPH_TRACKING;
    }

    private void drawMsdfText(DrawContext context, String value, float drawX, float drawY, int color) {
        if (value == null || value.isEmpty()) {
            return;
        }
        MsdfRenderer.renderText(MsdfFonts.bold(), value, SEARCH_TEXT_SIZE, color,
                GuiMatrix.mat4(context.getMatrices()), drawX, drawY, 0.0F);
    }


    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        boolean hovered = MathUtil.isHovered(mouseX, mouseY, x, y, width, height);
        if (hovered && button == 0) {
            long currentTime = System.currentTimeMillis();
            if (currentTime - lastClickTime < 250 && typing) {

                selectionStart = 0;
                selectionEnd = text.length();
                cursorPosition = text.length();
            } else {

                boolean wasTyping = typing;
                typing = true;
                lastClickTime = currentTime;

                if (wasTyping && animatedWidth > EXPANDED_WIDTH - 5) {
                    cursorPosition = getCursorIndexAt(mouseX);
                } else {
                    text = "";
                    cursorPosition = 0;
                    xOffset = 0;
                }

                dragging = true;
                selectionStart = cursorPosition;
                selectionEnd = cursorPosition;

                MenuScreen menuScreen = MenuScreen.INSTANCE;
                if (menuScreen.getCategory() != ModuleCategory.SEARCH) {
                    previousCategory = menuScreen.getCategory();
                }
                if (!text.isEmpty()) {
                    menuScreen.setCategory(ModuleCategory.SEARCH);
                }
            }
        } else {
            if (typing) {
                typing = false;
                clearSelection();
                if (text.isEmpty()) {
                    MenuScreen menuScreen = MenuScreen.INSTANCE;
                    if (menuScreen.getCategory() == ModuleCategory.SEARCH) {
                        menuScreen.setCategory(previousCategory);
                    }
                }
            }
        }
        return hovered && button == 0;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            dragging = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (button == 0 && dragging && typing) {
            cursorPosition = getCursorIndexAt(mouseX);
            if (selectionStart == -1) selectionStart = cursorPosition;
            selectionEnd = cursorPosition;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        float maxTextWidth = EXPANDED_WIDTH - ICON_SIZE - 17;
        if (typing && TextInput.printable(chr) && (hasSelection() || MsdfFonts.bold().getWidth(text, SEARCH_TEXT_SIZE) < maxTextWidth)) {
            if ((chr == '/' || chr == '.') && text.isEmpty()) {
                return true;
            }

            if (text.isEmpty()) {
                MenuScreen menuScreen = MenuScreen.INSTANCE;
                if (menuScreen.getCategory() != ModuleCategory.SEARCH) {
                    previousCategory = menuScreen.getCategory();
                    menuScreen.setCategory(ModuleCategory.SEARCH);
                }
            }

            deleteSelectedText();
            text = text.substring(0, cursorPosition) + Character.toString(chr) + text.substring(cursorPosition);
            cursorPosition += Character.charCount(chr);
            clearSelection();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (typing) {
            if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
                switch (keyCode) {
                    case GLFW.GLFW_KEY_A -> { selectionStart = 0; selectionEnd = text.length(); cursorPosition = text.length(); }
                    case GLFW.GLFW_KEY_C -> {
                        if (hasSelection()) {
                            GLFW.glfwSetClipboardString(window().getHandle(), text.substring(selStart(), selEnd()));
                        }
                    }
                    case GLFW.GLFW_KEY_X -> {
                        if (hasSelection()) {
                            GLFW.glfwSetClipboardString(window().getHandle(), text.substring(selStart(), selEnd()));
                            deleteSelectedText();
                        }
                    }
                    case GLFW.GLFW_KEY_V -> {
                        String clip = TextInput.filter(client().keyboard.getClipboard(), 1024);
                        if (clip != null && !clip.isEmpty()) {
                            deleteSelectedText();
                            float maxTextWidth = EXPANDED_WIDTH - ICON_SIZE - 17;
                            for (int i = 0; i < clip.length();) {
                                int c = clip.codePointAt(i);
                                i += Character.charCount(c);
                                if (MsdfFonts.bold().getWidth(text, SEARCH_TEXT_SIZE) >= maxTextWidth) break;
                                text = text.substring(0, cursorPosition) + Character.toString(c) + text.substring(cursorPosition);
                                cursorPosition += Character.charCount(c);
                            }
                            clearSelection();
                            MenuScreen menuScreen = MenuScreen.INSTANCE;
                            if (!text.isEmpty() && menuScreen.getCategory() != ModuleCategory.SEARCH) {
                                previousCategory = menuScreen.getCategory();
                                menuScreen.setCategory(ModuleCategory.SEARCH);
                            }
                        }
                    }
                }
            } else {
                switch (keyCode) {
                    case GLFW.GLFW_KEY_BACKSPACE, GLFW.GLFW_KEY_ENTER -> handleTextModification(keyCode);
                    case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT -> moveCursor(keyCode, modifiers);
                    case GLFW.GLFW_KEY_TAB -> handleTabCompletion();
                }
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void handleTextModification(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_BACKSPACE) {
            if (hasSelection()) {
                deleteSelectedText();
            } else if (cursorPosition > 0) {
                int start = text.offsetByCodePoints(cursorPosition, -1);
                text = text.substring(0, start) + text.substring(cursorPosition);
                cursorPosition = start;
            }

            if (text.isEmpty()) {
                MenuScreen menuScreen = MenuScreen.INSTANCE;
                if (menuScreen.getCategory() == ModuleCategory.SEARCH) {
                    menuScreen.setCategory(previousCategory);
                }
            }
        } else if (keyCode == GLFW.GLFW_KEY_ENTER) {
            typing = false;
            clearSelection();
            if (text.isEmpty()) {
                MenuScreen menuScreen = MenuScreen.INSTANCE;
                if (menuScreen.getCategory() == ModuleCategory.SEARCH) {
                    menuScreen.setCategory(previousCategory);
                }
            }
        }
    }

    private void moveCursor(int keyCode, int modifiers) {
        boolean shift = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0;
        if (shift && selectionStart == -1) selectionStart = cursorPosition;
        if (keyCode == GLFW.GLFW_KEY_LEFT && cursorPosition > 0) {
            cursorPosition = text.offsetByCodePoints(cursorPosition, -1);
        } else if (keyCode == GLFW.GLFW_KEY_RIGHT && cursorPosition < text.length()) {
            cursorPosition = text.offsetByCodePoints(cursorPosition, 1);
        }
        if (shift) {
            selectionEnd = cursorPosition;
        } else {
            clearSelection();
        }
    }

    private int getCursorIndexAt(double mouseX) {
        MsdfFont font = MsdfFonts.bold();
        float relativeX = (float) mouseX - x - inputTextXOffset(font) + xOffset;
        int position = 0;
        while (position < text.length()) {
            int next = text.offsetByCodePoints(position, 1);
            float textWidth = font.getWidth(text.substring(0, next), SEARCH_TEXT_SIZE);
            if (textWidth > relativeX) {
                break;
            }
            position = next;
        }
        return position;
    }

    private void updateXOffset(MsdfFont font, int cursorPosition) {
        float cursorX = font.getWidth(text.substring(0, cursorPosition), SEARCH_TEXT_SIZE);
        float availableWidth = width - ICON_SIZE - 17;
        if (cursorX < xOffset) {
            xOffset = cursorX;
        } else if (cursorX - xOffset > availableWidth) {
            xOffset = cursorX - availableWidth;
        }
    }

    private void handleTabCompletion() {
        if (!text.isEmpty()) {
            String searchText = text.toLowerCase();

            Main.getInstance().getModuleProvider().getModules().stream()
                    .filter(Module::isVisible)
                    .filter(mod -> mod.getLocalizedName().toLowerCase().startsWith(searchText))
                    .findFirst()
                    .ifPresentOrElse(module -> {
                        text = module.getLocalizedName();
                        cursorPosition = text.length();
                    }, () -> {
                        findFirstMatchingSetting(searchText).ifPresent(setting -> {
                            text = setting.getLocalizedName();
                            cursorPosition = text.length();
                        });
                    });
        }
    }

    private java.util.Optional<Setting> findFirstMatchingSetting(String searchText) {
        return Main.getInstance().getModuleProvider().getModules().stream()
                .filter(Module::isVisible)
                .flatMap(module -> findMatchingSettingInModule(module, searchText).stream())
                .findFirst();
    }

    private java.util.Optional<Setting> findMatchingSettingInModule(
            Module module, String searchText) {
        return module.settings().stream()
                .flatMap(setting -> findMatchingSettingRecursive(setting, searchText).stream())
                .findFirst();
    }

    private java.util.Optional<Setting> findMatchingSettingRecursive(
            Setting setting, String searchText) {

        if (setting.getLocalizedName().toLowerCase().startsWith(searchText)) {
            return java.util.Optional.of(setting);
        }

        if (setting instanceof GroupSetting groupSetting) {
            return groupSetting.getSubSettings().stream()
                    .flatMap(subSetting -> findMatchingSettingRecursive(subSetting, searchText).stream())
                    .findFirst();
        }

        return java.util.Optional.empty();
    }
}
