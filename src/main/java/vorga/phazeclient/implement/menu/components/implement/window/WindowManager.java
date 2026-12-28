package vorga.phazeclient.implement.menu.components.implement.window;

import lombok.Getter;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.implement.menu.components.AbstractComponent;
import vorga.phazeclient.implement.menu.components.implement.other.ModuleDescriptionComponent;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.AbstractSettingComponent;
import vorga.phazeclient.implement.menu.components.implement.window.implement.settings.color.ColorWindow;
import vorga.phazeclient.implement.menu.components.implement.window.implement.settings.group.GroupWindow;

import java.util.ArrayList;
import java.util.List;

@Getter
public class WindowManager extends AbstractComponent {
    public static final WindowManager INSTANCE = new WindowManager();
    private final List<AbstractWindow> windows = new ArrayList<>();
    private AbstractWindow interactiveWindow;

    public void add(AbstractWindow window) {
        windows.add(window);
    }

    public void delete(AbstractWindow window) {
        window.startCloseAnimation();
    }

    public GroupWindow findGroup(GroupSetting setting) {
        for (AbstractWindow window : windows) {
            if (window instanceof GroupWindow group && group.getSetting() == setting) return group;
        }
        return null;
    }

    public void closeChildGroups(GroupSetting parent) {
        for (var child : parent.getSubSettings()) {
            if (child instanceof GroupSetting group) {
                closeChildGroups(group);
                GroupWindow window = findGroup(group);
                if (window != null) delete(window);
            }
        }
    }

    public void closeAll() {
        for (AbstractWindow window : windows) {
            window.startCloseAnimation();
        }
    }

    public void clear() {
        setInteractiveWindow(null);
        windows.clear();
    }

    private void setInteractiveWindow(AbstractWindow window) {
        if (interactiveWindow == window) return;
        if (interactiveWindow != null) interactiveWindow.mouseReleased(INACTIVE_MOUSE, INACTIVE_MOUSE, 0);
        interactiveWindow = window;
    }

    public boolean hasVisibleWindows() {
        return topVisibleWindow() != null;
    }

    private AbstractWindow topVisibleWindow() {
        for (int i = windows.size() - 1; i >= 0; i--) {
            AbstractWindow window = windows.get(i);
            if (!window.isCloseAnimationFinished()) return window;
        }
        return null;
    }

    private AbstractWindow windowAt(double x, double y) {
        for (int i = windows.size() - 1; i >= 0; i--) {
            AbstractWindow window = windows.get(i);
            if (!window.isCloseAnimationFinished() && window.isHovered(x, y)) return window;
        }
        return null;
    }

    public boolean isMouseOverAnyWindow(double mouseX, double mouseY) {
        return windowAt(mouseX, mouseY) != null;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        List<AbstractWindow> toRemove = new ArrayList<>();
        AbstractWindow topWindow = topVisibleWindow();
        AbstractWindow activeWindow = topWindow != null && !topWindow.isClosing() && mouseX != INACTIVE_MOUSE
                ? topWindow : null;
        setInteractiveWindow(activeWindow);

        if (!windows.isEmpty()) {
            vorga.phazeclient.api.system.shape.implement.Blur.INSTANCE.captureMenuOverlayFrame();
        }

        windows.forEach(window -> {
            boolean interactive = window == activeWindow;
            window.render(context, interactive ? mouseX : INACTIVE_MOUSE, interactive ? mouseY : INACTIVE_MOUSE, delta);

            if (window.isCloseAnimationFinished()) {
                toRemove.add(window);
            }
        });
        windows.removeAll(toRemove);

        renderWindowHoverDescriptions(context, mouseX, mouseY, delta);
    }

    private void renderWindowHoverDescriptions(DrawContext context, int mouseX, int mouseY, float delta) {
        MenuScreen menuScreen = MenuScreen.INSTANCE;
        ModuleDescriptionComponent descriptionComponent = menuScreen.getModuleDescriptionComponent();

        if (descriptionComponent == null) return;
        AbstractWindow window = topVisibleWindow();
        if (window != null && !window.isClosing() && window.isHovered(mouseX, mouseY)) {
            handleWindowHoverDescriptions(window, descriptionComponent, mouseX, mouseY, context, delta);
        } else {
            descriptionComponent.hide();
        }
    }

    private void handleWindowHoverDescriptions(AbstractWindow window, ModuleDescriptionComponent descriptionComponent,
                                            int mouseX, int mouseY, DrawContext context, float delta) {
        if (window instanceof GroupWindow groupWindow) {
            for (AbstractSettingComponent settingComponent : groupWindow.getComponents()) {
                if (settingComponent.isHover(mouseX, mouseY)) {
                    descriptionComponent.setHoveredSetting(settingComponent.getSetting());
                    descriptionComponent.render(context, mouseX, mouseY, delta);
                    return;
                }
            }
        }

        if (window instanceof ColorWindow colorWindow) {
            for (AbstractComponent component : colorWindow.getComponents()) {
                if (component.isHover(mouseX, mouseY)) {
                    String componentDescription = getColorComponentDescription(component);
                    if (componentDescription != null && !componentDescription.isEmpty()) {
                        descriptionComponent.setHoveredSettingDescription(componentDescription);
                        descriptionComponent.render(context, mouseX, mouseY, delta);
                        return;
                    }
                }
            }
        }

        descriptionComponent.hide();
    }

    private String getColorComponentDescription(AbstractComponent component) {
        String className = component.getClass().getSimpleName();
        switch (className) {
            case "HueComponent":
                return "setting.color.hue.name";
            case "SaturationComponent":
                return "setting.color.saturation.name";
            case "AlphaComponent":
                return "setting.color.alpha.name";
            case "ColorEditorComponent":
                return "setting.color.editor.name";
            case "ColorPresetComponent":
                return "setting.color.preset.name";
            default:
                return null;
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        AbstractWindow window = windowAt(mouseX, mouseY);
        if (window == null) {
            closeAll();
            return false;
        }
        if (!window.isClosing()) {
            if (windows.getLast() != window) {
                windows.remove(window);
                windows.add(window);
            }
            window.mouseClicked(mouseX, mouseY, button);
        }
        return true;
    }

    @Override
    public boolean isHover(double mouseX, double mouseY) {
        return isMouseOverAnyWindow(mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        AbstractWindow window = windowAt(mouseX, mouseY);
        if (window == null) return false;
        if (!window.isClosing()) window.mouseScrolled(mouseX, mouseY, amount);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        AbstractWindow window = topVisibleWindow();
        if (window == null || window.isClosing()) return false;
        window.mouseDragged(mouseX, mouseY, button, dx, dy);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        AbstractWindow window = topVisibleWindow();
        if (window == null || window.isClosing()) return false;
        window.mouseReleased(mouseX, mouseY, button);
        return true;
    }

    // During a fade the popup still shields lower windows from keyboard input.
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        AbstractWindow window = topVisibleWindow();
        if (window == null) return false;
        if (!window.isClosing()) window.keyPressed(keyCode, scanCode, modifiers);
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        AbstractWindow window = topVisibleWindow();
        if (window == null) return false;
        if (!window.isClosing()) window.keyReleased(keyCode, scanCode, modifiers);
        return true;
    }

    @Override
    public boolean charTyped(int chr, int modifiers) {
        AbstractWindow window = topVisibleWindow();
        if (window == null) return false;
        if (!window.isClosing()) window.charTyped(chr, modifiers);
        return true;
    }
}
