package vorga.phazeclient.implement.cosmetics;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.testsupport.ClientGpu;

final class CosmeticsGpuClientComparison {
    static void verify() {
        int checks = 0;
        for (String id : new String[]{"wrapped_gift_box_hat", "angel_wings", "runic_wrist_rings", "glowing_blue_comet_tail",
                "iridescent_soap_bubbles_trail", "drifting_glowing_hearts_trail", "rainbow_prism_ribbon_trail"}) {
            var entry = CosmeticsState.getInstance().getCatalog().stream().filter(e -> e.name().equals(id))
                    .findFirst().orElseThrow();
            BlockbenchWingModel model = null;
            try {
                model = BlockbenchWingModel.load(entry.file(), entry.textureVariant(), entry.type(), id);
                model.registerTextures("gpu_check_" + id);
                boolean trail = entry.type() == CosmeticsState.CosmeticType.TRAIL;
                for (double time : new double[]{0, .73, 1.61}) {
                  for (int count : trail ? new int[]{1, 5} : new int[]{1}) {
                    byte[] cpu = render(model, false, trail, time, count);
                    byte[] gpu = render(model, true, trail, time, count);
                    int visible = 0, different = 0, worst = 0;
                    for (int p = 0; p < cpu.length; p += 4) {
                        int delta = 0;
                        for (int c = 0; c < 4; c++) delta = Math.max(delta, Math.abs((cpu[p+c]&255) - (gpu[p+c]&255)));
                        if ((cpu[p]&255) != 23 || (cpu[p+1]&255) != 31 || (cpu[p+2]&255) != 43) visible++;
                        if (delta > 5) different++;
                        worst = Math.max(worst, delta);
                    }
                    System.out.printf(java.util.Locale.ROOT, "GPU_PIXELS %s t=%.2f n=%d visible=%d different=%d worst=%d%n",
                            id, time, count, visible, different, worst);
                    if (visible < 20 || different > Math.max(12, visible * .025)) {
                        save(cpu, id + "-" + time + "-cpu");
                        save(gpu, id + "-" + time + "-gpu");
                        throw new AssertionError("CPU/GPU image differs for " + id + " at " + time);
                    }
                    checks++;
                  }
                }
            } catch (java.io.IOException error) {
                throw new AssertionError("Cannot load " + id, error);
            } finally {
                CosmeticsGpuRenderer.clear();
                if (model != null) model.close();
            }
        }
        System.out.println("Cosmetic GPU pixel comparisons passed: " + checks);
    }

    private static void save(byte[] pixels, String name) throws java.io.IOException {
        var image = new java.awt.image.BufferedImage(256, 256, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
            int p = (y * 256 + x) * 4;
            image.setRGB(x, 255 - y, (pixels[p+3]&255)<<24 | (pixels[p]&255)<<16
                    | (pixels[p+1]&255)<<8 | pixels[p+2]&255);
        }
        var directory = java.nio.file.Path.of("screenshots", "gpu-comparison");
        java.nio.file.Files.createDirectories(directory);
        javax.imageio.ImageIO.write(image, "png", directory.resolve(name + ".png").toFile());
    }

    private static byte[] render(BlockbenchWingModel model, boolean gpu, boolean trail, double time, int count) {
        SimpleFramebuffer target = ClientGpu.framebuffer("phaze/cosmetic comparison", 256, 256, true);
        CosmeticsWorldBatch batch = new CosmeticsWorldBatch(trail);
        try (HudCapture capture = HudCapture.begin(target); BufferAllocator allocator = new BufferAllocator(1 << 20)) {
            ClientGpu.clear(target, 0xFF171F2B);
            RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(target.getDepthAttachment(), 1);
            ClientGpu.useOrtho(ClientGpu.orthoYUp(256, 256), false);
            RenderSystem.getModelViewStack().identity();
            MinecraftClient.getInstance().gameRenderer.getDiffuseLighting()
                    .setShaderLights(net.minecraft.client.render.DiffuseLighting.Type.LEVEL);
            VertexConsumerProvider.Immediate cpu = VertexConsumerProvider.immediate(allocator);
            VertexConsumerProvider consumers = gpu ? batch : cpu::getBuffer;
            CosmeticsGpuRenderer.beginFrame();
            var bounds = model.catalogBounds();
            float fit = Math.min(176 / Math.max(bounds.width(), bounds.depth()), 176 / bounds.height());
            for (int i = 0; i < count; i++) {
                MatrixStack matrices = new MatrixStack();
                matrices.translate(128 + (i - count / 2) * 7, 128, -(count - i) * 70);
                // Exercise ordinary and reflected bones, including both in one instanced trail batch.
                matrices.scale(fit, time == 0 || (i & 1) != 0 ? fit : -fit, fit);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(bounds.frontIsXAxis() ? 90 : 180));
                matrices.translate(-bounds.centerX(), -bounds.centerY(), -bounds.centerZ());
                model.animateMovement(time, 0);
                if (trail) model.renderTrailStamp(matrices, consumers, 0xA00070, i % 3, 1 - i * .19f);
                else model.render(matrices, consumers, 0xA00070, CosmeticsRenderer.STATIC_POSE, matrices.peek(), 0);
            }
            if (gpu) {
                CosmeticsGpuRenderer.draw(trail);
                batch.draw();
            } else cpu.draw();
            return ClientGpu.readRgba(target);
        } finally {
            CosmeticsGpuRenderer.resetFrame();
            batch.clear();
            target.delete();
        }
    }
}
