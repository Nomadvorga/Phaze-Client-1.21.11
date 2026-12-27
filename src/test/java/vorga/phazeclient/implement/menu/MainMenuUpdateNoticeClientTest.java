package vorga.phazeclient.implement.menu;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.implement.update.UpdateCandidate;
import vorga.phazeclient.implement.update.UpdateService;

import java.util.concurrent.atomic.AtomicInteger;

public final class MainMenuUpdateNoticeClientTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        var previous = context.computeOnClient(client -> client.currentScreen);
        int[] windowSize = context.computeOnClient(client -> new int[]{client.getWindow().getWidth(), client.getWindow().getHeight()});
        float guiScale = MenuUiSettings.getInstance().getGuiScale();
        AtomicInteger downloads = new AtomicInteger();
        boolean dismissedBeforeTest = (boolean) field(UpdateService.getInstance(), "noticeDismissed");
        setNoticeDismissed(false);
        MainMenuScreen menu = context.computeOnClient(client -> new MainMenuScreen(downloads::incrementAndGet,
                new UpdateCandidate("99.1", "1.21.11", "PhazeClient-test.jar", "https://example.invalid/PhazeClient-test.jar",
                        null, UpdateCandidate.Source.MODRINTH)));
        try {
            context.runOnClient(client -> {
                client.setScreen(menu);
                var settings = MenuUiSettings.getInstance();
                int original = settings.getGuiFpsLimit();
                try {
                    for (int fps : new int[]{20, 45, 260}) {
                        settings.setGuiFpsLimit(fps);
                        int actual = client.getInactivityFpsLimiter().update();
                        check(actual == fps, "Main menu FPS limit " + fps + ", got " + actual
                                + ", minimized=" + client.getWindow().isMinimized() + ", screen=" + client.currentScreen);
                    }
                } finally {
                    settings.setGuiFpsLimit(original);
                }
            });
            context.waitTicks(20);
            checkLayout(context, menu);
            context.takeScreenshot("update-notice-main-menu");
            context.runOnClient(client -> {
                check(notice(menu).isOpen(), "notice opens on the main menu");
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                check(client.currentScreen == menu && notice(menu).isOpen() && downloads.get() == 0,
                        "unfocused Enter cannot activate a covered main-menu button or download");
            });
            context.getInput().setCursorPos(2, 2);
            click(context);
            context.runOnClient(client -> check(notice(menu).isOpen(), "outside clicks stay inside the modal"));
            clickControl(context, menu, 3);
            context.runOnClient(client -> {
                check(!notice(menu).isOpen() && downloads.get() == 0 && client.currentScreen == menu,
                        "header close dismisses only the notice without downloading");
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                check(!notice(menu).isOpen(), "header close stays dismissed after returning to the same menu");
                MainMenuScreen freshMenu = new MainMenuScreen(downloads::incrementAndGet, notice(menu).candidate());
                client.setScreen(freshMenu);
                check(!notice(freshMenu).isOpen(), "header close also suppresses newly created menus");
                MainMenuScreen newerReleaseMenu = new MainMenuScreen(downloads::incrementAndGet,
                        new UpdateCandidate("99.2", "1.21.11", "test.jar", "https://example.invalid/test.jar",
                                null, UpdateCandidate.Source.MODRINTH));
                client.setScreen(newerReleaseMenu);
                check(!notice(newerReleaseMenu).isOpen(), "session dismissal also suppresses a newer available release");
                simulateRestart(menu);
                client.setScreen(menu);
                check(notice(menu).isOpen(), "the notice can return after a client restart");
            });
            context.waitTicks(20);
            clickControl(context, menu, 0);
            context.runOnClient(client -> check(notice(menu).isChecked(), "checkbox can be checked"));
            context.waitTicks(5);
            context.takeScreenshot("update-notice-checkbox");
            clickControl(context, menu, 0);
            context.runOnClient(client -> check(!notice(menu).isChecked(), "checkbox can be unchecked"));
            clickControl(context, menu, 2);
            context.runOnClient(client -> check(!notice(menu).isOpen(), "cancel dismisses the notice"));

            context.getInput().resizeWindow(1920, 1080);
            context.waitTicks(5);
            context.runOnClient(client -> {
                check(!notice(menu).isOpen(), "resizing does not reopen a dismissed notice");
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                check(!notice(menu).isOpen(), "Later stays dismissed when returning to the menu");
                MainMenuScreen freshMenu = new MainMenuScreen(downloads::incrementAndGet, notice(menu).candidate());
                client.setScreen(freshMenu);
                check(!notice(freshMenu).isOpen(), "Later stays dismissed in a new menu instance");
                simulateRestart(menu);
                client.setScreen(menu);
                check(notice(menu).isOpen() && !notice(menu).isChecked(),
                        "a simulated restart permits the notice and resets the checkbox");
            });
            context.waitTicks(20);
            checkLayout(context, menu);
            context.getInput().setCursorPos(2, 2);
            context.waitTicks(5);
            context.takeScreenshot("update-notice-1080p");
            clickControl(context, menu, 1);
            context.runOnClient(client -> check(downloads.get() == 1 && !notice(menu).isOpen(),
                    "download runs once and dismisses the modal"));

            int downloadsBeforeKeyboard = downloads.get();
            context.runOnClient(client -> {
                check(!new MainMenuUpdateNotice(downloads::incrementAndGet, notice(menu).candidate()).isOpen(),
                        "Download also stays dismissed for this session");
                simulateRestart(menu);
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, 0));
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                check(!notice(menu).isOpen() && downloads.get() == downloadsBeforeKeyboard,
                        "keyboard can activate the header close without downloading");
                simulateRestart(menu);
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, 0));
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, 0));
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_SPACE, 0, 0));
                check(notice(menu).isChecked(), "keyboard can toggle the checkbox");
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_SPACE, 0, 0));
                check(!notice(menu).isChecked(), "keyboard can toggle the checkbox off");
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, GLFW.GLFW_MOD_SHIFT));
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                check(!notice(menu).isOpen() && downloads.get() == downloadsBeforeKeyboard,
                        "Shift+Tab returns to header close without downloading");
                simulateRestart(menu);
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                for (int tab = 0; tab < 3; tab++) menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, 0));
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                check(!notice(menu).isOpen() && downloads.get() == downloadsBeforeKeyboard,
                        "Tab reaches Later before Download in visual order");
                simulateRestart(menu);
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                for (int tab = 0; tab < 4; tab++) menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, 0));
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                check(!notice(menu).isOpen() && downloads.get() == downloadsBeforeKeyboard + 1,
                        "keyboard reaches Download after Later and downloads once");
            });
            context.getInput().resizeWindow(640, 360);
            context.runOnClient(client -> {
                MenuUiSettings.getInstance().setGuiScale(MenuUiSettings.MAX_GUI_SCALE);
                simulateRestart(menu);
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
            });
            context.waitTicks(20);
            context.takeScreenshot("update-notice-small-window");
            clickControl(context, menu, 2);
            context.runOnClient(client -> check(!notice(menu).isOpen(), "scaled small-window hit boxes match the visible controls"));
            context.runOnClient(client -> {
                simulateRestart(menu);
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ESCAPE, 0, 0));
                check(!notice(menu).isOpen() && client.currentScreen == menu, "Escape dismisses only the notice");
                client.setScreen(new Screen(Text.empty()) {});
                client.setScreen(menu);
                check(!notice(menu).isOpen(), "Escape also suppresses the notice until restart");
                var selector = (ButtonWidget) field(menu, "themeSelectorButton");
                var vanilla = (ButtonWidget) field(menu, "vanillaMainMenuButton");
                var themes = (MainMenuThemes) field(menu, "themes");
                check(selector.getX() >= 0 && selector.getX() + selector.getWidth() < vanilla.getX()
                                && vanilla.getX() + vanilla.getWidth() <= (int) field(menu, "overlayViewportWidth")
                                && selector.getY() == vanilla.getY() && selector.getY() >= 0,
                        "top buttons are aligned and in bounds before the first render");
                var enter = new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0);
                selector.onPress(enter);
                check(themes.isOpen(), "the theme selector opens");
                themes.click(-1, -1, 0);
                check(themes.isOpen(), "a click before the first selector frame is ignored");
                client.gameRenderer.render(net.minecraft.client.render.RenderTickCounter.ZERO, true);
                var layout = (ThemeLayout.ThemeSelectorLayout) field(themes, "selectorFrame");
                themes.click(layout.settingsCenterX, layout.actionCenterY, 0);
                check(!themes.isSearchFocused(), "clicking the painted gear opens theme settings");
                themes.click(-1, -1, 0);
                check(!themes.isSearchFocused(), "a click before the first settings frame is ignored");
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ESCAPE, 0, 0));
                check(themes.isOpen() && themes.isSearchFocused(), "Escape returns to theme search");
                menu.setFocused(selector);
                check(menu.keyPressed(enter) && menu.keyReleased(enter) && themes.isOpen(),
                        "Enter cannot activate the covered theme button");
                check(menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_TAB, 0, 0)) && menu.getFocused() == selector,
                        "Tab cannot move focus to another hidden button");
                menu.keyPressed(new KeyInput(GLFW.GLFW_KEY_ESCAPE, 0, 0));
                check(!themes.isOpen() && client.currentScreen == menu,
                        "Escape closes the theme selector without leaving the main menu");
                selector.onPress(enter);
                client.setScreen(new Screen(Text.empty()) {});
                check(!themes.isOpen() && !themes.isSearchFocused(),
                        "removing the screen releases the theme selector and search focus");
            });
        } finally {
            context.getInput().releaseMouse(0);
            context.getInput().resizeWindow(windowSize[0], windowSize[1]);
            context.runOnClient(client -> {
                MenuUiSettings.getInstance().setGuiScale(guiScale);
                setNoticeDismissed(dismissedBeforeTest);
                client.setScreen(previous);
            });
        }
        System.out.println("Main-menu update notice client checks passed: layout, modal input, checkbox, close/later/download, keyboard, session dismissal across menu instances and simulated restart");
    }

    private static void clickControl(ClientGameTestContext context, MainMenuScreen menu, int index) {
        clickControl(context, menu, 0, index);
    }

    private static void clickControl(ClientGameTestContext context, MainMenuScreen menu, int variant, int index) {
        double[] point = context.computeOnClient(client -> {
            var l = notice(menu).currentLayout();
            var b = l.control(index);
            double scale = (float) field(menu, "overlayRenderScale") * client.getWindow().getScaleFactor();
            return new double[]{(b.x() + b.w() / 2) * scale, (b.y() + b.h() / 2) * scale};
        });
        context.getInput().setCursorPos(point[0], point[1]);
        context.waitTicks(1);
        context.runOnClient(client -> {
            client.gameRenderer.render(net.minecraft.client.render.RenderTickCounter.ZERO, true);
            check(CursorManager.requestedShape() == CursorManager.SHAPE_HAND, "notice control requests a hand cursor");
        });
        click(context);
    }

    private static void checkLayout(ClientGameTestContext context, MainMenuScreen menu) {
        context.runOnClient(client -> {
            MainMenuUpdateNotice notice = notice(menu);
            double scale = (float) field(menu, "overlayRenderScale") * client.getWindow().getScaleFactor();
            double width = client.getWindow().getWidth() / scale;
            double height = client.getWindow().getHeight() / scale;
            var l = notice.currentLayout();
            check(l.x() >= 0 && l.y() >= 0 && l.x() + l.w() <= width + 1 && l.y() + l.h() <= height + 1,
                    "panel stays inside the viewport");
            for (int control = 0; control < 4; control++) {
                var b = l.control(control);
                check(b.x() >= l.x() && b.y() >= l.y()
                                && b.x() + b.w() <= l.x() + l.w() + 0.01F
                                && b.y() + b.h() <= l.y() + l.h() + 0.01F,
                        "controls stay inside their panel");
            }
        });
    }

    private static void click(ClientGameTestContext context) {
        context.getInput().holdMouse(0);
        context.getInput().releaseMouse(0);
    }

    private static MainMenuUpdateNotice notice(MainMenuScreen menu) {
        return (MainMenuUpdateNotice) field(menu, "updateNotice");
    }

    private static void setNoticeDismissed(boolean dismissed) {
        try {
            var field = UpdateService.class.getDeclaredField("noticeDismissed");
            field.setAccessible(true);
            field.setBoolean(UpdateService.getInstance(), dismissed);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void simulateRestart(MainMenuScreen menu) {
        setNoticeDismissed(false);
        notice(menu).reset();
    }

    private static Object field(Object object, String name) {
        try {
            var field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
