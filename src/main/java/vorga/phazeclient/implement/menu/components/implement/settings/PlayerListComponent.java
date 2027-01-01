package vorga.phazeclient.implement.menu.components.implement.settings;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.implement.PlayerListSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import java.util.HashMap;
import java.util.Map;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.UiMsdfIconAtlas;
import vorga.phazeclient.implement.menu.font.GuiFonts;

import static vorga.phazeclient.api.system.font.Fonts.Type.INTER_BOLD;

final class PlayerListComponent extends TextComponent {
    private static final Identifier REMOVE = Identifier.of("phaze", "textures/menu/cross.png");
    private static final float HEADER = 42, ROW = 17, BUTTON = 15;
    private final PlayerListSetting players;
    private static final int HOVER_MS = 160;
    private final Animation addHover = hoverAnimation();
    private final Map<String, Animation> removeHovers = new HashMap<>();
    private float addLeft;

    PlayerListComponent(PlayerListSetting players) {
        super(players, new TextSetting("Username", "").setMax(64));
        this.players = players;
    }

    @Override public float getExpandedHeight() {
        return HEADER + players.names().size() * ROW + 3;
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        updateVisibilityAnimation();
        height = getExpandedHeight();
        renderSettingCard(context, 0, 0);
        var matrix = context.getMatrices();
        var title = GuiFonts.getSize(14, INTER_BOLD);
        var font = GuiFonts.getSize(12);
        var names = players.names();
        String label = players.getName();
        title.drawString(matrix, label, x + 10, centeredTextY(title, label, y, 21), primaryText());
        String name = inputText().strip();
        boolean valid = PlayerListSetting.valid(name);
        boolean duplicate = valid && players.contains(name);
        boolean full = names.size() == PlayerListSetting.LIMIT;
        String status = full || name.isEmpty() || valid && !duplicate ? names.size() + "/" + PlayerListSetting.LIMIT
                : Lang.t(duplicate ? "team_view.duplicate" : "team_view.invalid");
        font.drawString(matrix, status, x + width - 10 - font.getStringWidth(status),
                centeredTextY(font, status, y, 21), mutedText());

        String add = Lang.t("waypoints.add");
        float buttonWidth = 22 + font.getStringWidth(add);
        addLeft = x + width - 8 - buttonWidth;
        renderInput(context, mouseX, mouseY, x + 8, y + 21, addLeft - x - 13, BUTTON);
        if (!isTyping() && inputText().isEmpty()) {
            String hint = Lang.t("team_view.username");
            font.drawString(matrix, hint, x + 13, centeredTextY(font, hint, y + 21, BUTTON), mutedText());
        }
        boolean enabled = valid && !duplicate && !full;
        boolean hover = enabled && overAdd(mouseX, mouseY);
        addHover.setDirection(hover ? Direction.FORWARDS : Direction.BACKWARDS);
        float addProgress = addHover.getOutputFloat();
        if (hover) CursorManager.requestHand();
        int fill = MenuStyle.mix(MenuStyle.CARD_INNER, MenuStyle.CHIP_ACTIVE, enabled ? .35F + .3F * addProgress : 0);
        rectangle.render(ShapeProperties.create(matrix, addLeft, y + 21, buttonWidth, BUTTON)
                .round(3.5F).thickness(1.2F)
                .outlineColor(MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.BORDER, MenuStyle.BORDER_LIGHT, addProgress), currentAlpha))
                .color(MenuStyle.withAlpha(fill, currentAlpha)).build());
        int ink = enabled ? MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.TEXT_PRIMARY, 0xFFFFFFFF, addProgress * .2F), currentAlpha) : mutedText();
        UiMsdfIconAtlas.renderPlus(context, addLeft + 8, y + 21 + BUTTON / 2, 5.5F, ink);
        font.drawString(matrix, add, addLeft + 14, centeredTextY(font, add, y + 21, BUTTON), ink);

        removeHovers.keySet().retainAll(names);
        for (int index = 0; index < names.size(); index++) {
            float top = y + HEADER + index * ROW;
            String saved = names.get(index);
            boolean remove = overRemove(mouseX, mouseY, index);
            Animation animation = removeHovers.computeIfAbsent(saved, ignored -> hoverAnimation());
            animation.setDirection(remove ? Direction.FORWARDS : Direction.BACKWARDS);
            float removeProgress = animation.getOutputFloat();
            if (remove) CursorManager.requestHand();
            if (removeProgress > 0) {
                rectangle.render(ShapeProperties.create(matrix, x + width - 24, top, 16, ROW - 1)
                        .round(3.5F).color(MenuStyle.withAlpha(MenuStyle.CARD_INNER, currentAlpha * removeProgress)).build());
            }
            font.drawString(matrix, saved, x + 11, centeredTextY(font, saved, top, ROW - 1), primaryText());
            UiMsdfIconAtlas.renderIconInkFitted(context, REMOVE, x + width - 16, top + 8, 6, 6,
                    MenuStyle.withAlpha(MenuStyle.mix(MenuStyle.TEXT_MUTED, MenuStyle.TEXT_PRIMARY, removeProgress), currentAlpha));
        }
        updateLabelHover(mouseX, mouseY);
    }

    private static Animation hoverAnimation() {
        return new DecelerateAnimation().setMs(HOVER_MS).setValue(1).setDirectionAndFinish(Direction.BACKWARDS);
    }

    private boolean overAdd(double mouseX, double mouseY) {
        return MathUtil.isHovered(mouseX, mouseY, addLeft, y + 21, x + width - 8 - addLeft, BUTTON);
    }

    private boolean overRemove(double mouseX, double mouseY, int index) {
        return MathUtil.isHovered(mouseX, mouseY, x + width - 24, y + HEADER + index * ROW, 16, ROW - 1);
    }

    @Override public boolean isHover(double mouseX, double mouseY) {
        return players.isVisible() && MathUtil.isHovered(mouseX, mouseY, x, y, width, getExpandedHeight());
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0 || !isHover(mouseX, mouseY)) return false;
        if (overAdd(mouseX, mouseY)) {
            submit();
            return true;
        }
        int index = (int) Math.floor((mouseY - y - HEADER) / ROW);
        if (index >= 0 && index < players.names().size() && overRemove(mouseX, mouseY, index)) {
            players.remove(players.names().get(index));
            playButtonClickSound();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void submit() {
        if (players.add(inputText())) {
            clearInput();
            playButtonClickSound();
        }
    }

    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!isTyping()) return false;
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            submit();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            clearInput();
            clearFocus();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
