package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

/** A panel in local GUI units. The HUD host owns the transform, background and input. */
public interface HudContent {
    record Bounds(int width, int height) {}

    /** Null suppresses an empty panel, including its hit area. */
    Bounds measure(MinecraftClient client, boolean editing);
    void paint(DrawContext context, MinecraftClient client, boolean editing);
    default void tickHud(MinecraftClient client) {}
}
