package vorga.phazeclient.implement.features.modules.packs;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.util.Identifier;

import java.util.List;

public final class PackPreviewRenderer {
    private static final int HEIGHT = 44;
    private static final int ICON_SIZE = 16;
    private static final int SLOT = 18;
    private static final Identifier CHECK = Identifier.ofVanilla("textures/check.png");
    private static final Identifier CROSS = Identifier.ofVanilla("textures/cross.png");
    private static final int STATUS_SIZE = 8;
    private static final String[] BUCKETS = {"bucket", "lava_bucket", "water_bucket"};
    private static final String[] BOWS = {"bow", "bow_pulling_0", "bow_pulling_1", "bow_pulling_2"};
    private static final String[] TOOLS = {"iron_sword", "iron_pickaxe", "diamond_sword", "diamond_pickaxe", "totem_of_undying"};
    private static final PackPreviewCache CACHE = new PackPreviewCache();
    private static String hoveredPack;
    private static long hoveredAtNanos;
    private static long lastRenderedNanos;

    private PackPreviewRenderer() {
    }

    public static void shutdown() {
        CACHE.shutdown();
    }

    public static void clear(MinecraftClient client) {
        CACHE.clear();
        hoveredPack = null;
        hoveredAtNanos = 0;
        lastRenderedNanos = 0;
    }

    public static void beginFrame() {
        CACHE.beginFrame();
    }

    public static boolean render(DrawContext context, String packId, int x, int y, int width, int height) {
        if (packId == null || packId.isEmpty() || width <= 0 || height <= 0) {
            return false;
        }
        PackPreviewAssets.Data data = CACHE.get(packId);
        if (data == null) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        long now = System.nanoTime();
        if (!packId.equals(hoveredPack) || now - lastRenderedNanos > 500_000_000L) {
            hoveredPack = packId;
            hoveredAtNanos = now;
        }
        lastRenderedNanos = now;
        long elapsed = Math.max(0, (now - hoveredAtNanos) / 1_000_000L);
        String resolution = data.resolution() > 0 ? data.resolution() + "x" : "—";
        int dividerX = 10 * SLOT + 1;
        int textX = dividerX + 5;
        int infoWidth = Math.max(client.textRenderer.getWidth("Res: " + resolution),
                client.textRenderer.getWidth("Animations: ") + STATUS_SIZE);
        infoWidth = Math.max(infoWidth, client.textRenderer.getWidth("Lightmap: ") + STATUS_SIZE);
        infoWidth = Math.max(infoWidth, client.textRenderer.getWidth("Sounds: ") + STATUS_SIZE);
        float scale = Math.min((float) width / (textX + infoWidth + 1), (float) height / HEIGHT);

        context.getMatrices().pushMatrix();
        try {
            context.getMatrices().translate(x, y + (height - HEIGHT * scale) / 2.0f);
            context.getMatrices().scale(scale, scale);
            List<PackPreviewAssets.Sprite> blocks = data.blocksAt(elapsed);
            for (int i = 0; i < 4; i++) {
                drawIcon(context, blocks.get(i), i * SLOT, 3);
            }
            drawIcon(context, data.items().get(BUCKETS[PackPreviewAssetLogic.batchIndex(elapsed, BUCKETS.length)]), 4 * SLOT, 3);
            drawIcon(context, data.items().get("golden_apple"), 5 * SLOT, 3);
            drawIcon(context, data.items().get("ender_pearl"), 6 * SLOT, 3);
            drawIcon(context, data.items().get(BOWS[PackPreviewAssetLogic.batchIndex(elapsed, BOWS.length)]), 7 * SLOT, 3);
            for (int i = 0; i < TOOLS.length; i++) {
                drawIcon(context, data.items().get(TOOLS[i]), i * SLOT, 25);
            }
            for (int i = 0; i < 3; i++) {
                drawIcon(context, data.hearts().get(i), (5 + i) * SLOT, 25);
            }
            drawIcon(context, data.particles().get("critical_hit"), 8 * SLOT, 25);
            drawIcon(context, data.particles().get("enchanted_hit"), 9 * SLOT, 25);
            context.fill(dividerX, 1, dividerX + 1, HEIGHT - 1, 0xFFFFFFFF);
            context.drawText(client.textRenderer, "Res: ", textX, 1, 0xFFFFFFFF, false);
            context.drawText(client.textRenderer, resolution, textX + client.textRenderer.getWidth("Res: "), 1, 0xFF71E58B, false);
            drawStatus(context, "Animations: ", data.animations(), textX, 12);
            drawStatus(context, "Lightmap: ", data.lightmap(), textX, 23);
            drawStatus(context, "Sounds: ", data.sounds(), textX, 34);
        } finally {
            context.getMatrices().popMatrix();
        }
        return true;
    }

    private static void drawStatus(DrawContext context, String label, boolean enabled, int x, int y) {
        var font = MinecraftClient.getInstance().textRenderer;
        context.drawText(font, label, x, y, 0xFFFFFFFF, false);
        // Keep the SVG fallbacks in the same deferred, clipped vanilla draw pass as the pack entry.
        int size = enabled ? 11 : 12;
        int offset = (STATUS_SIZE - size) / 2;
        context.drawTexture(RenderPipelines.GUI_TEXTURED, enabled ? CHECK : CROSS,
                x + font.getWidth(label) + offset, y + offset, 0, 0, size, size, size, size,
                enabled ? 0xFF49E879 : 0xFFFF4D4D);
    }

    private static void drawIcon(DrawContext context, PackPreviewAssets.Sprite sprite, int x, int y) {
        context.drawTexture(RenderPipelines.GUI_TEXTURED, sprite.id(), x, y, 0.0f, 0.0f,
                ICON_SIZE, ICON_SIZE, sprite.width(), sprite.height(), sprite.width(), sprite.height());
    }
}
