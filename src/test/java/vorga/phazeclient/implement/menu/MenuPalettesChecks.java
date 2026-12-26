package vorga.phazeclient.implement.menu;

import java.util.Arrays;

public final class MenuPalettesChecks {
    public static void main(String[] args) {
        String[] themes = MenuPalettes.presetNames();
        String[] hud = MenuPalettes.hudPresetNames();
        String[] entity = MenuPalettes.presetNames("Default", "Black");
        if (!themes[0].equals("Blue") || !hud[0].equals("Vanilla") || !hud[hud.length - 1].equals("Custom Color")
                || !Arrays.equals(themes, Arrays.copyOfRange(hud, 1, hud.length - 1))
                || !Arrays.equals(themes, Arrays.copyOfRange(entity, 2, entity.length))) throw new AssertionError("Preset order");
        for (String name : themes) if (!MenuPalettes.byName(name).name().equals(name)) throw new AssertionError(name);
        themes[0] = "changed";
        if (!MenuPalettes.presetNames()[0].equals("Blue") || MenuPalettes.byName(null) != MenuPalettes.BLUE
                || MenuPalettes.byName("missing") != MenuPalettes.BLUE) throw new AssertionError("Preset fallback");
    }
}
