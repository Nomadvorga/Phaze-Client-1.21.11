package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class BlockbenchModelAnimationChecks {
    private static final Path MODELS = Path.of("src/main/resources/assets/phaze/cosmetics/models");
    private static final CosmeticsPhysics.Pose NO_PHYSICS = new CosmeticsPhysics.Pose(0, 0);
    private static int assertions;

    public static void main(String[] args) throws Exception {
        screenSpaceLod();
        transparentUv();
        enclosedFaces();
        immutableBatchSharing();
        var catalog = CosmeticsCatalog.entries();
        require(catalog.size() == 239 && catalog.stream().map(CosmeticsCatalog.Definition::id).distinct().count() == catalog.size(),
                "all 239 cosmetics have distinct IDs");
        require(catalog.stream().map(CosmeticsCatalog.Definition::fileName).distinct().count() == catalog.size(),
                "catalog entries use distinct model files");
        for (var definition : catalog) require(Files.isRegularFile(MODELS.resolve(definition.fileName())),
                "missing bundled cosmetic " + definition.id());
        for (var category : CosmeticsCatalog.Category.values()) require(catalog.stream().anyMatch(d -> d.category() == category),
                "empty category " + category);
        int count = 0;
        try (var files = Files.list(MODELS)) {
            for (Path path : files.filter(file -> file.toString().endsWith(".bbmodel")).toList()) {
                JsonObject source = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                BlockbenchAnimation animations = BlockbenchAnimation.read(source);
                BlockbenchWingModel model = geometry(source, animations);
                fixedMounts(model, path);
                if (animations.clips().containsKey("walk")) movementBlend(model, animations, path);
                if (animations.clips().containsKey("tuck")) {
                    if (catalog.stream().anyMatch(d -> d.fileName().equals(path.getFileName().toString())
                            && d.type() == CosmeticsState.CosmeticType.JACKET)) jacketHem(model, animations);
                    else backpackHinge(geometry(source, animations, CosmeticsState.CosmeticType.BACK));
                }
                for (var clip : animations.clips().values()) {
                    for (String uuid : clip.bones().keySet()) {
                        require(findParents(model, "animatedBatchesByTexture", uuid) != null,
                                path + " world batches retain animated bone " + uuid);
                        require(findParents(model, "staticBatchesByTexture", uuid) != null,
                                path + " catalog batches retain animated bone " + uuid);
                    }
                }
                if (path.getFileName().toString().equals("angel.bbmodel")) haloMoves(model);
                if (path.getFileName().toString().equals("frog.bbmodel")) blinkScales(model);
                if (path.getFileName().toString().equals("angel_wings.bbmodel")) wingClipsMove(model);
                if (source.has("phaze")) limbLoops(model, source, animations, path);
                if (List.of("frog.bbmodel", "gold_crown.bbmodel", "angel.bbmodel").contains(path.getFileName().toString())) {
                    headwearClearance(model, geometry(source, animations, CosmeticsState.CosmeticType.HAT));
                }
                sharedPoses(model, animations);
                count++;
            }
        }
        require(count == CosmeticsCatalog.entries().size(), "complete geometry catalog checked");
        System.out.println("Blockbench model integration: " + assertions + " checks passed across " + count + " models");
    }

    private static void screenSpaceLod() {
        Matrix4f normal = new Matrix4f().perspective((float) Math.toRadians(70), 16.0F / 9, .05F, 1000);
        Matrix4f zoom = new Matrix4f().perspective((float) Math.toRadians(20), 16.0F / 9, .05F, 1000);
        double baseScale = scale(normal, 1280, 720), zoomScale = scale(zoom, 1280, 720);
        require(Math.abs(baseScale - 1) < .00001, "720p/70 degree reference projection");
        require(zoomScale > 3.9, "a modified projection automatically restores quality without a mod API");
        require(Math.abs(scale(normal, 2560, 1440) - 2) < .00001, "physical framebuffer pixels determine quality at 1440p");
        require(scale(new Matrix4f().scaling(3, 1, 1).mul(normal), 1280, 720) > 2.9,
                "horizontal projection magnification is respected");
        require(Double.isInfinite(scale(new Matrix4f(), 1280, 720)), "orthographic UI keeps full quality");
        require(Double.isInfinite(CosmeticsLod.projectionScale(Float.NaN, 1, -1, 0, 1280, 720)), "invalid projection keeps detail");
        double distance = CosmeticsLod.effectiveDistanceSq(45, baseScale);
        double zoomDistance = CosmeticsLod.effectiveDistanceSq(45, zoomScale);
        require(CosmeticsLod.detailThreshold(distance) > CosmeticsLod.detailBucket(.03F), "subpixel geometry can be skipped");
        require(CosmeticsLod.detailThreshold(zoomDistance) == 0, "zoom restores every detail immediately");
        require(CosmeticsLod.detailThreshold(CosmeticsLod.effectiveDistanceSq(3, baseScale)) == 0, "camera inside cosmetic preserves detail");
        require(CosmeticsLod.detailBucket(.031F) >= .031F && CosmeticsLod.detailBucket(.131F) == 0, "buckets round up and preserve large cubes");
        for (float size = .001F; size < .126F; size += .001F) {
            float bucket = CosmeticsLod.detailBucket(size);
            require(bucket == 0 || bucket >= size, "LOD cannot remove a cube larger than its declared diameter");
            if (bucket > 0) {
                int encoded = 1;
                float current = .015625F;
                while (current < bucket) { current *= 2; encoded++; }
                float decoded = Math.scalb(1.0F, encoded - 7);
                require(decoded == bucket, "GPU packed LOD has exactly the original detail size");
                require(!(decoded < bucket) && decoded < Math.nextUp(bucket), "GPU retains geometry at the LOD boundary");
            }
        }
        require(CosmeticsLod.animationTime(zoomDistance, .123456) == .123456, "zoom restores continuous animation");
        require(CosmeticsLod.animationTime(distance, .123456) == 1.0D / 15, "small distant players share quantized phases");
    }

    private static double scale(Matrix4f projection, int width, int height) {
        return CosmeticsLod.projectionScale(projection.m00(), projection.m11(), projection.m23(), projection.m33(), width, height);
    }

    private static void transparentUv() {
        var pixels = new java.util.BitSet(256);
        float[] uv = {4, 4, 8, 8};
        require(BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, uv), "empty UV rect is removed");
        pixels.set(6 * 16 + 6);
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, uv), "one nonzero-alpha pixel preserves the complete face");
        pixels.clear(); pixels.set(5 * 16 + 3);
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, uv), "linear-filter neighbor preserves the face");
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, new float[]{8, 8, 4, 4}), "mirrored UVs retain their filter border");
        pixels.clear(); pixels.set(10 * 16 + 10);
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 8, 8, uv), "scaled texture pixels use physical PNG dimensions");
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, new float[]{-1, 0, 2, 2}), "out-of-range UVs remain conservative");
        pixels.clear(); pixels.set(4 * 16 + 4);
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, new float[]{4, 4, 4, 4}), "constant UV samples remain visible");
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, new float[]{Float.NaN, 0, 1, 1}), "invalid UVs are never silently culled");
        require(!BlockbenchWingModel.isTransparentUv(pixels, 16, 16, 16, 16, new float[]{0, 4, 1, 5}), "texture edge wrapping cannot erase visible filtered pixels");
    }

    private static void immutableBatchSharing() throws Exception {
        Method share = BlockbenchWingModel.class.getDeclaredMethod("shareIdenticalBatches", List.class, List.class);
        share.setAccessible(true);
        var constructor = Class.forName(BlockbenchWingModel.class.getName() + "$GeometryBatch")
                .getDeclaredConstructor(List.class, float.class, float[].class);
        constructor.setAccessible(true);
        float[] firstVertices = {1, 2, 3}, secondVertices = {4, 5, 6};
        var first = constructor.newInstance(List.of(), .03F, firstVertices);
        var second = constructor.newInstance(List.of(), .06F, secondVertices);
        var original = List.of(List.of(first, second));
        var identical = List.of(List.of(
                constructor.newInstance(List.of(), .03F, firstVertices.clone()),
                constructor.newInstance(List.of(), .06F, secondVertices.clone())));
        require(share.invoke(null, original, identical) == original, "identical catalog and world meshes share the complete immutable list");
        var changed = constructor.newInstance(List.of(), .06F, new float[]{4, 5, 7});
        var partial = List.of(List.of(identical.getFirst().getFirst(), changed));
        List<?> result = (List<?>) share.invoke(null, original, partial);
        List<?> shared = (List<?>) result.getFirst();
        require(shared.getFirst() == first, "identical arrays remain shared in a partly different mesh");
        require(shared.get(1) == changed, "different static transforms retain their own geometry");
        var differentLod = constructor.newInstance(List.of(), .1F, firstVertices.clone());
        List<?> lod = (List<?>) share.invoke(null, original, List.of(List.of(differentLod)));
        require(((List<?>) lod.getFirst()).getFirst() == differentLod, "sharing cannot change a batch's detail threshold");
    }

    private static void sharedPoses(BlockbenchWingModel model, BlockbenchAnimation animations) throws Exception {
        Method bake = BlockbenchWingModel.class.getDeclaredMethod("sharedGeometry",
                Class.forName(BlockbenchWingModel.class.getName() + "$GeometryBatch"));
        bake.setAccessible(true);
        Method prepare = BlockbenchWingModel.class.getDeclaredMethod("preparePose", CosmeticsPhysics.Pose.class);
        prepare.setAccessible(true);
        Method chain = BlockbenchWingModel.class.getDeclaredMethod("groupChain", List.class, CosmeticsPhysics.Pose.class);
        chain.setAccessible(true);
        Method normal = BlockbenchWingModel.class.getDeclaredMethod("groupNormal", List.class, Matrix4f.class);
        normal.setAccessible(true);
        for (String clip : animations.clips().keySet()) {
            double[] phases = {.1875, .2, 4.0D / 15, .1875};
            for (double time : phases) {
                model.animate(clip, time);
                prepare.invoke(model, NO_PHYSICS);
                for (Object texture : (List<?>) field(model, "staticBatchesByTexture")) for (Object batch : (List<?>) texture) {
                    List<?> parents = (List<?>) field(batch, "parents");
                    if (parents.isEmpty()) continue;
                    float[] source = (float[]) field(batch, "vertices");
                    Matrix4f transform = new Matrix4f((Matrix4f) chain.invoke(model, parents, NO_PHYSICS));
                    var cachedNormal = (org.joml.Matrix3f) normal.invoke(model, parents, transform);
                    require(cachedNormal.equals(transform.normal(new org.joml.Matrix3f()), .00001F),
                            "GPU normal cache keeps inverse transpose for every animation phase");
                    require(cachedNormal == normal.invoke(model, parents, transform), "bone normal reuses its matrix storage");
                    float[] result = (float[]) bake.invoke(model, batch);
                    if (result == null) result = (float[]) bake.invoke(model, batch);
                    long builds = ((Number) field(model, "sharedPoseBuilds")).longValue();
                    require(result == bake.invoke(model, batch), "identical pose reuses its vertex array");
                    require(((Number) field(model, "sharedPoseBuilds")).longValue() == builds, "second player performs no pose bake");
                    require(result.length == source.length, "shared pose preserves every quad");
                    var normalMatrix = transform.normal(new org.joml.Matrix3f());
                    for (int quad = 0; quad < source.length; quad += 23) {
                        for (int vertex = 0; vertex < 20; vertex += 5) {
                            int offset = quad + vertex;
                            Vector3f expected = transform.transformPosition(source[offset], source[offset + 1], source[offset + 2], new Vector3f());
                            require(expected.distance(result[offset], result[offset + 1], result[offset + 2]) < .00001F,
                                    "shared posed vertex matches individual bone transforms");
                            require(result[offset + 3] == source[offset + 3] && result[offset + 4] == source[offset + 4], "pose cache preserves UVs");
                        }
                        Vector3f expectedNormal = normalMatrix.transform(source[quad + 20], source[quad + 21], source[quad + 22], new Vector3f()).normalize();
                        require(expectedNormal.distance(result[quad + 20], result[quad + 21], result[quad + 22]) < .00001F,
                                "nonuniform scale preserves inverse-transpose normals");
                    }
                }
                prepare.invoke(model, new CosmeticsPhysics.Pose(3, 4));
                prepare.invoke(model, NO_PHYSICS);
            }
        }
    }

    private static void enclosedFaces() throws Exception {
        Class<?> cubeType = Class.forName(BlockbenchWingModel.class.getName() + "$Cube");
        Class<?> specType = Class.forName(BlockbenchWingModel.class.getName() + "$FaceSpec");
        var read = cubeType.getDeclaredMethod("read", JsonObject.class, Map.class); read.setAccessible(true);
        var enclosed = BlockbenchWingModel.class.getDeclaredMethod("enclosesFace", cubeType, cubeType, specType); enclosed.setAccessible(true);
        Field specsField = BlockbenchWingModel.class.getDeclaredField("FACE_SPECS"); specsField.setAccessible(true);
        Object[] specs = (Object[]) specsField.get(null);
        Object cube = testCube(read, new float[]{0, 0, 0}, new float[]{1, 1, 1});
        Object outer = testCube(read, new float[]{-1, -1, -1}, new float[]{2, 2, 2});
        for (Object spec : specs) {
            require((boolean) enclosed.invoke(null, cube, outer, spec), "fully enclosed face can be removed");
            require(!(boolean) enclosed.invoke(null, cube, cube, spec), "coincident surface must remain");
        }
        Object adjacent = testCube(read, new float[]{1, 0, 0}, new float[]{2, 1, 1});
        require((boolean) enclosed.invoke(null, cube, adjacent, specs[3]), "adjacent solid covers complete east face");
        require(!(boolean) enclosed.invoke(null, cube, adjacent, specs[2]), "opposite outer face remains");
        Object partial = testCube(read, new float[]{1, .01F, 0}, new float[]{2, 1, 1});
        require(!(boolean) enclosed.invoke(null, cube, partial, specs[3]), "partial coverage cannot remove a whole face");
        Object gap = testCube(read, new float[]{1.00001F, 0, 0}, new float[]{2, 1, 1});
        require(!(boolean) enclosed.invoke(null, cube, gap, specs[3]), "a gap, however small, preserves the face");
    }

    private static Object testCube(Method read, float[] from, float[] to) throws Exception {
        JsonObject cube = new JsonObject(); cube.addProperty("type", "cube");
        JsonArray a = new JsonArray(), b = new JsonArray();
        for (float value : from) a.add(value);
        for (float value : to) b.add(value);
        cube.add("from", a); cube.add("to", b);
        cube.add("faces", JsonParser.parseString("{\"east\":{\"uv\":[1,1,2,2],\"texture\":0}}"));
        return read.invoke(null, cube, Map.of("0", 0));
    }

    private static void haloMoves(BlockbenchWingModel model) throws Exception {
        String uuid = "63135ecd-3504-429a-a202-baba4c8753df";
        for (String batches : List.of("animatedBatchesByTexture", "staticBatchesByTexture")) {
            List<?> parents = findParents(model, batches, uuid);
            Vector3f first = firstVertex(model, batches, uuid);
            Vector3f rest = pose(model, parents, "idle", 0).transformPosition(new Vector3f(first));
            Vector3f moved = pose(model, parents, "idle", 0.5).transformPosition(new Vector3f(first));
            near(rest.x, moved.x, "halo x stays attached in " + batches);
            near(rest.y + 0.4F / 16, moved.y, "real halo vertex moves by authored 0.4 pixels in " + batches);
            near(rest.z, moved.z, "halo z stays attached in " + batches);
        }
    }

    private static void limbLoops(BlockbenchWingModel model, JsonObject source,
                                   BlockbenchAnimation animations, Path file) throws Exception {
        var clip = animations.select("idle");
        require(clip.length() > 0 && Double.isFinite(clip.length()), "finite decorative animation period");
        Map<?, ?> markers = (Map<?, ?>) field(model, "markerPaths");
        for (JsonElement marker : source.getAsJsonObject("phaze").getAsJsonArray("attachment_markers")) {
            String name = marker.getAsString();
            List<?> path = (List<?>) markers.get(name);
            require(path != null && path.size() == 1, "independent limb attachment " + name);
            Object root = path.getFirst();
            float x = ((Number) field(root, "ox")).floatValue();
            if (name.contains("arm") || name.contains("leg")) {
                near(Math.abs(x), name.contains("arm") ? 5 : 1.9F, "vanilla limb pivot x");
                near(((Number) field(root, "oy")).floatValue(), name.contains("arm") ? 22 : 12, "vanilla limb pivot y");
                require(name.startsWith("right") ? x > 0 : x < 0, "anatomical attachment side");
            } else if ("body_attachment".equals(name)) {
                near(x, 0, "torso attachment x");
                near(((Number) field(root, "oy")).floatValue(), 24, "torso attachment y");
            } else if ("back_attachment".equals(name)) {
                near(x, 0, "back attachment x");
                float height = ((Number) field(root, "oy")).floatValue();
                require(height == 0 || height >= 18 && height <= 22, "local or upper-back attachment");
                if (height != 0) {
                    Vector3f pivot = (Vector3f) field(model, "attachmentPivot");
                    near(height, pivot.y, "renderer honors the fitted back height");
                    near(((Number) field(root, "oz")).floatValue(), pivot.z, "renderer honors the fitted back depth");
                }
            } else if ("head_attachment".equals(name)) {
                near(x, 0, "head attachment x");
                float height = ((Number) field(root, "oy")).floatValue();
                require(height == 0 || height == 32, "local or player-space crown of head");
            } else {
                near(x, 0, "origin-local attachment x");
                near(((Number) field(root, "oy")).floatValue(), 0, "origin-local attachment y");
            }
        }
        for (String batches : List.of("animatedBatchesByTexture", "staticBatchesByTexture")) {
            for (Object texture : (List<?>) field(model, batches)) for (Object batch : (List<?>) texture) {
                List<?> parents = (List<?>) field(batch, "parents");
                long roots = parents.stream().filter(parent -> {
                    try { return ((String) field(parent, "name")).endsWith("_attachment"); }
                    catch (Exception error) { throw new RuntimeException(error); }
                }).count();
                require(roots == 1, "each mesh batch retains exactly its own limb attachment");
                Matrix4f start = new Matrix4f(pose(model, parents, "idle", .1875));
                require(start.equals(pose(model, parents, "idle", 1000 * clip.length() + .1875), .00001F), "no drift after thousand loops");
                require(new Matrix4f(pose(model, parents, "idle", 0)).equals(
                        pose(model, parents, "idle", clip.length() - 0.000001), .001F), file + ": pose closes at the loop seam for " + field(parents.getLast(), "name"));
            }
        }
    }

    private static void movementBlend(BlockbenchWingModel model, BlockbenchAnimation animations, Path file) throws Exception {
        boolean changed = false;
        double t = .174;
        var markers = (Map<?, ?>) field(model, "markerPaths");
        for (var marker : markers.entrySet()) {
            if (!marker.getKey().toString().endsWith("_attachment")) continue;
            List<?> path = (List<?>) marker.getValue();
            Matrix4f rest = new Matrix4f(pose(model, path, "idle", t));
            model.animateMovement(t, 1);
            require(rest.equals(playerPose(model, path, NO_PHYSICS), .00001F), file + " walk moved " + marker.getKey());
        }
        for (String id : animations.clips().get("walk").bones().keySet()) {
            List<?> parents = findParents(model, "staticBatchesByTexture", id);
            Matrix4f idle = new Matrix4f(pose(model, parents, "idle", t));
            model.animateMovement(t, 1);
            Matrix4f walking = new Matrix4f(playerPose(model, parents, NO_PHYSICS));
            if (idle.equals(walking, .0001F)) continue;
            changed = true;
            model.animateMovement(t, .5F);
            Matrix4f mixed = playerPose(model, parents, NO_PHYSICS);
            require(!mixed.equals(idle, .00001F) && !mixed.equals(walking, .00001F), file + " blends between idle and walk");
            model.animate("idle", t);
            require(idle.equals(playerPose(model, parents, NO_PHYSICS), .00001F), file + " preview resets the walk state");
        }
        require(changed, file + " has a distinct walking pose");
        if (file.endsWith("jingle_bell_anklet_boots.bbmodel")) {
            var bell = (List<?>) markers.get("right_toe_bell");
            model.animateStride(t, 1, 0);
            Matrix4f first = new Matrix4f(playerPose(model, bell, NO_PHYSICS));
            model.animateStride(t, 1, (float) (Math.PI / 2 / .6662));
            Matrix4f swing = new Matrix4f(playerPose(model, bell, NO_PHYSICS));
            require(!first.equals(swing, .001F), "the bell follows step phase even at equal elapsed times");
            model.animateStride(11, 1, (float) (Math.PI / 2 / .6662));
            require(swing.equals(playerPose(model, bell, NO_PHYSICS), .00001F), "at full stride bells stay in phase with the leg");
        }
    }

    private static void jacketHem(BlockbenchWingModel model, BlockbenchAnimation animations) throws Exception {
        var markers = (Map<?, ?>) field(model, "markerPaths");
        for (String id : animations.clips().get("tuck").bones().keySet()) {
            List<?> hem = findParents(model, "staticBatchesByTexture", id);
            Matrix4f lifted = new Matrix4f(pose(model, hem, "tuck", 1));
            model.animateJacket(.25, 1, 0, false);
            Matrix4f stepping = new Matrix4f(playerPose(model, hem, NO_PHYSICS));
            model.animateJacket(.25, 1, 0, true);
            require(lifted.equals(playerPose(model, hem, NO_PHYSICS), .00001F) && !lifted.equals(stepping, .001F), "crouch lifts the hem");
            for (String marker : List.of("body_attachment", "left_arm_attachment", "right_arm_attachment")) {
                require(new Matrix4f().equals(playerPose(model, (List<?>) markers.get(marker), NO_PHYSICS), .00001F), "crouch preserves " + marker);
            }
        }
    }

    private static void backpackHinge(BlockbenchWingModel model) throws Exception {
        var markers = (Map<?, ?>) field(model, "markerPaths");
        List<?> mount = (List<?>) markers.get("fixed_harness");
        List<?> load = (List<?>) markers.get("load_hinge");
        Matrix4f harness = new Matrix4f(pose(model, mount, "idle", .3));
        Matrix4f rest = new Matrix4f(pose(model, load, "idle", .3));
        for (float speed : new float[]{0, .5F, 1}) {
            for (int frame = 0; frame < 120; frame++) {
                model.animateMovement(frame / 30.0, speed);
                require(harness.equals(playerPose(model, mount, NO_PHYSICS), .00001F), "backpack straps stay on the torso");
                require(rest.equals(playerPose(model, load, NO_PHYSICS), .00001F), "pack stays against the torso");
            }
        }
    }

    private static void blinkScales(BlockbenchWingModel model) throws Exception {
        String uuid = "dddd3db6-c8cf-4926-a8cd-f3823b7ba587";
        for (String batches : List.of("animatedBatchesByTexture", "staticBatchesByTexture")) {
            List<?> parents = findParents(model, batches, uuid);
            Object eye = parents.getLast();
            float pivotY = ((Number) field(eye, "oy")).floatValue() / 16;
            Vector3f first = firstVertex(model, batches, uuid);
            Vector3f open = pose(model, parents, "idle", 0).transformPosition(new Vector3f(first));
            Vector3f closed = pose(model, parents, "idle", 1.48).transformPosition(new Vector3f(first));
            near(open.x, closed.x, "blink leaves real vertex width intact in " + batches);
            near(pivotY + (open.y - pivotY) * 0.1F, closed.y, "real eye scales around its parsed pivot in " + batches);
            near(open.z, closed.z, "blink leaves real vertex depth intact in " + batches);
        }
    }

    private static void wingClipsMove(BlockbenchWingModel model) throws Exception {
        String uuid = "34f6c83e-07de-4ee1-a17b-3f04a3f1f782";
        List<?> hinge = (List<?>) ((Map<?, ?>) field(model, "markerPaths")).get("wing_r");
        Object joint = hinge.getLast();
        require(uuid.equals(field(joint, "uuid")), "original right angel wing hinge");
        Vector3f pivot = new Vector3f((float) field(joint, "ox"), (float) field(joint, "oy"), (float) field(joint, "oz")).div(16);
        for (String target : List.of("flap", "glide", "fold")) {
            Matrix4f expected = new Matrix4f(pose(model, hinge, target, target.equals("fold") ? 1 : .3));
            Matrix4f resting = new Matrix4f(pose(model, hinge, "idle", .3));
            for (float weight : new float[]{1, 0, .5F, 0, 1}) {
                var physics = new CosmeticsPhysics.Pose(0, 0, target.equals("flap") ? weight : 0,
                        target.equals("glide") ? weight : 0, target.equals("fold") ? weight : 0);
                Matrix4f mixed = playerPose(model, hinge, physics);
                require(mixed.transformPosition(new Vector3f(pivot)).distance(pivot) < 1e-5F, "wing hinge stays fixed during " + target);
                require(mixed.equals(expected, .00001F) == (weight == 1), target + " uses its authored pose at full weight");
                require(mixed.equals(resting, .00001F) == (weight == 0), "same-time players retain independent wing states");
            }
        }
        for (String batches : List.of("animatedBatchesByTexture", "staticBatchesByTexture")) {
            List<?> parents = findParents(model, batches, uuid);
            Vector3f first = firstVertex(model, batches, uuid);
            Vector3f idle = pose(model, parents, "idle", 0).transformPosition(new Vector3f(first));
            Vector3f flap = pose(model, parents, "flap", 0).transformPosition(new Vector3f(first));
            Vector3f glide = pose(model, parents, "glide", 0).transformPosition(new Vector3f(first));
            require(idle.distance(flap) > 0.001F, "flap selects a distinct authored vertex pose in " + batches);
            require(idle.distance(glide) > 0.001F, "glide selects a distinct authored vertex pose in " + batches);
            Matrix4f held = new Matrix4f(pose(model, parents, "fold", 100));
            require(held.equals(pose(model, parents, "fold", 1), 0.00001F), "fold holds in actual pose chain");
            Matrix4f firstLoop = new Matrix4f(pose(model, parents, "idle", 0.1875));
            require(firstLoop.equals(pose(model, parents, "idle", 3.1875), 0.00001F), "loop repeats in actual pose chain");
        }
    }

    private static Matrix4f playerPose(BlockbenchWingModel model, List<?> path, CosmeticsPhysics.Pose physics) throws Exception {
        Method prepare = BlockbenchWingModel.class.getDeclaredMethod("preparePose", CosmeticsPhysics.Pose.class);
        prepare.setAccessible(true);
        prepare.invoke(model, physics);
        Method chain = BlockbenchWingModel.class.getDeclaredMethod("groupChain", List.class, CosmeticsPhysics.Pose.class);
        chain.setAccessible(true);
        return (Matrix4f) chain.invoke(model, path, physics);
    }

    private static void fixedMounts(BlockbenchWingModel model, Path file) throws Exception {
        Map<?, ?> markers = (Map<?, ?>) field(model, "markerPaths");
        var turn = new CosmeticsPhysics.Pose(11, -8, .4F, .2F, .3F);
        for (var entry : markers.entrySet()) {
            String name = (String) entry.getKey();
            if (!name.endsWith("_attachment") && !name.equals("base") && !name.endsWith("_torso_group")
                    && !name.startsWith("sleeve_grp_")) continue;
            List<?> path = (List<?>) entry.getValue();
            Matrix4f rest = new Matrix4f();
            for (Object bone : path) {
                Method apply = bone.getClass().getDeclaredMethod("applyStatic", Matrix4f.class);
                apply.setAccessible(true);
                apply.invoke(bone, rest);
            }
            for (int frame = 0; frame <= 40; frame++) {
                model.animate("idle", frame * .1);
                require(rest.equals(playerPose(model, path, turn), .00001F), file + " / " + name + " moved relative to its attachment");
            }
        }
    }

    private static Matrix4f pose(BlockbenchWingModel model, List<?> parents, String clip, double time) throws Exception {
        model.animate(clip, time);
        return playerPose(model, parents, NO_PHYSICS);
    }

    private static List<?> findParents(BlockbenchWingModel model, String field, String uuid) throws Exception {
        for (Object texture : (List<?>) field(model, field)) {
            for (Object batch : (List<?>) texture) {
                List<?> parents = (List<?>) field(batch, "parents");
                for (Object transform : parents) if (uuid.equals(field(transform, "uuid"))) return parents;
            }
        }
        return null;
    }

    private static Vector3f firstVertex(BlockbenchWingModel model, String field, String uuid) throws Exception {
        for (Object texture : (List<?>) field(model, field)) {
            for (Object batch : (List<?>) texture) {
                List<?> parents = (List<?>) field(batch, "parents");
                if (!parents.isEmpty() && uuid.equals(field(parents.getLast(), "uuid"))) {
                    float[] data = (float[]) field(batch, "vertices");
                    return new Vector3f(data[0], data[1], data[2]);
                }
            }
        }
        throw new AssertionError("No direct geometry for bone " + uuid);
    }

    private static Object field(Object object, String name) throws Exception {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static void headwearClearance(BlockbenchWingModel original, BlockbenchWingModel headwear) throws Exception {
        for (String batches : List.of("animatedBatchesByTexture", "staticBatchesByTexture")) {
            List<?> beforeTextures = (List<?>) field(original, batches);
            List<?> afterTextures = (List<?>) field(headwear, batches);
            float largestDelta = 0;
            for (int texture = 0; texture < beforeTextures.size(); texture++) {
                List<?> beforeBatches = (List<?>) beforeTextures.get(texture);
                List<?> afterBatches = (List<?>) afterTextures.get(texture);
                require(beforeBatches.size() == afterBatches.size(), "clearance preserves geometry batches");
                for (int batch = 0; batch < beforeBatches.size(); batch++) {
                    float[] before = (float[]) field(beforeBatches.get(batch), "vertices");
                    float[] after = (float[]) field(afterBatches.get(batch), "vertices");
                    require(before.length == after.length, "clearance preserves mesh complexity");
                    for (int quad = 0; quad < before.length; quad += 23) {
                        for (int vertex = 0; vertex < 4; vertex++) {
                            int offset = quad + vertex * 5;
                            for (int axis = 0; axis < 3; axis++) {
                                float delta = Math.abs(after[offset + axis] - before[offset + axis]);
                                require(Float.isFinite(delta) && delta < 0.002F, "headwear clearance stays subpixel");
                                largestDelta = Math.max(largestDelta, delta);
                            }
                            require(before[offset + 3] == after[offset + 3] && before[offset + 4] == after[offset + 4],
                                    "clearance preserves original texture coordinates");
                        }
                    }
                }
            }
            require(largestDelta > 0.0001F, "headwear and head accessories receive actual geometric clearance");
        }
    }

    private static BlockbenchWingModel geometry(JsonObject source, BlockbenchAnimation animations) throws Exception {
        return geometry(source, animations, CosmeticsState.CosmeticType.WING);
    }

    private static BlockbenchWingModel geometry(JsonObject source, BlockbenchAnimation animations,
                                                CosmeticsState.CosmeticType type) throws Exception {
        Class<?> textureClass = Class.forName(BlockbenchWingModel.class.getName() + "$Texture");
        Constructor<?> textureConstructor = textureClass.getDeclaredConstructors()[0];
        textureConstructor.setAccessible(true);
        List<Object> textures = new ArrayList<>();
        Map<String, Integer> indices = new HashMap<>();
        for (JsonElement element : source.getAsJsonArray("textures")) {
            JsonObject texture = element.getAsJsonObject();
            int index = textures.size();
            String uuid = texture.get("uuid").getAsString();
            int id = texture.has("id") ? texture.get("id").getAsInt() : index;
            String pngSource = texture.get("source").getAsString();
            byte[] png = java.util.Base64.getDecoder().decode(pngSource.substring(pngSource.indexOf(',') + 1));
            var header = java.nio.ByteBuffer.wrap(png);
            int width = texture.has("width") ? texture.get("width").getAsInt() : header.getInt(16);
            int height = texture.has("height") ? texture.get("height").getAsInt() : header.getInt(20);
            String name = texture.has("name") ? texture.get("name").getAsString() : "";
            textures.add(textureConstructor.newInstance(id, uuid, width, height, null,
                    name.endsWith("_emissive.png"), name.endsWith("_translucent.png") || name.endsWith("_translucent_emissive.png")));
            indices.put(Integer.toString(index), index);
            indices.put(Integer.toString(id), index);
            indices.put(uuid, index);
        }
        Class<?> cubeClass = Class.forName(BlockbenchWingModel.class.getName() + "$Cube");
        Method read = cubeClass.getDeclaredMethod("read", JsonObject.class, Map.class);
        read.setAccessible(true);
        List<Object> cubes = new ArrayList<>();
        Map<String, Object> cubesByUuid = new HashMap<>();
        for (JsonElement element : source.getAsJsonArray("elements")) {
            JsonObject cubeSource = element.getAsJsonObject();
            Object cube = read.invoke(null, cubeSource, indices);
            if (cube == null) continue;
            cubes.add(cube);
            cubesByUuid.put(cubeSource.get("uuid").getAsString(), cube);
        }
        Method definitions = BlockbenchWingModel.class.getDeclaredMethod("readGroupDefinitions", JsonArray.class);
        definitions.setAccessible(true);
        Object groups = definitions.invoke(null, source.getAsJsonArray("groups"));
        Map<String, Object> paths = new HashMap<>();
        Method assign = BlockbenchWingModel.class.getDeclaredMethod("assignParentTransforms", JsonElement.class,
                List.class, Map.class, Map.class, Map.class);
        assign.setAccessible(true);
        for (JsonElement node : source.getAsJsonArray("outliner")) {
            assign.invoke(null, node, List.of(), cubesByUuid, groups, paths);
        }
        Constructor<BlockbenchWingModel> constructor = BlockbenchWingModel.class.getDeclaredConstructor(List.class,
                List.class, Map.class, String.class, CosmeticsState.CosmeticType.class, BlockbenchAnimation.class);
        constructor.setAccessible(true);
        return constructor.newInstance(cubes, textures, paths, "", type, animations);
    }

    private static void near(float expected, float actual, String message) {
        require(Float.isFinite(actual) && Math.abs(expected - actual) < 0.0001F,
                message + ": expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
