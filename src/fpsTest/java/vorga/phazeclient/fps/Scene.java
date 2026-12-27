package vorga.phazeclient.fps;

import java.util.ArrayList;
import java.util.List;

record Scene(boolean chat, float scale, Effect effect) {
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
    String mode() { return chat ? "Чат" : "Мир"; }
    String size() { return off() ? "—" : scale == .5F ? "0.5×" : (int) scale + "×"; }

    HudWorkload workload() {
        boolean panel = !off() && effect != Effect.CONTENT;
        return new HudWorkload(off(), chat, scale, panel, effect.radius, effect.rounding, panel, null);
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
        return List.copyOf(scenes);
    }
}
