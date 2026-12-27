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
            for (int pass = 0; pass < 3; pass++) {
                RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                        target.getColorAttachment(), 0, target.getDepthAttachment(), 1);
                var context = ClientGpu.gameContext(client);
                try (HudCapture capture = HudCapture.begin(target)) {
                    scene(context, client, pass > 0);
                    if (pass > 0) {
                        var label = HudTextDraw.orderedText(client.textRenderer, "Скорость 121");
                        var matches = new ArrayList<TextGuiElementRenderState>();
                        context.state.forEachTextElement(state -> {
                            if (state.orderedText == label) matches.add(state);
                        });
                        if (matches.size() != 1 || pass == 2 && matches.getFirst() != firstLayout)
                            throw new AssertionError("Unchanged HUD label missed prepared layout reuse");
                        firstLayout = matches.getFirst();
                    }
                    capture.commit();
                }
                byte[] pixels = ClientGpu.readRgba(target);
                if (pass == 0) {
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
        System.out.println("HUD label ordering matches vanilla RGBA on first draw and replay");
    }

    private static void scene(DrawContext context, MinecraftClient client, boolean cached) {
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
        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(19.25f, 35.75f).scale(0.875f);
            for (String label : new String[]{text, "Скорость 121", "FPS 120 שלום", "§aFPS 120"}) {
                if (cached) HudTextDraw.renderHudTextColored(context, client, label, 3, 1, 8, true, 0xAAF57D);
                else context.drawText(client.textRenderer, label, 3, 1, 0xFFAAF57D, true);
                context.getMatrices().translate(0, 11);
            }
        } finally { context.getMatrices().popMatrix(); }
    }
}
