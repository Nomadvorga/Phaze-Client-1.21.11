package vorga.phazeclient.implement.features.modules.other;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.fog.FogRenderer;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Quaternionf;
import vorga.phazeclient.api.system.hud.HudPassState;
import vorga.phazeclient.testsupport.ClientGpu;

import java.util.List;

/** GPU draws of independently obtained reference and production vertices. */
final class SkinLayersReferenceGpu {
    private static int scenarios, maximumDifference;
    private static int differences;
    private static long channels;
    private static final java.util.List<Object> results = new java.util.ArrayList<>();

    static void compareDraws(Identifier skin, String name, List<SkinLayersRuntimeCapture.Draw> reference,
                             List<SkinLayersRuntimeCapture.Draw> production) {
        compareAll(skin, name, reference, production);
    }

    static void compare(Identifier skin, String name, List<float[]> reference, List<float[]> production) {
        compareAll(skin, name, List.of(new SkinLayersRuntimeCapture.Draw("minecraft:pipeline/entity_cutout_no_cull", reference)),
                List.of(new SkinLayersRuntimeCapture.Draw("minecraft:pipeline/entity_cutout_no_cull", production)));
    }

    private static void compareAll(Identifier skin, String name, List<SkinLayersRuntimeCapture.Draw> reference,
                                   List<SkinLayersRuntimeCapture.Draw> production) {
        List<float[]> referenceVertices = reference.stream().flatMap(draw -> draw.vertices().stream()).toList();
        SimpleFramebuffer target = ClientGpu.framebuffer("Skin Layers external parity", 256, 256, true);
        try (FogRenderer fog = new FogRenderer(); HudPassState ignored = HudPassState.capture()) {
            RenderSystem.disableScissorForRenderTypeDraws();
            RenderSystem.getModelViewStack().identity();
            MinecraftClient.getInstance().gameRenderer.getDiffuseLighting().setShaderLights(DiffuseLighting.Type.ENTITY_IN_UI);
            RenderSystem.setShaderFog(fog.getFogBuffer(FogRenderer.FogType.NONE));
            ClientGpu.useOrtho(ClientGpu.orthoYDown(256, 256), true);
            RenderSystem.outputColorTextureOverride = target.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = target.getDepthAttachmentView();
            for (int view = 0; view < 4; view++) {
                MatrixStack camera = camera(referenceVertices, view, name.startsWith("runtime/") || name.endsWith("-rotated"));
                byte[] expected = draw(target, skin, reference, camera), actual = draw(target, skin, production, camera);
                int painted = 0;
                int changed = 0, max = 0;
                for (int i = 0; i < expected.length; i++) {
                    int difference = Math.abs((expected[i] & 255) - (actual[i] & 255));
                    maximumDifference = Math.max(maximumDifference, difference);
                    max = Math.max(max, difference);
                    if (difference > 1) changed++;
                    if (i % 4 == 0 && ((expected[i] & 255) != 0x19 || (expected[i + 1] & 255) != 0x31 || (expected[i + 2] & 255) != 0x46)) painted++;
                }
                if (!referenceVertices.isEmpty() && painted < 10) throw new AssertionError("External GPU positive control missing " + name + "/" + view);
                if (changed > 0) {
                    differences++;
                    System.out.println("EXTERNAL GPU DIFFERENCE " + name + "/" + view + " channels=" + changed + " max=" + max);
                    try {
                        java.nio.file.Path directory = java.nio.file.Path.of(System.getProperty("phaze.skins.referenceDir"));
                        String file = name.replace('/', '-') + "-" + view;
                        java.nio.file.Files.writeString(directory.resolve(file + ".json"), new com.google.gson.Gson().toJson(
                                java.util.Map.of("expected", reference, "actual", production)));
                        save(directory.resolve(file + "-expected.png"), expected);
                        save(directory.resolve(file + "-actual.png"), actual);
                    } catch (java.io.IOException failure) { throw new AssertionError(failure); }
                }
                results.add(java.util.Map.of("case", name, "view", view, "changedChannels", changed,
                        "maxDifference", max, "paintedPixels", painted));
                scenarios++; channels += expected.length;
            }
        } finally { target.delete(); }
    }

