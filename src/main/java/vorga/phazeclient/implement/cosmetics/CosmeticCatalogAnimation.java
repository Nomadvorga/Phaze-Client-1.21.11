package vorga.phazeclient.implement.cosmetics;

final class CosmeticCatalogAnimation {
    static final int FPS = 15;
    static final int RASTER_BUDGET = 4;
    static final long BUDGET_NANOS = 16_000_000L;
    private static final long EPOCH = System.nanoTime();

    private CosmeticCatalogAnimation() { }

    static double now() {
        return net.minecraft.client.MinecraftClient.getInstance().player == null
                ? (System.nanoTime() - EPOCH) * 1e-9 : CosmeticsRenderer.previewAnimationSeconds();
    }

    private static double offset(String selection) {
        return (selection.hashCode() & 1023) / 1024.0;
    }

    static long frame(double seconds) {
        return (long) Math.floor(seconds * FPS);
    }

    static long frame(String selection, double seconds) {
        return (long) Math.floor(seconds * FPS + offset(selection));
    }

    static double seconds(String selection, long frame) {
        return (frame - offset(selection)) / FPS;
    }

}
