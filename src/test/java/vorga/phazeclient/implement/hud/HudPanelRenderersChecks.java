package vorga.phazeclient.implement.hud;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.features.modules.hud.*;

import java.util.ArrayList;
import java.util.List;

import static vorga.phazeclient.implement.hud.CustomHudRenderer.*;

public final class HudPanelRenderersChecks {
    private static final HudFrame WORLD = new HudFrame(false, 0, 0, false, .05f, 1, 1280, 720, 720, 1);
    private static final HudFrame CHAT = new HudFrame(true, 0, 0, false, .05f, 1, 1280, 720, 720, 2);

    private static final class Content extends RectHudModule implements HudContent {
        int measurements;
        Content() { super("test_content", "Content"); }
        @Override public boolean isEnabled() { return true; }
        @Override public Bounds measure(MinecraftClient client, boolean editing) { measurements++; return null; }
        @Override public void paint(DrawContext context, MinecraftClient client, boolean editing) { throw new AssertionError(); }
    }

    public static void main(String[] args) {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        order();
        dispatch();
        System.out.println("HUD panel renderer checks passed");
    }

    private static void order() {
        var a = new Content();
        var b = new Content();
        List<RectHudModule> expected = List.of(
                FpsHud.getInstance(), CpsHud.getInstance(), ReachHud.getInstance(), ArmorHud.getInstance(),
                InventoryHud.getInstance(), SprintHud.getInstance(), CoordinatesHud.getInstance(), PingHud.getInstance(),
                PotionHud.getInstance(), DayCounterHud.getInstance(), TimeHud.getInstance(), SessionTimeHud.getInstance(),
                MemoryHud.getInstance(), TpsHud.getInstance(), ComboCounterHud.getInstance(), ServerAddressHud.getInstance(),
                TrapTimer.getInstance(), MovementSpeedHud.getInstance(), WailaHud.getInstance(), HealthIndicator.getInstance(),
                PackDisplayHud.getInstance(), Consumable.getInstance(), ScoreboardHud.getInstance(), BossBarHud.getInstance(),
                PaperDoll.getInstance(), a, b, KeystrokesHud.getInstance());
        var modules = new ArrayList<Module>(expected.reversed());
        modules.remove(a);
        modules.addFirst(a);
        modules.add(a);
        modules.add(FpsHud.getInstance());
        modules.add(NametagHud.getInstance()); // world labels have no rectangular HUD draw
        var registry = new HudRegistry();
        registry.initialize(modules);
        var order = registry.drawOrder();
        check(order.stream().map(state -> state.owner).toList().equals(expected),
                "fixed order, content in registration order, keys last, no duplicates");
        check(order.getLast().blurSlot == 1 && registry.state(a).blurSlot == 0, "blur slots retain registration order");
        check(order.stream().allMatch(state -> state.renderer != null && state.editorOnly == (state.owner instanceof BossBarHud)),
                "only the boss bar is an editor preview");
        check(registry.inputOrder().isEmpty(), "binding must not pre-register input");
        try {
            registry.bind(FpsHud.class, (context, client, panel, frame) -> {});
            throw new AssertionError("duplicate renderer accepted");
        } catch (IllegalStateException expectedFailure) {
            check(order.size() == expected.size(), "duplicate rejected before modifying the draw order");
        }
        registry.initialize(List.of(b));
        check(order == registry.drawOrder() && order.equals(List.of(registry.state(b))), "reload replaces bindings in place");
        registry.state(a);
        check(order.size() == 1 && !registry.registered(a), "lazy state lookup does not revive a removed panel");
    }

    private static void dispatch() {
        var boss = BossBarHud.getInstance();
        var keys = KeystrokesHud.getInstance();
        var fps = FpsHud.getInstance();
        var content = new Content();
        boolean wasBoss = boss.isEnabled(), wasKeys = keys.isEnabled(), wasFps = fps.isEnabled();
        try {
            initializePanels(List.of(keys, content, boss, fps, content));
            var calls = new ArrayList<RectHudModule>();
            for (var panel : List.of(boss, keys, fps)) {
                panel.setStateSilent(true);
                stateFor(panel).renderer = (context, client, frame) -> {
                    calls.add(panel);
                    layout(panel, frame, 20, 10);
                };
            }
            HudState state = stateFor(content);
            HudState.Draw bound = state.renderer;
            renderHudInternal(null, null, WORLD);
            check(calls.equals(List.of(fps, keys)) && content.measurements == 1, "world skips preview and measures each content once");
            check(stateFor(boss).inputRegistered && !stateFor(boss).valid, "vanilla owns live bars, input slot reserved");
            calls.clear();
            renderHudInternal(null, null, CHAT);
            check(calls.equals(List.of(fps, boss, keys)) && content.measurements == 2, "editor inserts preview in place");
            check(state.renderer == bound, "same callback across frames");

            var selected = stateFor(fps);
            LAYERS.selectIsolatedHud(selected);
            CLICKS.update(true, true, true, false, 42);
            setTypingInChat(true);
            float width = fps.getHudLayoutWidth();
            releaseWorld();
            releaseWorld();
            check(!selected.valid && LAYERS.selected() == null && LAYERS.transform() == null,
                    "disconnect drops selection and stale hit areas without a final frame");
            check(CLICKS.left(false) == 0 && CLICKS.right() == 0, "disconnect clears click history");
            check(registered(fps) && stateFor(fps) == selected && fps.getHudLayoutWidth() == width,
                    "disconnect keeps panel registration and profile extents");
            calls.clear();
            renderHudInternal(null, null, WORLD);
            check(calls.equals(List.of(fps, keys)) && selected.valid, "same bindings are usable in the next world");
        } finally {
            initializePanels(List.of());
            boss.setStateSilent(wasBoss);
            keys.setStateSilent(wasKeys);
            fps.setStateSilent(wasFps);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