    private static MatrixStack camera(List<float[]> vertices, int view, boolean runtime) {
        MatrixStack matrices = new MatrixStack();
        float cx = 0, cy = 0, cz = 0, scale = 190;
        if (runtime && !vertices.isEmpty()) {
            float[] minimum = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY};
            float[] maximum = {Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
            for (float[] vertex : vertices) for (int axis = 0; axis < 3; axis++) {
                minimum[axis] = Math.min(minimum[axis], vertex[axis]); maximum[axis] = Math.max(maximum[axis], vertex[axis]);
            }
            cx = (minimum[0] + maximum[0]) * .5f; cy = (minimum[1] + maximum[1]) * .5f; cz = (minimum[2] + maximum[2]) * .5f;
            float diameter = new org.joml.Vector3f(maximum).sub(new org.joml.Vector3f(minimum)).length();
            scale = 180 / Math.max(.1f, diameter);
        }
        matrices.translate(128, 108, 0);
        matrices.scale(scale, scale, scale);
        matrices.multiply(new Quaternionf().rotationXYZ(.18f + view * .19f, .55f + view * 1.5f, -.07f));
        matrices.translate(-cx, -cy, -cz);
        return matrices;
    }

    private static byte[] draw(SimpleFramebuffer target, Identifier skin, List<SkinLayersRuntimeCapture.Draw> draws, MatrixStack matrices) {
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(target.getColorAttachment(),
                0xFF193146, target.getDepthAttachment(), 1);
        try (BufferAllocator allocator = new BufferAllocator(1048576)) {
            var buffers = VertexConsumerProvider.immediate(allocator);
            // Vanilla records ordinary and outline streams in separate providers.
            // Merge like pipelines before readback so intermediate getBuffer switches
            // do not introduce draw boundaries absent from the native frame.
            var streams = new java.util.LinkedHashMap<String, java.util.ArrayList<float[]>>();
            for (var draw : draws) streams.computeIfAbsent(draw.pipeline(), ignored -> new java.util.ArrayList<>()).addAll(draw.vertices());
            var order = new java.util.ArrayList<>(streams.keySet());
            order.sort(java.util.Comparator.comparingInt(pipeline -> pipeline.contains("/outline_") ? 1 : 0));
            for (String pipeline : order) {
                var layer = switch (pipeline) {
                    case "minecraft:pipeline/entity_translucent" -> RenderLayers.entityTranslucent(skin);
                    case "minecraft:pipeline/entity_cutout_no_cull" -> RenderLayers.entityCutoutNoCull(skin);
                    case "minecraft:pipeline/entity_cutout_no_cull_z_offset" -> net.minecraft.client.render.block.entity.SkullBlockEntityRenderer.getCutoutRenderLayer(net.minecraft.block.SkullBlock.Type.PLAYER, skin);
                    case "minecraft:pipeline/item_entity_translucent_cull" -> RenderLayers.itemEntityTranslucentCull(skin);
                    case "minecraft:pipeline/outline_no_cull" -> RenderLayers.outlineNoCull(skin);
                    case "minecraft:pipeline/outline_cull" -> RenderLayers.itemEntityTranslucentCull(skin).getAffectedOutline().orElseThrow();
                    default -> throw new AssertionError("Uncaptured runtime pipeline " + pipeline);
                };
                var consumer = buffers.getBuffer(layer);
                for (float[] v : streams.get(pipeline)) {
                    consumer.vertex(matrices.peek(), v[0], v[1], v[2]);
                    if (v.length > 8) consumer.color((int)v[8], (int)v[9], (int)v[10], (int)v[11])
                            .overlay((int)v[12], (int)v[13]).light((int)v[14], (int)v[15]);
                    else consumer.color(-1).overlay(655360).light(15728880);
                    consumer.texture(v[3], v[4]).normal(matrices.peek(), v[5], v[6], v[7]);
                }
            }
            buffers.draw();
        }
        return ClientGpu.readRgba(target);
    }

    static void report() {
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("phaze.skins.referenceDir"),
                    "gpu-results-" + (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("skinlayers3d") ? "reference" : "runtime") + ".json"),
                    new com.google.gson.Gson().toJson(java.util.Map.of("scenarios", scenarios, "channels", channels,
                            "maxDifference", maximumDifference, "differences", differences, "results", results)));
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }
        if (differences > 0) throw new AssertionError("External Skin Layers GPU differs in " + differences + " of " + scenarios + " scenarios");
        System.out.println("External Skin Layers GPU parity passed: " + scenarios + " scenarios; " + channels
                + " channels; maximum difference=" + maximumDifference + "; positive controls in every image");
    }

    private static void save(java.nio.file.Path path, byte[] rgba) throws java.io.IOException {
        try (var image = new net.minecraft.client.texture.NativeImage(256, 256, true)) {
            for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
                int p = (y * 256 + x) * 4;
                image.setColorArgb(x, 255 - y, (rgba[p + 3] & 255) << 24 | (rgba[p] & 255) << 16
                        | (rgba[p + 1] & 255) << 8 | rgba[p + 2] & 255);
            }
            image.writeTo(path);
        }
    }
}
