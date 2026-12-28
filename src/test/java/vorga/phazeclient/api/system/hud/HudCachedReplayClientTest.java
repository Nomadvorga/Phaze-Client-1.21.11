package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.systems.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.testsupport.ClientGpu;

import java.lang.reflect.Field;

public final class HudCachedReplayClientTest implements FabricClientGameTest {
    private static int checks;

    @Override
    public void runTest(ClientGameTestContext context) {
        checks = 0;
        context.waitFor(client -> client.getOverlay() == null);
        context.runOnClient(client -> {
            int width = client.getWindow().getFramebufferWidth(), height = client.getWindow().getFramebufferHeight();
            HudBuffer source = new HudBuffer(GL11C.GL_LINEAR), neighbour = new HudBuffer();
            try (Render2DState original = Render2DState.capture()) {
                boolean dither = GL11C.glIsEnabled(GL11C.GL_DITHER);
                GL11C.glDisable(GL11C.GL_DITHER);
                SimpleFramebuffer target = ClientGpu.framebuffer("hud-replay-target", width, height, true);
                GpuTexture sentinel = RenderSystem.getDevice().createTexture("phaze-replay-sentinel",
                        GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, TextureFormat.RGBA8, 4, 4, 1, 1);
                int sentinelWidth = sentinel.getWidth(0);
                try {
                    Framebuffer pixels;
                    try (HudCapture capture = source.openCapture()) {
                        check(capture != null, "isolated cache capture ready");
                        pixels = client.getFramebuffer();
                        check(pixels == HudBuffer.getActiveCaptureFramebuffer(), "entity/item render layers see the child target");
                        clearRect(pixels, 32, 48, 16, 12, 1, 0, 0, 1);
                        clearRect(pixels, 48, 48, 16, 12, 0, 0, 1, 1);
                        clearRect(pixels, 32, 60, 16, 12, 0, 1, 0, 1);
                        clearRect(pixels, 48, 60, 16, 12, 0.5F, 0.25F, 0, 0.5F);
                        clearRect(pixels, 220, 24, 12, 12, 1, 0, 1, 1);
                        capture.commit();
                    }
                    try (HudCapture capture = neighbour.openCapture()) {
                        check(capture != null, "ordinary neighbour capture ready");
                        check(policy(neighbour) == FilterMode.NEAREST, "ordinary HUD textures remain nearest");
                        capture.commit();
                    }
                    byte[] reference = read(pixels);
                    HudCachedTransform transform = HudCachedTransform.capture(32, 48, 32, 24, 2, 4, width, height);
                    check(policy(source) == FilterMode.LINEAR, "only the isolated editor texture is linear");
                    var savedColor = RenderSystem.outputColorTextureOverride;
                    var savedDepth = RenderSystem.outputDepthTextureOverride;
                    try {
                        for (float[] live : new float[][]{{143, 91, 2}, {153.25F, 93.25F, 3}, {210.125F, 141.375F, 1.5F}}) {
                            RenderSystem.disableScissorForRenderTypeDraws();
                            ClientGpu.clear(target, 0x00000000);
                            RenderSystem.outputColorTextureOverride = target.getColorAttachmentView();
                            RenderSystem.outputDepthTextureOverride = target.getDepthAttachmentView();
                            RenderSystem.setProjectionMatrix(ClientGpu.orthoYDown(17, 23), ProjectionType.ORTHOGRAPHIC);
                            RenderSystem.getModelViewStack().identity().translate(3, 5, 7);
                            var projection = RenderSystem.getProjectionMatrixBuffer();
                            Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix());
                            var sampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST);
                            check(source.drawCached(transform, live[0], live[1], live[2]), "transformed replay submitted");
                            check(projection == RenderSystem.getProjectionMatrixBuffer()
                                            && modelView.equals(new Matrix4f(RenderSystem.getModelViewMatrix())),
                                    "replay restores projection and model-view matrices");
                            check(sampler == RenderSystem.getSamplerCache().get(FilterMode.NEAREST),
                                    "replay restores the caller's sampler selection");
                            check(!sentinel.isClosed() && sentinel.getWidth(0) == sentinelWidth,
                                    "replay never changes a foreign texture's filtering");
                            compare(read(target), reference, width, height, transform, live);
                            RenderSystem.outputColorTextureOverride = savedColor;
                            RenderSystem.outputDepthTextureOverride = savedDepth;
                            RenderSystem.getModelViewStack().identity();
                            ClientGpu.clear(target, 0);
                            var draw = ClientGpu.gameContext(client);
                            float guiScale = client.getWindow().getScaleFactor();
                            try (HudCapture capture = HudCapture.begin(target);
                                 var ignored = GuiProjection.targetSize(width / guiScale, height / guiScale)) {
                                check(source.queueCached(draw, transform, live[0], live[1], live[2]), "editor replay queued");
                                capture.commit();
                            }
                            compare(read(target), reference, width, height, transform, live);
                        }
                    } finally {
                        RenderSystem.outputColorTextureOverride = savedColor;
                        RenderSystem.outputDepthTextureOverride = savedDepth;
                    }
                    check(policy(source) == FilterMode.LINEAR, "replay does not mutate its own allocation policy");
                    check(GL11C.glGetError() == GL11C.GL_NO_ERROR, "cropped replay introduces no GL errors");
                    regionalReplay(client);
                } finally {
                    source.cleanup();
                    neighbour.cleanup();
                    target.delete();
                    sentinel.close();
                    if (dither) GL11C.glEnable(GL11C.GL_DITHER);
                }
            }
        });
        System.out.println("HUD transformed replay GL checks passed: " + checks);
    }

    private static void clearRect(Framebuffer framebuffer, int x, int y, int width, int height, float r, float g, float b, float a) {
        ClientGpu.fillRect(framebuffer, x, y, width, height, r, g, b, a);
    }

    private static void regionalReplay(net.minecraft.client.MinecraftClient client) {
        for (int[] size : new int[][]{{256, 192}, {321, 181}}) {
            int width = size[0], height = size[1];
            SimpleFramebuffer pixels = ClientGpu.framebuffer("hud-region-source", width, height, false);
            SimpleFramebuffer target = ClientGpu.framebuffer("hud-region-target", width, height, false);
            try (HudBlitMesh mesh = new HudBlitMesh(); Render2DState state = Render2DState.capture()) {
                ClientGpu.clear(pixels, 0);
                var draw = ClientGpu.gameContext(client);
                float guiScale = client.getWindow().getScaleFactor();
                try (HudCapture capture = HudCapture.begin(pixels);
                     var ignored = vorga.phazeclient.api.system.draw.GuiProjection.targetSize(width / guiScale, height / guiScale)) {
                    draw.getMatrices().pushMatrix();
                    try {
                        draw.getMatrices().scale(1 / guiScale, 1 / guiScale);
                        draw.fill(13, 17, 53, 46, 0x80CC6633);
                        draw.fill(31, 30, 81, 61, 0x99338055);
                        draw.fill(width - 10, height - 11, width, height, 0x80FF0000);
                    } finally { draw.getMatrices().popMatrix(); }
                    capture.commit();
                }
                HudBlitRegions coverage = new HudBlitRegions(width, height);
                coverage.add(13, 17, 40, 29, 2);
                coverage.add(31, 30, 50, 31, 2);
                coverage.add(width - 10, height - 11, 12, 13, 2);
                mesh.update(width, height, coverage.snapshot());
                for (int iteration = 0; iteration < 3; iteration++) {
                    int scale = (int) guiScale;
                    var regional = HudBlit.prepareReplay(null, pixels, mesh.regions(), scale);
                    check(regional == HudBlit.prepareReplay(regional, pixels, mesh.regions(), scale), "stable replay reused");
                    check(regional != HudBlit.prepareReplay(regional, target, mesh.regions(), scale), "different attachment");
                    check(regional != HudBlit.prepareReplay(regional, pixels, mesh.regions(), scale + 1), "different GUI scale");
                    var full = HudBlit.prepareReplay(regional, pixels, null, scale);
                    check(regional != full, "full and regional replays stay separate");
                    byte[] reference = null;
                    for (int mode = 0; mode < 4; mode++) {
                        ClientGpu.clear(target, 0xFF203040);
                        try (HudCapture capture = HudCapture.begin(target);
                             var ignored = vorga.phazeclient.api.system.draw.GuiProjection.targetSize(width / guiScale, height / guiScale)) {
                            draw.fill(3, 4, 30, 20, 0x802244CC);
                            if (mode == 0) HudBlit.draw(pixels, FilterMode.NEAREST);
                            else if (mode == 1) regional.queue(draw);
                            else if (mode == 2) full.queue(draw);
                            else mesh.draw(pixels, FilterMode.NEAREST);
                            check(meshUploaded(mesh) == (iteration == 1 || mode == 3), "only immediate replay uploads the mesh");
                            draw.fill(11, 11, 28, 16, 0xACFFDD11); // editor outline
                            draw.createNewRootLayer();
                            draw.fill(10, 10, 25, 18, 0xA0111122); // translucent chat above it
                            capture.commit();
                        }
                        byte[] actual = read(target);
                        if (reference == null) reference = actual;
                        else for (int i = 0; i < actual.length; i++) check(actual[i] == reference[i],
                                "replay mode " + mode + " is pixel-exact for overlap, alpha and resize at " + width + " byte " + i
                                        + ": " + (actual[i] & 255) + " vs " + (reference[i] & 255));
                    }
                    if (iteration == 1) {
                        mesh.close();
                        mesh.update(width, height, coverage.snapshot());
                    }
                }
                check(GL11C.glGetError() == GL11C.GL_NO_ERROR, "persistent regional replay survives disposal/recreation");
            } finally { pixels.delete(); target.delete(); }
        }
        System.out.println("Regional HUD replay passed: exact fullscreen pixels, overlapping alpha, clipped edges and recreated buffers");
    }

    private static boolean meshUploaded(HudBlitMesh mesh) {
        try {
            Field vertices = HudBlitMesh.class.getDeclaredField("vertices");
            vertices.setAccessible(true);
            return vertices.get(mesh) != null;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("regional replay mesh is not readable", failure);
        }
    }

    private static FilterMode policy(HudBuffer buffer) {
        try {
            Field field = HudBuffer.class.getDeclaredField("textureFilter");
            field.setAccessible(true);
            int filter = field.getInt(buffer);
            return filter == 9729 || filter == 1 ? FilterMode.LINEAR : FilterMode.NEAREST;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("editor filter policy is not readable", failure);
        }
    }

    private static byte[] read(Framebuffer framebuffer) {
        return ClientGpu.readRgba(framebuffer);
    }

    private static void compare(byte[] actual, byte[] source, int width, int height, HudCachedTransform captured, float[] live) {
        float ratio = live[2] / captured.scale();
        float left = captured.mapX(captured.left(), live[0], live[2]);
        float right = captured.mapX(captured.right(), live[0], live[2]);
        float top = captured.mapY(captured.top(), live[1], live[2]);
        float bottom = captured.mapY(captured.bottom(), live[1], live[2]);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            boolean inside = x + 0.5F >= left && x + 0.5F < right && y + 0.5F >= top && y + 0.5F < bottom;
            float sx = captured.x() + (x + 0.5F - live[0]) / ratio - 0.5F;
            float sy = captured.y() + (y + 0.5F - live[1]) / ratio - 0.5F;
            int ix = (int) Math.floor(sx), iy = (int) Math.floor(sy);
            float fx = sx - ix, fy = sy - iy;
            for (int channel = 0; channel < 4; channel++) {
                float expected = 0;
                if (inside) {
                    expected = sample(source, width, height, ix, iy, channel) * (1 - fx) * (1 - fy)
                            + sample(source, width, height, ix + 1, iy, channel) * fx * (1 - fy)
                            + sample(source, width, height, ix, iy + 1, channel) * (1 - fx) * fy
                            + sample(source, width, height, ix + 1, iy + 1, channel) * fx * fy;
                }
                int value = sample(actual, width, height, x, y, channel);
                checks++;
                if (Math.abs(value - expected) > 2) {
                    StringBuilder around = new StringBuilder();
                    for (int dx = -2; dx <= 2; dx++) {
                        around.append(" x").append(x + dx).append('=');
                        for (int c = 0; c < 4; c++) around.append(sample(actual, width, height, x + dx, y, c)).append(c < 3 ? "," : "");
                    }
                    throw new AssertionError("bilinear/crop/premultiplied mismatch at " + x + "," + y + "/" + channel
                            + ": " + value + " vs " + expected + " live=" + java.util.Arrays.toString(live)
                            + " crop=" + left + ".." + right + "," + top + ".." + bottom + around);
                }
            }
        }
    }

    private static int sample(byte[] pixels, int width, int height, int x, int y, int channel) {
        x = Math.clamp(x, 0, width - 1);
        y = Math.clamp(y, 0, height - 1);
        return pixels[((height - 1 - y) * width + x) * 4 + channel] & 255;
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
