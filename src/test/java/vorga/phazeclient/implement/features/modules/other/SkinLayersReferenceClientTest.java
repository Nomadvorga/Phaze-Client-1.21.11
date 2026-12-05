package vorga.phazeclient.implement.features.modules.other;

import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.entity.player.PlayerSkinType;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.util.AssetInfo;
import net.minecraft.util.Identifier;
import com.mojang.authlib.GameProfile;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Black-box observations through the published MeshHelper/Mesh/OffsetProvider API only. */
public final class SkinLayersReferenceClientTest implements FabricClientGameTest {
    private static final List<String> playerDifferences = new ArrayList<>();
    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        context.runOnClient(client -> {
            try { observe(); }
            catch (ReflectiveOperationException | java.io.IOException failure) { throw new AssertionError(failure); }
        });
        try (var world = context.worldBuilder().create()) {
            context.runOnClient(client -> {
                try {
                    client.player.setPosition(.5, 64.5, .5);
                    for (int pattern = 0; pattern < 4; pattern++) {
                        observePlayer(client, false, pattern); observePlayer(client, true, pattern);
                    }
                    SkinLayersReferenceGpu.report();
                    if (!playerDifferences.isEmpty()) throw new AssertionError("Player geometry differs in " + playerDifferences.size() + " cases");
                }
                catch (ReflectiveOperationException | java.io.IOException failure) { throw new AssertionError(failure); }
            });
        }
    }

    private static void observe() throws ReflectiveOperationException, java.io.IOException {
        if (!FabricLoader.getInstance().isModLoaded("skinlayers3d"))
            throw new AssertionError("Run the reference fixture with the isolated Modrinth JAR");
        Class<?> api = Class.forName("dev.tr7zw.skinlayers.api.SkinLayersAPI");
        Class<?> meshType = Class.forName("dev.tr7zw.skinlayers.api.Mesh");
        Class<?> helperType = Class.forName("dev.tr7zw.skinlayers.api.MeshHelper");
        Class<?> shapeType = Class.forName("dev.tr7zw.skinlayers.api.Shape");
        Class<?> offsetType = Class.forName("dev.tr7zw.skinlayers.api.OffsetProvider");
        Object helper = api.getMethod("getMeshHelper").invoke(null);
        Method create = helperType.getMethod("create3DMesh", NativeImage.class,
                int.class, int.class, int.class, int.class, int.class, boolean.class, float.class, boolean.class);
        Method render = meshType.getMethod("render", ModelPart.class, MatrixStack.class, VertexConsumer.class,
                int.class, int.class, int.class);
        Method offset = offsetType.getMethod("applyOffset", MatrixStack.class, meshType);
        Path directory = Path.of(System.getProperty("phaze.skins.referenceDir"));
        Files.createDirectories(directory);
        List<Object> observations = new ArrayList<>();
        int differences = 0;
        String[] shapes = {"HEAD", "BODY", "ARMS", "ARMS_SLIM", "LEGS"};
        String[] offsets = {"HEAD", "BODY", "RIGHT_ARM", "RIGHT_ARM_SLIM", "RIGHT_LEG"};
        int[][] uv = {{32, 0}, {16, 32}, {40, 32}, {40, 32}, {0, 32}};
        for (int part = 0; part < shapes.length; part++) {
            Object shape = shapeType.getField(shapes[part]).get(null);
            Object dimensions = shapeType.getMethod("dimensions").invoke(shape);
            int w = (int) dimensions.getClass().getMethod("width").invoke(dimensions);
            int h = (int) dimensions.getClass().getMethod("height").invoke(dimensions);
            int d = (int) dimensions.getClass().getMethod("depth").invoke(dimensions);
            float yOffset = (float) shapeType.getMethod("yOffsetMagicValue").invoke(shape);
            System.out.println("Reference shape " + shapes[part] + ": " + dimensions + "; yOffset=" + yOffset);
            for (int pattern = 0; pattern < 21; pattern++) for (boolean pivot : new boolean[]{false, true}) {
                try (NativeImage image = new NativeImage(64, 64, true)) {
                    image.fillRect(0, 0, 64, 64, 0);
                    int u = uv[part][0], v = uv[part][1];
                    int[][] faces = {{u + d, v + d}, {u + d + w + d, v + d}, {u, v + d},
                            {u + d + w, v + d}, {u + d, v}, {u + d + w, v}};
                    if (pattern < 6) image.setColorArgb(faces[pattern][0] + 1, faces[pattern][1] + 1, 0xFFFFFFFF);
                    else if (pattern < 9) image.fillRect(0, 0, 64, 64, pattern == 6 ? 0xFFFFFFFF : pattern == 7 ? 0x7FFFFFFF : 0x01FFFFFF);
                    else if (pattern < 12) image.setColorArgb(faces[0][0] + 1, faces[0][1] + 1,
                            (pattern == 9 ? 127 : pattern == 10 ? 254 : 1) << 24 | 0xFFFFFF);
                    else if (pattern == 12 || pattern == 13) {
                        image.setColorArgb(faces[0][0] + 1, faces[0][1] + 1, -1);
                        image.setColorArgb(faces[0][0] + 2, faces[0][1] + 1, pattern == 12 ? -1 : 0x7FFFFFFF);
                    } else if (pattern == 20) {
                        int[] levels = {0, 1, 14, 127, 254, 255};
                        for (int yy = 0; yy < 64; yy++) for (int xx = 0; xx < 64; xx++)
                            image.setColorArgb(xx, yy, levels[Math.floorMod(xx * 73428767 ^ yy * 912931, levels.length)] << 24 | 0xFFFFFF);
                    } else if (pattern == 19) {
                        // Empty skin is a positive control for fallback and zero geometry.
                    } else if (pattern >= 17) {
                        image.setColorArgb(faces[0][0], faces[0][1], -1);
                        if (pattern == 18) image.setColorArgb(faces[2][0] + d - 1, faces[2][1], -1);
                    } else for (int yy = 0; yy < 64; yy++) for (int xx = 0; xx < 64; xx++) {
                        int alpha = pattern == 14 ? ((xx + yy) % 2 == 0 ? 255 : 0)
                                : pattern == 15 ? ((xx + yy) % 2 == 0 ? 255 : 127)
                                : (((xx * 73428767 ^ yy * 912931) & 7) < 3 ? 255 : 0);
                        image.setColorArgb(xx, yy, alpha << 24 | 0xFFFFFF);
                    }
                    Object mesh = create.invoke(helper, image, w, h, d, u, v, pivot, yOffset, false);
                    byte[] alpha = new byte[4096];
                    for (int yy = 0; yy < 64; yy++) for (int xx = 0; xx < 64; xx++)
                        alpha[yy * 64 + xx] = (byte) (image.getColorArgb(xx, yy) >>> 24);
                    ThreeDSkinsMesh own = SkinLayerGeometry.build(alpha, w, h, d, -w / 2f,
                            (pivot ? 0 : -h) + yOffset, -d / 2f, u, v);
                    MatrixStack identityScale = new MatrixStack();
                    identityScale.scale(1f / 16, 1f / 16, 1f / 16);
                    Recorder actual = new Recorder(), expected = new Recorder();
                    own.render(identityScale.peek(), actual, 15728880, 655360, -1);
                    render.invoke(mesh, null, new MatrixStack(), expected, 15728880, 655360, -1);
                    boolean same = signature(actual.vertices).equals(signature(expected.vertices));
                    if (!same) differences++;
                    if (!same) System.out.println("REFERENCE DIFFERENCE " + shapes[part] + "/" + pattern + "/" + pivot
                            + " expected=" + expected.vertices.size() + " actual=" + actual.vertices.size());
                    if (part == 0 && pattern == 0 && !pivot) {
                        for (int observationMode = 0; observationMode < 3; observationMode++) {
                            Object probe = create.invoke(helper, image, w, h, d, u, v, pivot, yOffset, observationMode == 0);
                            if (observationMode == 2) meshType.getMethod("setPosition", float.class, float.class, float.class)
                                    .invoke(probe, 0f, 0f, 0f);
                            Recorder raw = new Recorder();
                            render.invoke(probe, null, new MatrixStack(), raw, 15728880, 655360, -1);
                            Files.writeString(directory.resolve("raw-" + observationMode + ".json"), new GsonBuilder().create().toJson(raw.vertices));
                        }
                    }
                    MatrixStack matrices = new MatrixStack();
                    offset.invoke(offsetType.getField(offsets[part]).get(null), matrices, mesh);
                    Recorder recorder = new Recorder();
                    render.invoke(mesh, new ModelPart(List.of(), Map.of()), matrices, recorder, 15728880, 655360, -1);
                    Map<String, Object> observation = new LinkedHashMap<>();
                    observation.put("shape", shapes[part]); observation.put("pivot", pivot);
                    observation.put("pattern", pattern); observation.put("vertices", recorder.vertices);
                    observation.put("sameRaw", same); observation.put("raw", expected.vertices); observation.put("own", actual.vertices);
                    observations.add(observation);
                    System.out.println("Reference " + shapes[part] + " pattern=" + pattern + " pivot=" + pivot
                            + " vertices=" + recorder.vertices.size() + " first="
                            + (recorder.vertices.isEmpty() ? "empty" : java.util.Arrays.toString(recorder.vertices.getFirst())));
                }
            }
        }
        Files.writeString(directory.resolve("api-observations.json"), new GsonBuilder().create().toJson(observations));
        System.out.println("Skin Layers black-box API observations saved: " + observations.size());
        if (differences != 0) throw new AssertionError("Reference geometry differs in " + differences + " cases");
    }

    private static List<String> signature(List<float[]> vertices) {
        return vertices.stream().map(vertex -> {
            StringBuilder result = new StringBuilder();
            for (float coordinate : vertex) result.append(Math.round(coordinate * 1_000_000)).append(',');
            return result.toString();
        }).sorted().toList();
    }

    private static void observePlayer(MinecraftClient client, boolean slim, int pattern) throws ReflectiveOperationException, java.io.IOException {
        Identifier skin = Identifier.of("phaze", "tests/skinlayers-reference-" + pattern + ".png");
        NativeImage image;
        try (var input = client.getResourceManager().getResource(skin).orElseThrow().getInputStream()) {
            image = NativeImage.read(input);
        }
        ThreeDSkinsVoxelizer.capture(skin, image);
        var baked = ThreeDSkinsVoxelizer.get(skin);
        client.getTextureManager().registerTexture(skin, new NativeImageBackedTexture(() -> "reference fixture", image));
        AssetInfo.TextureAsset asset = new AssetInfo.TextureAsset() {
            @Override public Identifier id() { return skin; }
            @Override public Identifier texturePath() { return skin; }
        };
        OtherClientPlayerEntity player = new OtherClientPlayerEntity(client.world,
                new GameProfile(java.util.UUID.nameUUIDFromBytes((skin.toString() + slim).getBytes(java.nio.charset.StandardCharsets.UTF_8)), "SkinFixture")) {
            @Override public SkinTextures getSkin() { return new SkinTextures(asset, null, null, slim ? PlayerSkinType.SLIM : PlayerSkinType.WIDE, false); }
        };
        player.setPosition(client.player.getX(), client.player.getY(), client.player.getZ());
        var renderer = client.getEntityRenderDispatcher().getPlayerRenderer(player);
        var state = renderer.createRenderState();
        renderer.updateRenderState(player, state, 1);
        renderer.render(state, new MatrixStack(), new net.minecraft.client.render.command.OrderedRenderCommandQueueImpl(),
                new net.minecraft.client.render.state.CameraRenderState());
        Object provider = Class.forName("dev.tr7zw.skinlayers.api.SkinLayersAPI").getMethod("getMeshProvider").invoke(null);
        Object data = Class.forName("dev.tr7zw.skinlayers.api.MeshProvider")
                .getMethod("getPlayerMesh", net.minecraft.client.network.AbstractClientPlayerEntity.class).invoke(provider, player);
        Class<?> dataType = Class.forName("dev.tr7zw.skinlayers.api.PlayerData");
        Class<?> meshType = Class.forName("dev.tr7zw.skinlayers.api.Mesh");
        Class<?> offsetType = Class.forName("dev.tr7zw.skinlayers.api.OffsetProvider");
        String suffix = slim ? "_SLIM" : "";
        String[] names = {"Head", "Torso", "RightArm", "LeftArm", "RightLeg", "LeftLeg", "RightArm", "LeftArm", "Head"};
        String[] offsets = {"HEAD", "BODY", "RIGHT_ARM" + suffix, "LEFT_ARM" + suffix, "RIGHT_LEG", "LEFT_LEG",
                "FIRSTPERSON_RIGHT_ARM" + suffix, "FIRSTPERSON_LEFT_ARM" + suffix, "SKULL"};
        List<Object> results = new ArrayList<>();
        Object[] cpuReference = new Object[6];
        ThreeDSkinsMesh[] cpuProduction = new ThreeDSkinsMesh[6];
        MatrixStack[] cpuMatrices = new MatrixStack[12];
        int cpuVertices = 0;
        for (int part = 0; part < names.length; part++) {
            Object mesh = dataType.getMethod("get" + names[part] + "Mesh").invoke(data);
            if (mesh == null) throw new AssertionError("Reference player mesh missing " + names[part]);
            Recorder raw = new Recorder();
            meshType.getMethod("render", ModelPart.class, MatrixStack.class, VertexConsumer.class, int.class, int.class, int.class)
                    .invoke(mesh, null, new MatrixStack(), raw, 15728880, 655360, -1);
            MatrixStack matrices = new MatrixStack();
            offsetType.getMethod("applyOffset", MatrixStack.class, meshType)
                    .invoke(offsetType.getField(offsets[part]).get(null), matrices, mesh);
            Recorder rawAfter = new Recorder();
            meshType.getMethod("render", ModelPart.class, MatrixStack.class, VertexConsumer.class, int.class, int.class, int.class)
                    .invoke(mesh, null, new MatrixStack(), rawAfter, 15728880, 655360, -1);
            Recorder recorder = new Recorder();
            meshType.getMethod("render", ModelPart.class, MatrixStack.class, VertexConsumer.class, int.class, int.class, int.class)
                    .invoke(mesh, null, matrices, recorder, 15728880, 655360, -1);
            ThreeDSkinsMesh ownMesh = switch (part) {
                case 0, 8 -> baked.hat;
                case 1 -> baked.jacket;
                case 2, 6 -> slim ? baked.rightSleeveSlim : baked.rightSleeveWide;
                case 3, 7 -> slim ? baked.leftSleeveSlim : baked.leftSleeveWide;
                case 4 -> baked.rightPants;
                default -> baked.leftPants;
            };
            MatrixStack ownMatrices = new MatrixStack();
            int kind = part == 8 ? SkinLayerPose.SKULL : part >= 6 ? part - 4 : Math.min(part, 4);
            SkinLayerPose.apply(ownMatrices, kind, slim, part == 6 || part == 7);
            Recorder own = new Recorder();
            ownMesh.render(ownMatrices.peek(), own, 15728880, 655360, -1);
            if (part < 6) {
                cpuReference[part] = mesh; cpuProduction[part] = ownMesh;
                cpuMatrices[part] = matrices; cpuMatrices[6 + part] = ownMatrices;
                cpuVertices += recorder.vertices.size();
            }
            if (!near(own.vertices, recorder.vertices)) {
                Files.writeString(Path.of(System.getProperty("phaze.skins.referenceDir"), "player-difference.json"),
                        new GsonBuilder().create().toJson(Map.of("expected", recorder.vertices, "actual", own.vertices)));
                String difference = "Player reference differs: " + pattern + "/" + slim + "/" + offsets[part]
                        + " expected=" + recorder.vertices.size() + " actual=" + own.vertices.size();
                playerDifferences.add(difference); System.out.println(difference);
            }
            SkinLayersReferenceGpu.compare(skin, pattern + "/" + slim + "/" + offsets[part], recorder.vertices, own.vertices);
            MatrixStack probe = new MatrixStack();
            probe.translate(1.23, -2.57, 3.19);
            probe.multiply(new org.joml.Quaternionf().rotationXYZ(.37f, .81f, -.23f));
            MatrixStack ownProbe = new MatrixStack();
            ownProbe.peek().copy(probe.peek());
            SkinLayerPose.apply(ownProbe, kind, slim, part == 6 || part == 7);
            offsetType.getMethod("applyOffset", MatrixStack.class, meshType)
                    .invoke(offsetType.getField(offsets[part]).get(null), probe, mesh);
            Recorder probeOutput = new Recorder();
            meshType.getMethod("render", ModelPart.class, MatrixStack.class, VertexConsumer.class, int.class, int.class, int.class)
                    .invoke(mesh, null, probe, probeOutput, 15728880, 655360, -1);
            Recorder ownProbeOutput = new Recorder();
            ownMesh.render(ownProbe.peek(), ownProbeOutput, 15728880, 655360, -1);
            if (!near(ownProbeOutput.vertices, probeOutput.vertices))
                throw new AssertionError("Rotated public reference differs: " + pattern + "/" + slim + "/" + offsets[part]);
            SkinLayersReferenceGpu.compare(skin, pattern + "/" + slim + "/" + offsets[part] + "-rotated",
                    probeOutput.vertices, ownProbeOutput.vertices);
            results.add(Map.of("part", offsets[part], "vertices", recorder.vertices, "raw", raw.vertices,
                    "rawAfter", rawAfter.vertices, "matrix", matrices.peek().getPositionMatrix().get(new float[16]),
                    "normalMatrix", matrices.peek().getNormalMatrix().get(new float[9]),
                    "probeMatrix", probe.peek().getPositionMatrix().get(new float[16]), "probe", probeOutput.vertices,
                    "ownProbeMatrix", ownProbe.peek().getPositionMatrix().get(new float[16])));
            System.out.println("Reference player " + names[part] + " vertices=" + recorder.vertices.size());
        }
        SkinLayersExternalCpu.compare(pattern + "/" + slim, meshType, cpuReference, cpuMatrices, cpuProduction, cpuVertices);
        Files.writeString(Path.of(System.getProperty("phaze.skins.referenceDir"), "player-observations-" + pattern + (slim ? "-slim" : "") + ".json"),
                new GsonBuilder().create().toJson(results));
        var runtime = SkinLayersRuntimeCapture.scenarios(client, player, skin);
        if (pattern > 0) for (var scenario : runtime.entrySet()) {
            String name = scenario.getKey();
            int vertices = scenario.getValue().stream().mapToInt(draw -> draw.vertices().size()).sum();
            int flatLimit = name.startsWith("head-item-") && name.endsWith("-true") ? 96 : 48;
            if ((name.startsWith("head-item-") || name.startsWith("head-block-0-")) && vertices <= flatLimit)
                throw new AssertionError("Reference 3D head positive control missing: " + pattern + "/" + slim + "/" + name);
        }
        Files.writeString(Path.of(System.getProperty("phaze.skins.referenceDir"), "runtime-" + pattern + "-" + slim + ".json"),
                new GsonBuilder().create().toJson(runtime));
        runtime.forEach((name, draws) -> System.out.println("Reference runtime " + pattern + "/" + slim + "/" + name
                + " vertices=" + draws.stream().mapToInt(draw -> draw.vertices().size()).sum()));
        client.getTextureManager().destroyTexture(skin);
    }

    static boolean near(List<float[]> actual, List<float[]> expected) {
        if (actual.size() != expected.size()) return false;
        Map<String, List<float[]>> buckets = new java.util.HashMap<>();
        for (float[] vertex : expected) {
            String key = attributeKey(vertex);
            buckets.computeIfAbsent(key, ignored -> new ArrayList<>()).add(vertex);
        }
        for (float[] vertex : actual) {
            String key = attributeKey(vertex);
            List<float[]> candidates = buckets.get(key);
            if (candidates == null) return false;
            boolean matched = false;
            for (int i = 0; i < candidates.size(); i++) {
                float[] candidate = candidates.get(i);
                if (Math.abs(candidate[0] - vertex[0]) <= .000001f && Math.abs(candidate[1] - vertex[1]) <= .000001f
                        && Math.abs(candidate[2] - vertex[2]) <= .000001f) {
                    candidates.remove(i); matched = true; break;
                }
            }
            if (!matched) return false;
        }
        return true;
    }

    private static String attributeKey(float[] vertex) {
        float[] attributes = java.util.Arrays.copyOfRange(vertex, 3, vertex.length);
        // IEEE signed zero has equal numeric value and identical shader behavior.
        for (int i = 0; i < attributes.length; i++) if (attributes[i] == 0) attributes[i] = 0;
        return java.util.Arrays.toString(attributes);
    }

    private static final class Recorder implements VertexConsumer {
        private final List<float[]> vertices = new ArrayList<>();
        private float x, y, z, u, v;
        @Override public VertexConsumer vertex(float x, float y, float z) { this.x=x; this.y=y; this.z=z; return this; }
        @Override public VertexConsumer texture(float u, float v) { this.u=u; this.v=v; return this; }
        @Override public VertexConsumer normal(float nx, float ny, float nz) { vertices.add(new float[]{x,y,z,u,v,nx,ny,nz}); return this; }
        @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer color(int argb) { return this; }
        @Override public VertexConsumer overlay(int u, int v) { return this; }
        @Override public VertexConsumer light(int u, int v) { return this; }
        @Override public VertexConsumer lineWidth(float width) { return this; }
    }
}
