package vorga.phazeclient.implement.hud;

public final class PaperDollLightingFixture {
    private PaperDollLightingFixture() {}

    public static void draw(Runnable render) {
        boolean previous = PaperDollRenderer.isDrawing();
        PaperDollRenderer.setDrawing(true);
        try { render.run(); }
        finally { PaperDollRenderer.setDrawing(previous); }
    }
}
