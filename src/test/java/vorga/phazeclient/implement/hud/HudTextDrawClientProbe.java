package vorga.phazeclient.implement.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.batched.GuiDrawStats;
import vorga.phazeclient.testsupport.ClientGpu;

import java.util.ArrayList;
import java.util.Arrays;

public final class HudTextDrawClientProbe {
    private HudTextDrawClientProbe() {}

    public static void verify(MinecraftClient client) {
        int scale = client.getWindow().getScaleFactor();
        var target = ClientGpu.framebuffer("hud-ordered-labels", 128 * scale, 80 * scale, true);
        byte[] reference = null;
        TextGuiElementRenderState firstLayout = null;
        HudTextDraw.invalidateWidths();
        try (GuiProjection.TargetSize ignored = GuiProjection.targetSize(128, 80)) {
            for (int pass = 0; pass < 13; pass++) {
                // Initial reference, two replays, then fresh reference/replay pairs for each changed scene.
                boolean cached = pass == 1 || (pass > 0 && pass % 2 == 0);
                int variant = Math.max(0, (pass - 1) / 2);
                RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                        target.getColorAttachment(), 0, target.getDepthAttachment(), 1);
                var context = ClientGpu.gameContext(client);
                try (HudCapture capture = HudCapture.begin(target)) {
                    var matches = new ArrayList<TextGuiElementRenderState>();
                    scene(context, client, cached, variant, matches);
                    if (cached) {
                        if (matches.size() != 1 || pass == 2 && matches.getFirst() != firstLayout)
                            throw new AssertionError("HUD layout pass " + pass + ", matching submissions " + matches.size());
                        var current = matches.getFirst();
                        if (pass == 1) firstLayout = current;
                        if (variant > 0) {
                            if (current == firstLayout || current.bounds() == null || current.bounds().equals(firstLayout.bounds()))
                                throw new AssertionError("Moving text must have independent clipped bounds");
                            if ((current.prepare() == firstLayout.prepare()) != (variant == 1 || variant == 3))
                                throw new AssertionError("Glyph reuse differs from color key in variant " + variant);
                            if ((variant == 2 || variant >= 4) && !(current.prepare() instanceof HudGlyphTint))
                                throw new AssertionError("Color change must preserve glyph positions in variant " + variant);
                        }
                    }
                    capture.commit();
                }
                byte[] pixels = ClientGpu.readRgba(target);
                if (!cached) {
                    reference = pixels;
                    // Only the translated labels occupy the bottom half of the framebuffer (GL origin is bottom-left).
                    boolean visible = false;
                    for (int i = 3; i < pixels.length / 2; i += 4) visible |= pixels[i] != 0;
                    if (!visible) throw new AssertionError("Empty vanilla HUD text reference");
                } else {
                    int mismatch = Arrays.mismatch(reference, pixels);
                    if (mismatch >= 0) throw new AssertionError("HUD label pass " + pass + " differs at byte " + mismatch);
                }
            }
        } finally {
            target.delete();
            HudTextDraw.invalidateWidths();
        }
        System.out.println("HUD label ordering matches vanilla RGBA on replay, motion, clipping and color changes");
    }

    private static void scene(DrawContext context, MinecraftClient client, boolean cached, int variant,
                              ArrayList<TextGuiElementRenderState> matches) {
        String text = "Скорость 120";
        int before = GuiDrawStats.bufferDraws;
        if (cached) {
            HudTextDraw.renderHudTextColoredWithAlpha(context, client, text, 8.4f, 7.6f, 8, true, 0x59C6EE, 213);
            if (GuiDrawStats.bufferDraws != before + 1 || GuiBatch.currentContext() != context)
                throw new AssertionError("Ordered label missed DrawContextBatchMixin. Draws="
                        + (GuiDrawStats.bufferDraws - before) + ", current context=" + (GuiBatch.currentContext() == context));
        } else context.drawText(client.textRenderer, text, 8, 8, 0xD559C6EE, true);
        context.fill(10, 12, 64, 15, 0xAB341EBA);
        context.enableScissor(16, 10, 75, 41);
        try {
            if (cached) HudTextDraw.renderHudTextColoredWithAlpha(context, client, text, 6.25f, 11.5f, 12, false, 0xFFD152, 179);
            else {
                context.getMatrices().pushMatrix();
                try {
                    context.getMatrices().translate(6.25f, 11.5f).scale(1.5f);
                    context.drawText(client.textRenderer, text, 0, 0, 0xB3FFD152, false);
                } finally { context.getMatrices().popMatrix(); }
            }
        } finally { context.disableScissor(); }
        if (variant > 0) context.enableScissor(34 + variant, 38, 98, 78);
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(19.25f + 3 * variant, 35.75f).scale(variant == 0 ? 0.875f : 1.125f);
            int tint = switch (variant) {
                case 2 -> 0xFFBA579A;
                case 4 -> 0x992675A3;
                case 5 -> 0x5F9026A3;
                default -> 0xFFAAF57D;
            };
            for (String label : new String[]{text, "Скорость 121", "FPS 120 שלום", "§aFPS 120"}) {
                if (cached) HudTextDraw.renderHudTextColoredWithAlpha(context, client, label, 3, 1, 8, true, tint, tint >>> 24);
                else context.drawText(client.textRenderer, label, 3, 1, tint, true);
                context.getMatrices().translate(0, 11);
            }
            // Disabling the scissor submits and clears the queue. Inspect while its layer is still active.
            if (cached) {
                var ordered = HudTextDraw.orderedText(client.textRenderer, "Скорость 121");
                context.state.forEachTextElement(state -> {
                    if (state.orderedText == ordered) matches.add(state);
                });
            }
        } finally {
            context.getMatrices().popMatrix();
            if (variant > 0) context.disableScissor();
        }
    }
}
