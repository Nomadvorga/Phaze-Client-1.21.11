package vorga.phazeclient.api.system.shape;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.text.Text;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.implement.Rectangle;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.base.util.render.ScissorManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Real shader pixels, no surrogate shader math. Main suite owns entrypoint registration. */
public final class RoundedOutlineClientTest implements FabricClientGameTest {
    private static final int SIZE = 64;
    private static final int STEP = 88;
    private static final int LEFT = 20;
    private static final int TOP = 21;
    private static final float THICKNESS = 1.2F;
    private static final float SOFTNESS = 1.0F;
    private static final float HALF_PIXEL_PHASE = 0.5F;
    // At a straight physical-pixel edge AA=1, so the source's inward band is only .2px.
    // Put the sample at distance=-strokeWidth/2, where both source and native output 25.
    // At distance=0 (the old 21.5 placement) correct source coverage rounds to 24 in RGBA8.
    private static final float STROKE_CENTER_PHASE = HALF_PIXEL_PHASE - (THICKNESS - SOFTNESS) * 0.5F;
    private static final int[] FILLS = {0x000040FF, 0x00FF4000, 0xFF202020, 0x00000000};
    private static final int[] OUTLINES = {0xAA808080, 0xAA808080, 0xAA808080, 0xAA2050FF};

    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        Screen saved = context.computeOnClient(client -> client.currentScreen);
        try {
            context.runOnClient(client -> client.setScreen(new FixtureScreen(STROKE_CENTER_PHASE, true)));
            Path screenshot = context.takeScreenshot("rounded-outline-alpha-regression");
            try (var input = Files.newInputStream(screenshot); NativeImage pixels = NativeImage.read(input)) {
                check(pixels.getWidth() >= 380 && pixels.getHeight() >= 190, "fixture fits framebuffer");
                for (int row = 0; row < 2; row++) {
                    for (int column = 0; column < FILLS.length; column++) {
                        verifyTile(pixels, row, column);
                    }
                }
                verifyRowsAgree(pixels, "eager/batched");
            }
            // Keep the original half-pixel scissor regression as well. Its first edge pixel is
            // correctly 24, so compare against an unclipped reference instead of demanding 25.
            context.runOnClient(client -> client.setScreen(new FixtureScreen(HALF_PIXEL_PHASE, false)));
            Path clipScreenshot = context.takeScreenshot("rounded-outline-half-pixel-clip-regression");
            try (var input = Files.newInputStream(clipScreenshot); NativeImage pixels = NativeImage.read(input)) {
                check(pixels.getWidth() >= 380 && pixels.getHeight() >= 190, "half-pixel fixture fits framebuffer");
                verifyHalfPixelClip(pixels);
                verifyRowsAgree(pixels, "unclipped/clipped half-pixel");
            }
            System.out.println("Rounded outline shader pixel checks PASSED: " + screenshot);
            System.out.println("Rounded outline half-pixel clip checks PASSED: " + clipScreenshot);
        } catch (IOException e) {
            throw new RuntimeException("Could not read rounded outline fixture screenshot", e);
        } finally {
            context.runOnClient(client -> client.setScreen(saved));
        }
    }

    private static void verifyTile(NativeImage pixels, int row, int column) {
        int left = LEFT + column * STEP;
        int top = TOP + row * STEP;
        int visibleCorner = 0;
        int partialCorner = 0;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int pixel = pixels.getColorArgb(left + x, top + y);
                int red = channel(pixel, 16), green = channel(pixel, 8), blue = channel(pixel, 0);
                if (column < 3) {
                    check(Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)) <= 1,
                            "neutral outline has no theme bleed: row=" + row + " tile=" + column + " pixel=" + x + "," + y);
                }
                if (x < 16 && y < 16) {
                    if (blue > 8) visibleCorner++;
                    if (blue > 2 && blue < 35) partialCorner++;
                }
            }
        }
        check(visibleCorner > 8, "normal rounded corner outline remains visible");
        check(partialCorner > 2, "rounded corner retains partially covered AA pixels");
        if (column != 2) {
            int channelShift = column == 3 ? 0 : 16;
            int straightEdge = pixels.getColorArgb(left + SIZE / 2, top);
            int roundedCorner = pixels.getColorArgb(left + 5, top + 5);
            check(channel(straightEdge, channelShift) > 24,
                    "sub-2px outline remains visible at the fractional viewport edge: row=" + row
                            + " tile=" + column + " value=" + channel(straightEdge, channelShift));
            check(Math.abs(channel(straightEdge, channelShift) - channel(roundedCorner, channelShift)) <= 35,
                    "1.2px SDF stroke has comparable straight-edge and corner coverage");
        }
        int center = pixels.getColorArgb(left + SIZE / 2, top + SIZE / 2);
        check(Math.abs(channel(center, 0) - (column == 2 ? 32 : 0)) <= 1,
                "transparent fill stays invisible; opaque dark panel stays filled");
        int cutout = pixels.getColorArgb(left, top);
        check((cutout & 0xFFFFFF) == 0, "rounded corner cutout remains transparent over black");
        if (column == 3) {
            int edge = pixels.getColorArgb(left + SIZE / 2, top);
            check(channel(edge, 0) > channel(edge, 16) + 25, "intentional theme-colored outline is preserved");
        }
    }

    private static void verifyHalfPixelClip(NativeImage pixels) {
        for (int column = 0; column < FILLS.length; column++) {
            if (column == 2) continue;
            int shift = column == 3 ? 0 : 16;
            int x = LEFT + column * STEP + SIZE / 2;
            int reference = channel(pixels.getColorArgb(x, TOP), shift);
            int clipped = channel(pixels.getColorArgb(x, TOP + STEP), shift);
            int sourceCoverage = column == 3 ? 48 : 24;
            check(Math.abs(reference - sourceCoverage) <= 1,
                    "half-pixel reference retains original source coverage: tile=" + column + " value=" + reference);
            check(Math.abs(clipped - reference) <= 1,
                    "fractional scissor preserves the first covered source pixel: tile=" + column
                            + " reference=" + reference + " clipped=" + clipped);
        }
    }

    private static void verifyRowsAgree(NativeImage pixels, String paths) {
        for (int column = 0; column < FILLS.length; column++) {
            // Include the outward-rounded final row/column, not just the inner 64x64 area.
            for (int y = 0; y <= SIZE; y++) {
                for (int x = 0; x <= SIZE; x++) {
                    int first = pixels.getColorArgb(LEFT + column * STEP + x, TOP + y);
                    int second = pixels.getColorArgb(LEFT + column * STEP + x, TOP + STEP + y);
                    for (int shift : new int[]{0, 8, 16}) {
                        check(Math.abs(channel(first, shift) - channel(second, shift)) <= 2,
                                paths + " agree at " + column + ":" + x + "," + y);
                    }
                }
            }
        }
    }

    private static int channel(int color, int shift) { return (color >>> shift) & 255; }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class FixtureScreen extends Screen {
        private final Rectangle rectangle = new Rectangle();
        private final float yPhase;
        private final boolean clipFirstRow;

        private FixtureScreen(float yPhase, boolean clipFirstRow) {
            super(Text.literal("Rounded outline alpha fixture"));
            this.yPhase = yPhase;
            this.clipFirstRow = clipFirstRow;
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            context.fill(0, 0, width, height, 0xFF000000);
            vorga.phazeclient.api.system.shape.batched.GuiBatch.flush();
            context.getMatrices().pushMatrix();
            try {
                // Exact framebuffer pixels independent of Minecraft GUI scale.
                // Global shader color is gone; the shape color is the vertex color.
                float inverseScale = (float) (1.0 / client.getWindow().getScaleFactor());
                context.getMatrices().scale(inverseScale, inverseScale);
                renderRow(context, 0);
                BatchedRectangle.beginScope();
                try {
                    check(BatchedRectangle.isBatching(), "batched shader available for regression coverage");
                    renderRow(context, 1);
                } finally {
                    BatchedRectangle.endScope();
                }
            } finally {
                context.getMatrices().popMatrix();
            }
        }

        private void renderRow(DrawContext context, int row) {
            ScissorManager scissor = new ScissorManager();
            for (int column = 0; column < FILLS.length; column++) {
                float x = LEFT + 0.25F + column * STEP;
                float y = TOP + yPhase + row * STEP;
                boolean clipped = row != 0 || clipFirstRow;
                if (clipped) scissor.push(GuiMatrix.mat4(context.getMatrices()), x, y, SIZE, SIZE);
                try {
                    rectangle.render(ShapeProperties.create(context.getMatrices(), x, y, SIZE, SIZE)
                            .round(17.32F).softness(SOFTNESS).thickness(THICKNESS)
                            .color(FILLS[column]).outlineColor(OUTLINES[column]).build());
                } finally { if (clipped) scissor.pop(); }
            }
        }
    }
}
