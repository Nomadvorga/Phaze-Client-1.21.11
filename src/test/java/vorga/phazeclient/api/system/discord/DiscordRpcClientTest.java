package vorga.phazeclient.api.system.discord;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.world.Difficulty;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.system.discord.utils.DiscordRichPresence;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.integration.DiscordRpc;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.settings.TextComponent;
import vorga.phazeclient.implement.menu.components.implement.settings.select.SelectComponent;

import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;

public final class DiscordRpcClientTest implements FabricClientGameTest {
    private static int checks;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        DiscordRpc rpc = context.computeOnClient(client -> DiscordRpc.getInstance());
        DiscordManager manager = context.computeOnClient(client -> Main.getInstance().getDiscordManager());
        Map<Setting, Object> previous = context.computeOnClient(client -> save(rpc));
        boolean wasEnabled = context.computeOnClient(client -> rpc.isState());
        manager.stopRPC();
        try {
            context.runOnClient(client -> {
                rpc.setStateSilent(true);
                check(rpc.settings().getFirst() == rpc.generalSection,
                        "Context and template fields belong to the native General section");
                rpc.menuDetails.setText("Menu · {activity}");
                rpc.menuState.setText("{health|no-health} · {world_name|private}");
                rpc.singleplayerDetails.setText("Single · {activity}");
                rpc.singleplayerState.setText("{world_name|private} · {x|hidden}");
                rpc.showWorldName.setValue(false);
                rpc.showCoordinates.setValue(false);
                client.setScreen(new TitleScreen());
                DiscordRichPresence menu = presence(manager);
                check(menu.details.startsWith("Menu · "), "Menus select their own Details template");
                check(menu.state.equals("no-health · private"), "Menu values are empty and private variables use fallbacks");
                checkIdentity(menu);
                check(rpc.settings().stream().noneMatch(setting -> setting.getRawName().equals("Hide In Menus")),
                        "Hide In Menus is no longer a setting");
                check(presence(manager) != null, "Enabled RPC retains its menu templates");
            });
            editor(context, rpc);
            try (var world = context.worldBuilder().adjustSettings(creator -> {
                creator.setWorldName("Phaze RPC Private World");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setDifficulty(Difficulty.PEACEFUL);
            }).create()) {
                context.waitFor(client -> client.player != null && client.world != null);
                context.runOnClient(client -> {
                    DiscordRichPresence hidden = presence(manager);
                    check(hidden.details.startsWith("Single · "), "Singleplayer selects its own Details template");
                    check(hidden.state.equals("private · hidden"), "World name and coordinates remain hidden by default");
                    rpc.showWorldName.setValue(true);
                    rpc.showCoordinates.setValue(true);
                    DiscordRichPresence visible = presence(manager);
                    check(visible.state.contains("Phaze RPC Private World"), "World names appear after explicit permission");
                    check(!visible.state.contains("hidden"), "Coordinates appear after explicit permission");
                    rpc.showWorldName.setValue(false);
                    rpc.showCoordinates.setValue(false);
                    DiscordRichPresence hiddenAgain = presence(manager);
                    check(hiddenAgain.state.equals("private · hidden"),
                            "Disabling privacy fields removes previously visible world data immediately");
                    check(manager.getPreviewState().equals("private · hidden"),
                            "Cached rendered lines respect changed privacy switches");
                    checkIdentity(visible);
                    rpc.elapsedMode.setSelected("Off");
                    check(presence(manager).startTimestamp == 0L, "Off retains the absence of Discord timestamps");
                    rpc.elapsedMode.setSelected("World");
                    check(presence(manager).startTimestamp > 0L, "World elapsed-time mode is retained");
                    rpc.setStateSilent(false);
                    check(presence(manager) == null, "Disabling the module still clears the activity");
                });
            }
        } finally {
            context.runOnClient(client -> {
                restore(previous);
                rpc.setStateSilent(wasEnabled);
                MenuScreen.INSTANCE.closeModuleDetail();
                client.setScreen(new TitleScreen());
            });
        }
        System.out.println("Discord RPC client checks passed: " + checks);
    }

    private static void editor(ClientGameTestContext context, DiscordRpc rpc) {
        context.runOnClient(client -> {
            rpc.templateContext.setSelected("Server");
            rpc.detailsTemplate.setText("");
            rpc.stateTemplate.setText("");
            MenuScreen.INSTANCE.openGui();
            MenuScreen.INSTANCE.openModuleDetail(rpc);
        });
        context.waitTicks(8);
        context.runOnClient(client -> {
            assertNativeRows(rpc.detailsTemplate, rpc.stateTemplate);
            check(!rpc.templateContext.isSaveToConfig(), "The editing context is UI-only");
            String previousLocale = Lang.getActive();
            boolean previousServer = rpc.showServerName.isValue();
            try {
                for (String locale : new String[]{Lang.EN, Lang.RU}) {
                    Lang.setActive(locale);
                    for (int mask = 0; mask < 8; mask++) {
                        boolean server = (mask & 1) != 0, world = (mask & 2) != 0, position = (mask & 4) != 0;
                        rpc.showServerName.setValue(server);
                        rpc.showWorldName.setValue(world);
                        rpc.showCoordinates.setValue(position);
                        for (TextSetting field : new TextSetting[]{rpc.detailsTemplate, rpc.stateTemplate,
                                rpc.singleplayerDetails, rpc.singleplayerState, rpc.menuDetails, rpc.menuState}) {
                            String description = field.getDescription();
                            for (String token : DiscordPresenceRenderer.TOKENS) {
                                boolean allowed = switch (token) {
                                    case "{server}", "{server_name}" -> server;
                                    case "{world_name}" -> world;
                                    case "{x}", "{y}", "{z}" -> position;
                                    default -> true;
                                };
                                check(description.contains(token) == allowed, locale + " tooltip privacy " + mask + " / " + token);
                                check(field.getTabCompletions().contains(token) == allowed, locale + " Tab privacy " + mask + " / " + token);
                            }
                            String completion = Lang.RU.equals(locale) ? "Tab внутри {}" : "Tab inside {}";
                            check(description.contains(completion), locale + " field tooltip explains completion");
                        }
                    }
                }
            } finally {
                rpc.showServerName.setValue(previousServer);
                rpc.showWorldName.setValue(false);
                rpc.showCoordinates.setValue(false);
                Lang.setActive(previousLocale);
            }
            focus(rpc.detailsTemplate);
            type("{pi}");
            MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_TAB, 0, 0);
            check(rpc.detailsTemplate.getText().equals("{ping}"), "Native Details completes a typed prefix with Tab");
            check(rpc.stateTemplate.getText().isEmpty(), "Completion affects only the focused field");
            check(MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0), "Escape releases text focus");
            check(MenuScreen.INSTANCE.getModuleDetailComponent().isOpen(), "Escape from a field keeps the module panel open");
            focus(rpc.stateTemplate);
            type("{mc_}");
            MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_TAB, 0, 0);
            check(rpc.stateTemplate.getText().equals("{mc_version}"), "State has the same completion support");
            nextContext(rpc);
            check(rpc.templateContext.isSelected("Singleplayer"), "The ordinary selector advances to Singleplayer");
        });
        context.waitTicks(4);
        context.runOnClient(client -> {
            assertNativeRows(rpc.singleplayerDetails, rpc.singleplayerState);
            check(rpc.singleplayerDetails.getName().equals(rpc.detailsTemplate.getName()), "Each context displays the short Details label");
            nextContext(rpc);
            check(rpc.templateContext.isSelected("Menu"), "The ordinary selector advances to Menu");
        });
        context.waitTicks(4);
        context.runOnClient(client -> {
            assertNativeRows(rpc.menuDetails, rpc.menuState);
            nextContext(rpc);
            check(rpc.templateContext.isSelected("Server"), "The context selector wraps back to Server");
            check(rpc.detailsTemplate.getText().equals("{ping}") && rpc.stateTemplate.getText().equals("{mc_version}"),
                    "Switching contexts keeps both edited server templates");
            rpc.detailsTemplate.setText("");
        });
        context.waitTicks(4);
        boolean showServer = context.computeOnClient(client -> rpc.showServerName.isValue());
        for (boolean optIn : new boolean[]{false, true}) {
            context.runOnClient(client -> {
                rpc.showServerName.setValue(optIn);
                rpc.showWorldName.setValue(optIn);
                rpc.showCoordinates.setValue(optIn);
                rpc.detailsTemplate.setText("");
            });
            context.waitTicks(4);
            context.runOnClient(client -> {
                var allowed = optIn ? DiscordPresenceRenderer.TOKENS :
                        new DiscordPresenceRenderer.Privacy(false, false, false).availableTokens();
                focus(rpc.detailsTemplate);
                type("{}");
                for (String token : allowed) {
                    MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_TAB, 0, 0);
                    check(rpc.detailsTemplate.getText().equals(token), "Tab cycles through " + token + " in the native field");
                }
                MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_LEFT_SHIFT, 0, GLFW.GLFW_MOD_SHIFT);
                for (int i = allowed.size() - 2; i >= 0; i--) {
                    MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_TAB, 0, GLFW.GLFW_MOD_SHIFT);
                    check(rpc.detailsTemplate.getText().equals(allowed.get(i)), "Shift+Tab cycles backwards");
                }
                MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_RIGHT_SHIFT, 0, GLFW.GLFW_MOD_SHIFT);
                MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_TAB, 0, GLFW.GLFW_MOD_SHIFT);
                check(rpc.detailsTemplate.getText().equals(allowed.getLast()),
                        "Pressing Right Shift preserves completion and reverse wraparound");
                MenuScreen.INSTANCE.getModuleDetailComponent().keyPressed(GLFW.GLFW_KEY_TAB, 0, 0);
                check(rpc.detailsTemplate.getText().equals(allowed.getFirst()),
                        "Releasing Shift resumes forward completion");
                check(rpc.showWorldName.isValue() == optIn && rpc.showCoordinates.isValue() == optIn
                        && rpc.showServerName.isValue() == optIn, "Completion preserves the privacy selection");
                field(rpc.detailsTemplate).clearFocus();
            });
        }
        context.runOnClient(client -> {
            rpc.showServerName.setValue(showServer);
            rpc.showWorldName.setValue(false);
            rpc.showCoordinates.setValue(false);
            rpc.detailsTemplate.setText("ordinary text");
        });
        context.waitTicks(4);
        context.runOnClient(client -> {
            focus(rpc.detailsTemplate);
            check(!field(rpc.detailsTemplate).keyPressed(GLFW.GLFW_KEY_TAB, 0, 0), "Tab outside braces follows ordinary text-field handling");
            check(rpc.detailsTemplate.getText().equals("ordinary text"), "Tab outside braces leaves text unchanged");
            field(rpc.detailsTemplate).clearFocus();
            rpc.detailsTemplate.setText("{server_name|Multiplayer} · {gamemode}");
            rpc.stateTemplate.setText("{player} · {ping|—} ms · {fps} FPS");
        });
        context.waitTicks(12);
        System.out.println("Discord RPC settings screenshot: " + context.takeScreenshot("discord-rpc-native-fields"));
    }

    private static TextComponent field(TextSetting setting) {
        return MenuScreen.INSTANCE.getModuleDetailComponent().getSettingComponents().stream()
                .filter(component -> component.getSetting() == setting).map(TextComponent.class::cast).findFirst().orElseThrow();
    }

    private static void assertNativeRows(TextSetting details, TextSetting state) {
        var visible = MenuScreen.INSTANCE.getModuleDetailComponent().getSettingComponents().stream()
                .filter(component -> component.getSetting().isVisible() && component instanceof TextComponent).toList();
        check(visible.size() == 2, "Only the active context's two text rows are visible");
        check(visible.get(0) == field(details) && visible.get(1) == field(state), "Native rows edit the selected context");
        check(field(details).getClass() == TextComponent.class && field(state).getClass() == TextComponent.class,
                "Details and State use the original standard TextComponent");
    }

    private static void nextContext(DiscordRpc rpc) {
        var selector = MenuScreen.INSTANCE.getModuleDetailComponent().getSettingComponents().stream()
                .filter(component -> component.getSetting() == rpc.templateContext).findFirst().orElseThrow();
        check(selector instanceof SelectComponent, "Contexts use the original standard selector");
        click(selector.x + selector.width - 15, selector.y + selector.height / 2);
    }

    private static void focus(TextSetting setting) {
        TextComponent field = field(setting);
        click(field.x + field.width - 12, field.y + field.height / 2);
        check(field.isTyping(), "Clicking the ordinary input focuses it");
    }

    private static void type(String value) {
        for (char character : value.toCharArray()) {
            check(MenuScreen.INSTANCE.getModuleDetailComponent().charTyped(character, 0), "The native field accepts typed characters");
        }
    }

    private static void click(double x, double y) {
        check(MenuScreen.INSTANCE.getModuleDetailComponent().mouseClicked(x, y, 0),
                "The module panel routes a click to its standard setting");
        MenuScreen.INSTANCE.getModuleDetailComponent().mouseReleased(x, y, 0);
    }

    private static DiscordRichPresence presence(DiscordManager manager) {
        try {
            Method method = DiscordManager.class.getDeclaredMethod("createPresence");
            method.setAccessible(true);
            return (DiscordRichPresence) method.invoke(manager);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not build a client-thread activity snapshot", error);
        }
    }

    private static void checkIdentity(DiscordRichPresence presence) {
        check(presence.largeImageKey.equals("https://i.imgur.com/wJLeuBG.gif"), "Phaze's fixed icon is retained");
        check(presence.largeImageText.equals("Phaze Client"), "Phaze's fixed image tooltip is retained");
    }

    private static Map<Setting, Object> save(DiscordRpc rpc) {
        Map<Setting, Object> result = new IdentityHashMap<>();
        for (Setting setting : rpc.settings()) {
            if (setting instanceof TextSetting text) result.put(setting, text.getText());
            else if (setting instanceof BooleanSetting flag) result.put(setting, flag.isValue());
            else if (setting instanceof SelectSetting select) result.put(setting, select.getSelected());
        }
        return result;
    }

    private static void restore(Map<Setting, Object> values) {
        values.forEach((setting, value) -> {
            if (setting instanceof TextSetting text) text.setText((String) value);
            else if (setting instanceof BooleanSetting flag) flag.setValue((Boolean) value);
            else if (setting instanceof SelectSetting select) select.setSelected((String) value);
        });
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
