package vorga.phazeclient.fps;

import java.util.ArrayList;
import java.util.List;

record Scene(boolean chat, float scale, Effect effect, HudSelection selection, HudSelection.Widget only, boolean breakdown) {
    Scene(boolean chat, float scale, Effect effect) {
        this(chat, scale, effect, HudSelection.ALL, null, false);
    }
    enum Effect {
        OFF("HUD выключены", 0, 0), CONTENT("Без фона", 0, 0), PANEL("Фон", 0, 0),
        BLUR("Фон + блюр", 12, 0), ROUND("Фон + углы", 0, 5), BOTH("Фон + блюр + углы", 12, 5);
        final String name;
        final int radius, rounding;
        Effect(String name, int radius, int rounding) {
            this.name = name;
            this.radius = radius;
            this.rounding = rounding;
        }
    }

    boolean off() { return effect == Effect.OFF; }
    String mode() { return (chat ? "Чат" : "Мир") + (breakdown ? " · стоимость отдельных HUD" : ""); }
    String label() {
        if (only != null) return only.label() + " · без фона";
        return switch (selection) {
            case SIMPLE -> "Простые · " + effect.name;
            case COMPLEX -> "Сложные · " + effect.name;
            case ALL -> effect.name;
        };
    }
    String size() { return off() ? "—" : scale == .5F ? "0.5×" : (int) scale + "×"; }

    HudWorkload workload() {
        boolean panel = !off() && effect != Effect.CONTENT;
        return new HudWorkload(off(), chat, scale, panel, effect.radius, effect.rounding, panel, selection,
                only == null ? null : only.id());
    }

    static List<Scene> matrix() {
        var scenes = new ArrayList<Scene>();
        for (boolean chat : new boolean[]{false, true}) {
            scenes.add(new Scene(chat, 1, Effect.OFF));
            for (float scale : new float[]{.5f, 1, 3}) {
                for (Effect effect : Effect.values()) if (effect != Effect.OFF) scenes.add(new Scene(chat, scale, effect));
                scenes.add(new Scene(chat, 1, Effect.OFF));
            }
        }
        for (String name : HudSelection.breakdown()) {
            boolean single = name.startsWith("widget-");
            var widget = single ? HudSelection.SPECIALIZED.stream().filter(w -> name.equals("widget-" + w.id())).findFirst().orElseThrow() : null;
            var selection = name.contains("simple-") ? HudSelection.SIMPLE : name.contains("complex-") ? HudSelection.COMPLEX : HudSelection.ALL;
            var effect = name.endsWith("off") ? Effect.OFF : name.endsWith("both") ? Effect.BOTH : Effect.CONTENT;
            scenes.add(new Scene(single || name.startsWith("chat-"), 1, effect, selection, widget, true));
        }
        return List.copyOf(scenes);
    }
}
