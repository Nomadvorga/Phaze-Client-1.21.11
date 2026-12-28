package vorga.phazeclient.implement.menu.components.implement.window.implement.settings.group;

import vorga.phazeclient.base.util.render.GuiMatrix;

import org.joml.Matrix3x2fStack;

import lombok.Getter;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.implement.menu.components.implement.settings.SettingComponents;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.implement.menu.font.GuiFonts;

import static vorga.phazeclient.api.system.font.Fonts.Type.INTER_BOLD;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.color.ColorUtil;
import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;
import vorga.phazeclient.implement.menu.components.implement.window.AbstractWindow;
import vorga.phazeclient.implement.menu.components.implement.window.WindowManager;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

@Getter
public class GroupWindow extends AbstractWindow {
    private static final float HEADER = 19, FOOTER = 6, MAX_HEIGHT = 200;
    private final List<AbstractSettingComponent> components = new ArrayList<>();
    private final GroupSetting setting;
    private float cachedComponentHeight = 0.0F;

    public GroupWindow(GroupSetting setting) {
        this.setting = setting;

        SettingComponents.addAll(
                setting.getSubSettings(),
                components
        );
    }

    @Override
    public void drawWindow(DrawContext context, int mouseX, int mouseY, float delta) {
        Matrix3x2fStack matrix = context.getMatrices();

        ScissorManager scissorManager = Main.getInstance()
                .getScissorManager();

        cachedComponentHeight = calculateComponentHeight();
        height = Math.min(cachedComponentHeight, MAX_HEIGHT);
        double minScroll = height - cachedComponentHeight;
        scroll = MathHelper.clamp(scroll, minScroll, 0);
        smoothedScroll = MathHelper.clamp(MathHelper.lerp(0.1, smoothedScroll, scroll), minScroll, 0);

        rectangle.render(ShapeProperties.create(matrix, x, y, width, height)
                .round(4).thickness(2).softness(1).outlineColor(applyGlobalAlpha(ColorUtil.getOutline())).color(applyGlobalAlpha(ColorUtil.getGuiRectColor(1))).build());


        GuiFonts.getSize(15, INTER_BOLD).drawString(context.getMatrices(), setting.getLocalizedName(), x + 9, y + 10, applyGlobalAlpha(ColorUtil.getText()));

        float top = y + HEADER;
        float viewport = height - HEADER - FOOTER;
        boolean clipped = cachedComponentHeight > height;
        if (clipped) {
            scissorManager.push(GuiMatrix.mat4(matrix), x, top, width, viewport);
            context.enableScissor((int)Math.floor(x), (int)Math.floor(top),
                    (int)Math.ceil(x + width), (int)Math.ceil(top + viewport));
            if (!inViewport(mouseX, mouseY, x, top, width, viewport)) mouseX = mouseY = INACTIVE_MOUSE;
        }
        try {
            float next = top + (float)smoothedScroll;
            for (AbstractSettingComponent component : components) {
                if (!component.getSetting().isVisible()) continue;
                component.x = x;
                component.y = next;
                component.width = width;
                component.globalAlpha = this.globalAlpha;
                component.render(context, mouseX, mouseY, delta);
                next += component.height;
            }
        } finally {
            if (clipped) {
                context.disableScissor();
                scissorManager.pop();
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (MathUtil.isHovered(mouseX, mouseY, x, y, width, HEADER) && button == 1) {
            closeChildGroupWindows(setting);
            WindowManager.INSTANCE.delete(this);
            return true;
        }

        draggable(MathUtil.isHovered(mouseX, mouseY, x, y, width, HEADER) && button == 0);
        if (!inViewport(mouseX, mouseY, x, y + HEADER, width, height - HEADER - FOOTER)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        for (AbstractSettingComponent component : components) {
            if (!component.getSetting().isVisible() || !component.isHover(mouseX, mouseY)) continue;
            closeChildGroupWindows(setting);
            if (component.mouseClicked(mouseX, mouseY, button)) return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void closeChildGroupWindows(GroupSetting parentSetting) {
        List<AbstractWindow> windowsCopy = new ArrayList<>(WindowManager.INSTANCE.getWindows());

        for (Setting childSetting : parentSetting.getSubSettings()) {
            if (childSetting instanceof GroupSetting groupSetting) {
                closeChildGroupWindows(groupSetting);

                for (AbstractWindow window : windowsCopy) {
                    if (window instanceof GroupWindow groupWindow) {
                        if (groupWindow.getSetting() == groupSetting) {
                            WindowManager.INSTANCE.delete(window);
                            break;
                        }
                    }
                }
            }
        }
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        components.forEach(abstractComponent -> abstractComponent.mouseReleased(mouseX, mouseY, button));
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        boolean scrolled = cachedComponentHeight > height && isHovered(mouseX, mouseY);
        if (scrolled) {
            scroll += amount * 20;
        }
        for (AbstractSettingComponent component : components) {
            if (component.getSetting().isVisible() && component.isHover(mouseX, mouseY) && isHovered(mouseX, mouseY)) {
                component.mouseScrolled(mouseX, mouseY, amount);
            }
        }
        return scrolled;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        components.forEach(abstractComponent -> abstractComponent.keyPressed(keyCode, scanCode, modifiers));
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        components.forEach(abstractComponent -> abstractComponent.charTyped(chr, modifiers));
        return super.charTyped(chr, modifiers);
    }

    private float calculateComponentHeight() {
        float offsetY = 0;
        for (AbstractSettingComponent component : components) {
            if (component.getSetting().isVisible()) offsetY += component.height;
        }
        return offsetY + HEADER + FOOTER;
    }

    public float getComponentHeight() {
        return cachedComponentHeight;
    }
}
