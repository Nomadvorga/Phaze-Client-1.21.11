package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.texture.NativeImage;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import vorga.phazeclient.implement.cosmetics.BlockbenchWingModel.Bounds;
import vorga.phazeclient.implement.cosmetics.BlockbenchWingModel.GeometryBatch;
import vorga.phazeclient.implement.cosmetics.BlockbenchWingModel.Texture;

/** Decode and bake once on the model worker. No render system or GPU calls here. */
final class BlockbenchGeometry {
    private BlockbenchGeometry() { }
    static final float PIXEL = 1.0F / 16.0F;
    private static final float HEADWEAR_INFLATION_PIXELS = 0.01F;
    static final int BAKED_QUAD_STRIDE = 23;
    private static final FaceSpec[] FACE_SPECS = {
            new FaceSpec("north", new float[]{1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1, 0}, 0, 0, -1),
            new FaceSpec("south", new float[]{0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1}, 0, 0, 1),
            new FaceSpec("west", new float[]{0, 0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0}, -1, 0, 0),
            new FaceSpec("east", new float[]{1, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1}, 1, 0, 0),
            new FaceSpec("up", new float[]{0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0}, 0, 1, 0),
            new FaceSpec("down", new float[]{0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 1}, 0, -1, 0)
    };

    static List<List<GeometryBatch>> shareIdenticalBatches(
            List<List<GeometryBatch>> original, List<List<GeometryBatch>> candidate) {
        List<List<GeometryBatch>> result = new ArrayList<>(candidate.size());
        boolean allShared = true;
        for (int texture = 0; texture < candidate.size(); texture++) {
            List<GeometryBatch> source = original.get(texture);
            Map<BatchKey, GeometryBatch> byKey = new HashMap<>();
            for (GeometryBatch batch : source) byKey.put(new BatchKey(batch.parents(), batch.detailSize()), batch);
            List<GeometryBatch> shared = new ArrayList<>(candidate.get(texture).size());
            for (GeometryBatch batch : candidate.get(texture)) {
                GeometryBatch same = byKey.get(new BatchKey(batch.parents(), batch.detailSize()));
                shared.add(same != null && Arrays.equals(same.vertices(), batch.vertices()) ? same : batch);
            }
            boolean identical = shared.size() == source.size();
            for (int batch = 0; identical && batch < shared.size(); batch++) identical = shared.get(batch) == source.get(batch);
            result.add(identical ? source : List.copyOf(shared));
            allShared &= identical;
        }
        return allShared ? original : List.copyOf(result);
    }

    static BlockbenchWingModel load(Path file, String textureVariant,
                                    CosmeticsState.CosmeticType type,
                                    String attachmentGroup) throws IOException {
        if (!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bbmodel")) {
            throw new IOException("Cosmetics must be Blockbench .bbmodel files");
        }
        JsonObject source = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        BlockbenchAnimation animations = BlockbenchAnimation.read(source);
        for (String warning : animations.warnings()) {
            org.slf4j.LoggerFactory.getLogger("PhazeCosmetics").warn(
                    "Unsupported Blockbench animation in {}: {}", file.getFileName(), warning);
        }
        List<Texture> textures = readTextures(source.getAsJsonArray("textures"), type == CosmeticsState.CosmeticType.TRAIL);
        if (textures.isEmpty()) {
            throw new IOException("Blockbench model has no embedded PNG texture");
        }

        try {
            return buildModel(source, textures, attachmentGroup, type, animations);
        } catch (IOException | RuntimeException | Error error) {
            closeDecodedTextures(textures);
            throw error;
        }
    }

    static BlockbenchWingModel buildModel(JsonObject source, List<Texture> textures,
                                                   String attachmentGroup, CosmeticsState.CosmeticType type,
                                                   BlockbenchAnimation animations) throws IOException {
        Map<String, Integer> textureIndices = new HashMap<>();
        for (int index = 0; index < textures.size(); index++) {
            Texture texture = textures.get(index);
            textureIndices.put(Integer.toString(index), index);
            textureIndices.put(texture.uuid, index);
            textureIndices.put(Integer.toString(texture.fileId), index);
        }

        List<Cube> cubes = new ArrayList<>();
        Map<String, Cube> cubesByUuid = new HashMap<>();
        JsonArray elements = source.getAsJsonArray("elements");
        if (elements != null) {
            for (JsonElement element : elements) {
                if (!element.isJsonObject()) continue;
                JsonObject object = element.getAsJsonObject();
                Cube cube = Cube.read(object, textureIndices);
                if (cube == null) continue;
                cubes.add(cube);
                String uuid = string(object, "uuid");
                if (!uuid.isEmpty()) cubesByUuid.put(uuid, cube);
            }
        }
        if (cubes.isEmpty()) {
            throw new IOException("Blockbench model has no textured cubes");
        }

        Map<String, Transform> definitions = readGroupDefinitions(source.getAsJsonArray("groups"));
        Map<String, List<Transform>> markerPaths = new HashMap<>();
        JsonArray outliner = source.getAsJsonArray("outliner");
        if (outliner != null) {
            for (JsonElement node : outliner) {
                assignParentTransforms(node, List.of(), cubesByUuid, definitions, markerPaths);
            }
        }
        return new BlockbenchWingModel(cubes, textures, markerPaths,
                attachmentGroup, type, animations);
    }

    private static List<Texture> readTextures(JsonArray source, boolean trail) throws IOException {
        List<Texture> result = new ArrayList<>();
        if (source == null) return result;
        int fallbackId = 0;
        try {
            for (JsonElement element : source) {
                if (!element.isJsonObject()) continue;
                JsonObject object = element.getAsJsonObject();
                String data = string(object, "source");
                String uuid = string(object, "uuid");
                if (uuid.isEmpty() || !data.startsWith("data:image/png;base64,")) continue;
                byte[] png;
                try {
                    png = java.util.Base64.getDecoder().decode(data.substring(data.indexOf(',') + 1));
                } catch (IllegalArgumentException malformed) {
                    throw new IOException("Invalid embedded Blockbench PNG", malformed);
                }
                NativeImage image = NativeImage.read(new ByteArrayInputStream(png));
                try {
                    String renderMode = string(object, "render_mode");
                    String textureName = string(object, "name");
                    boolean emissive = textureName.endsWith("_emissive.png")
                            || "emissive".equalsIgnoreCase(renderMode)
                            || "additive".equalsIgnoreCase(renderMode);
                    result.add(new Texture(
                            integer(object, "id", fallbackId++), uuid,
                            integer(object, "width", image.getWidth()),
                            integer(object, "height", image.getHeight()), image,
                            emissive, trail || textureName.endsWith("_translucent.png")
                    ));
                } catch (RuntimeException | Error error) {
                    image.close();
                    throw error;
                }
            }
            return result;
        } catch (IOException | RuntimeException | Error error) {
            closeDecodedTextures(result);
            if (error instanceof Error fatal) throw fatal;
            if (error instanceof IOException io) throw io;
            throw new IOException("Could not decode embedded Blockbench texture", error);
        }
    }

    static void closeDecodedTextures(List<Texture> textures) {
        for (Texture texture : textures) {
            if (texture.image != null) {
                texture.image.close();
                texture.image = null;
            }
        }
    }

    private static Map<String, Transform> readGroupDefinitions(JsonArray groups) {
        Map<String, Transform> definitions = new HashMap<>();
        if (groups == null) return definitions;
        for (JsonElement element : groups) {
            if (!element.isJsonObject()) continue;
            JsonObject group = element.getAsJsonObject();
            String uuid = string(group, "uuid");
            if (uuid.isEmpty()) continue;
            float[] origin = numbersOrDefault(group.getAsJsonArray("origin"), 3, 0.0F);
            float[] rotation = numbersOrDefault(group.getAsJsonArray("rotation"), 3, 0.0F);
            definitions.put(uuid, new Transform(uuid, string(group, "name"),
                    origin[0], origin[1], origin[2],
                    rotation[0], rotation[1], rotation[2], 0));
        }
        return definitions;
    }

    private static void assignParentTransforms(JsonElement node,
                                               List<Transform> parents,
                                               Map<String, Cube> cubesByUuid,
                                               Map<String, Transform> definitions,
                                               Map<String, List<Transform>> markerPaths) {
        if (node.isJsonPrimitive()) {
            Cube cube = cubesByUuid.get(node.getAsString());
            if (cube != null) cube.parents = List.copyOf(parents);
            return;
        }
        if (!node.isJsonObject()) return;
        JsonObject group = node.getAsJsonObject();
        String uuid = string(group, "uuid");
        Transform transform = definitions.get(uuid);
        if (transform == null && group.has("origin")) {
            float[] origin = numbersOrDefault(group.getAsJsonArray("origin"), 3, 0.0F);
            float[] rotation = numbersOrDefault(group.getAsJsonArray("rotation"), 3, 0.0F);
            transform = new Transform(uuid, string(group, "name"),
                    origin[0], origin[1], origin[2],
                    rotation[0], rotation[1], rotation[2], 0);
        }
        List<Transform> nestedParents = parents;
        if (transform != null) {
            transform = transform.atDepth(parents.size());
            nestedParents = new ArrayList<>(parents.size() + 1);
            nestedParents.addAll(parents);
            nestedParents.add(transform);
            if (!transform.name.isBlank()) {
                markerPaths.put(transform.name.toLowerCase(Locale.ROOT), List.copyOf(nestedParents));
            }
        }
        JsonArray children = group.getAsJsonArray("children");
        if (children != null) {
            for (JsonElement child : children) {
                assignParentTransforms(child, nestedParents, cubesByUuid, definitions, markerPaths);
            }
        }
    }

    static Vector3f findAttachmentPivot(Map<String, List<Transform>> paths,
                                                String requestedGroup,
                                                CosmeticsState.CosmeticType type,
                                                Bounds bounds,
                                                List<Cube> cubes) {
        if (requestedGroup != null && !requestedGroup.isBlank()) {
            List<Transform> requested = paths.get(requestedGroup.toLowerCase(Locale.ROOT));
            if (requested != null && !requested.isEmpty()) return groupPivotInModelSpace(requested);
        }

        if (type == CosmeticsState.CosmeticType.WING) {
            Transform explicit = firstRootMatching(paths, "back_attachment");
            if (explicit != null && !nearZero(explicit.ox, explicit.oy, explicit.oz)) {
                return new Vector3f(explicit.ox, explicit.oy, explicit.oz);
            }
            Vector3f paired = pairedWingPivot(paths);
            if (paired != null) return paired;
            if (explicit != null && looksLikePlayerSpace(bounds)) {
                Vector3f central = centralGeometryPivot(cubes, bounds);
                if (central != null) return central;
            }
        } else {
            for (String preferred : new String[]{"head_attachment", "head", "base"}) {
                Transform root = firstRootMatching(paths, preferred);
                if (root != null) return new Vector3f(root.ox, root.oy, root.oz);
            }
        }
        return new Vector3f(bounds.centerX() / PIXEL, bounds.centerY() / PIXEL, bounds.centerZ() / PIXEL);
    }

    private static Vector3f centralGeometryPivot(List<Cube> cubes, Bounds bounds) {
        float centralBand = Math.min(0.5F, Math.max(0.18F, bounds.width() * 0.12F));
        List<Float> ys = new ArrayList<>();
        List<Float> zs = new ArrayList<>();
        for (Cube cube : cubes) {
            Matrix4f transform = new Matrix4f();
            for (Transform parent : cube.parents) parent.applyStatic(transform);
            transform.mul(cube.localTransform());
            Vector3f center = transform.transformPosition(new Vector3f(
                    (cube.x1 + cube.x2) * 0.5F * PIXEL,
                    (cube.y1 + cube.y2) * 0.5F * PIXEL,
                    (cube.z1 + cube.z2) * 0.5F * PIXEL
            ));
            if (Math.abs(center.x - bounds.centerX()) > centralBand) continue;
            ys.add(center.y / PIXEL);
            zs.add(center.z / PIXEL);
        }
        if (ys.isEmpty()) return null;
        return new Vector3f(bounds.centerX() / PIXEL, median(ys), median(zs));
    }

    private static float median(List<Float> values) {
        values.sort(Float::compare);
        int middle = values.size() / 2;
        return (values.size() & 1) == 0
                ? (values.get(middle - 1) + values.get(middle)) * 0.5F
                : values.get(middle);
    }

    private static Transform firstRootMatching(Map<String, List<Transform>> paths, String fragment) {
        for (Map.Entry<String, List<Transform>> entry : paths.entrySet()) {
            if (entry.getValue().size() == 1 && entry.getKey().contains(fragment)) {
                return entry.getValue().getFirst();
            }
        }
        return null;
    }

    private static Vector3f pairedWingPivot(Map<String, List<Transform>> paths) {
        Transform left = null;
        Transform right = null;
        for (Map.Entry<String, List<Transform>> entry : paths.entrySet()) {
            if (entry.getValue().size() != 1 || !entry.getKey().contains("wing")) continue;
            String name = entry.getKey();
            if (name.contains("left") || name.endsWith("_l") || name.endsWith(".l")) {
                left = entry.getValue().getFirst();
            } else if (name.contains("right") || name.endsWith("_r") || name.endsWith(".r")) {
                right = entry.getValue().getFirst();
            }
        }
        if (left == null || right == null) return null;
        return new Vector3f((left.ox + right.ox) * 0.5F,
                (left.oy + right.oy) * 0.5F,
                (left.oz + right.oz) * 0.5F);
    }

    private static boolean nearZero(float x, float y, float z) {
        return Math.abs(x) < 0.001F && Math.abs(y) < 0.001F && Math.abs(z) < 0.001F;
    }

    private static boolean looksLikePlayerSpace(Bounds bounds) {
        return bounds.minY() > 8.0F * PIXEL || bounds.maxY() > 16.0F * PIXEL;
    }

    static Vector3f groupPivotInModelSpace(List<Transform> path) {
        Matrix4f parentTransform = new Matrix4f();
        for (int index = 0; index < path.size() - 1; index++) {
            path.get(index).applyStatic(parentTransform);
        }
        Transform group = path.getLast();
        return parentTransform.transformPosition(new Vector3f(
                group.ox * PIXEL, group.oy * PIXEL, group.oz * PIXEL
        )).mul(1.0F / PIXEL);
    }

    record Layers(List<List<GeometryBatch>> animated, List<List<GeometryBatch>> fixed) { }

    static Layers bake(List<Cube> cubes, List<Texture> textures, BlockbenchAnimation animations,
                       CosmeticsState.CosmeticType type) {
        float inflation = type == CosmeticsState.CosmeticType.HAT ? HEADWEAR_INFLATION_PIXELS : 0.0F;
        removeEnclosedFaces(cubes, textures, animations);
        var animatedBatchesByTexture = buildGeometryBatches(cubes, textures, false, animations, inflation);
        boolean hasAnimatedGroups = cubes.stream()
                .flatMap(cube -> cube.parents.stream())
                .anyMatch(transform -> transform.depthFlex() != 0.0F);
        var staticBatchesByTexture = hasAnimatedGroups
                ? shareIdenticalBatches(animatedBatchesByTexture,
                        buildGeometryBatches(cubes, textures, true, animations, inflation))
                : animatedBatchesByTexture;
        return new Layers(animatedBatchesByTexture, staticBatchesByTexture);
    }

    record TrailAtlas(Texture texture, List<GeometryBatch> batches) { }

    /** Face UVs have already been normalized. Pack physical PNG rectangles, not logical UV units. */
    static TrailAtlas trailAtlas(List<Texture> textures, List<List<GeometryBatch>> layers) {
        int width = 0;
        int height = 0;
        for (Texture texture : textures) {
            width = Math.addExact(width, texture.image.getWidth());
            height = Math.max(height, texture.image.getHeight());
        }
        NativeImage atlas = new NativeImage(width, height, false);
        boolean transferred = false;
        try {
            atlas.fillRect(0, 0, width, height, 0);
            List<GeometryBatch> combined = new ArrayList<>();
            int left = 0;
            for (int t = 0; t < textures.size(); t++) {
                Texture texture = textures.get(t);
                for (int y = 0; y < texture.image.getHeight(); y++) for (int x = 0; x < texture.image.getWidth(); x++)
                    atlas.setColorArgb(left + x, y, texture.image.getColorArgb(x, y));
                for (GeometryBatch part : layers.get(t)) {
                    float[] vertices = part.vertices().clone();
                    for (int q = 0; q < vertices.length; q += BAKED_QUAD_STRIDE) {
                        for (int v = q; v < q + 20; v += 5) {
                            vertices[v + 3] = (left + vertices[v + 3] * texture.image.getWidth()) / width;
                            vertices[v + 4] = vertices[v + 4] * texture.image.getHeight() / height;
                        }
                    }
                    combined.add(new GeometryBatch(part.parents(), part.detailSize(), vertices, texture.emissive));
                }
                left += texture.image.getWidth();
            }
            var result = new TrailAtlas(new Texture(-1, "trail_atlas", width, height, atlas, false, true),
                    List.copyOf(combined));
            transferred = true;
            return result;
        } finally {
            if (!transferred) atlas.close();
        }
    }

    private static boolean isFaceFullyTransparent(Texture texture, Face face) {
        NativeImage image = texture.image;
        if (image == null || texture.width <= 0 || texture.height <= 0) {
            return false;
        }
        if (texture.opaquePixels == null) {
            texture.opaquePixels = new java.util.BitSet(image.getWidth() * image.getHeight());
            texture.translucentPixels = new java.util.BitSet(image.getWidth() * image.getHeight());
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                int alpha = image.getColorArgb(x, y) >>> 24;
                if (alpha != 0) texture.opaquePixels.set(y * image.getWidth() + x);
                if (alpha != 255) texture.translucentPixels.set(y * image.getWidth() + x);
            }
        }
        return isTransparentUv(texture.opaquePixels, image.getWidth(), image.getHeight(),
                texture.width, texture.height, face.uv);
    }

    static boolean isTransparentUv(java.util.BitSet opaquePixels, int width, int height,
                                    int uvWidth, int uvHeight, float[] uv) {
        if (opaquePixels == null || width <= 0 || height <= 0 || uvWidth <= 0 || uvHeight <= 0) return false;
        float sx = (float) width / uvWidth;
        float sy = (float) height / uvHeight;
        float minX = Math.min(uv[0], uv[2]) * sx, maxX = Math.max(uv[0], uv[2]) * sx;
        float minY = Math.min(uv[1], uv[3]) * sy, maxY = Math.max(uv[1], uv[3]) * sy;
        if (!Float.isFinite(minX) || !Float.isFinite(maxX) || !Float.isFinite(minY) || !Float.isFinite(maxY)
                || minX < 0 || minY < 0 || maxX > width || maxY > height) return false;
        if (opaquePixels.isEmpty()) return true;
        if (minX < 1 || minY < 1 || maxX > width - 1 || maxY > height - 1) return false;
        int x0 = Math.max(0, (int) Math.floor(minX) - 1);
        int x1 = Math.min(width, (int) Math.ceil(maxX) + 1);
        int y0 = Math.max(0, (int) Math.floor(minY) - 1);
        int y1 = Math.min(height, (int) Math.ceil(maxY) + 1);
        if (x1 <= x0 || y1 <= y0) return false;
        for (int py = y0; py < y1; py++) {
            int first = opaquePixels.nextSetBit(py * width + x0);
            if (first >= 0 && first < py * width + x1) return false;
        }
        return true;
    }

    private static void removeEnclosedFaces(List<Cube> cubes, List<Texture> textures, BlockbenchAnimation animations) {
        Map<List<Transform>, List<Cube>> solidByChain = new HashMap<>();
        Map<Cube, Float> detailSizes = new java.util.IdentityHashMap<>();
        for (Cube cube : cubes) {
            detailSizes.put(cube, detailSize(cube, animations));
            if (cube.rx != 0 || cube.ry != 0 || cube.rz != 0 || cube.x2 <= cube.x1
                    || cube.y2 <= cube.y1 || cube.z2 <= cube.z1 || cube.faces.size() != 6) continue;
            boolean solid = true;
            for (FaceSpec spec : FACE_SPECS) {
                Face face = cube.faces.get(spec.name);
                if (face == null || face.textureIndex < 0 || face.textureIndex >= textures.size()) { solid = false; break; }
                Texture texture = textures.get(face.textureIndex);
                if (texture.translucent || texture.image == null) { solid = false; break; }
                isFaceFullyTransparent(texture, face);
                if (!isTransparentUv(texture.translucentPixels, texture.image.getWidth(), texture.image.getHeight(),
                        texture.width, texture.height, face.uv)) { solid = false; break; }
            }
            if (solid) solidByChain.computeIfAbsent(cube.parents, ignored -> new ArrayList<>()).add(cube);
        }
        for (Cube cube : cubes) {
            if (cube.rx != 0 || cube.ry != 0 || cube.rz != 0 || cube.x2 < cube.x1
                    || cube.y2 < cube.y1 || cube.z2 < cube.z1) continue;
            List<Cube> occluders = solidByChain.get(cube.parents);
            if (occluders == null) continue;
            for (int faceIndex = 0; faceIndex < FACE_SPECS.length; faceIndex++) {
                FaceSpec spec = FACE_SPECS[faceIndex];
                Face face = cube.faces.get(spec.name);
                if (face == null || face.textureIndex < 0 || face.textureIndex >= textures.size()
                        || textures.get(face.textureIndex).translucent) continue;
                float sourceDetail = detailSizes.get(cube);
                for (Cube solid : occluders) {
                    float occluderDetail = detailSizes.get(solid);
                    if (solid == cube || (occluderDetail > 0 && (sourceDetail == 0 || occluderDetail < sourceDetail))) continue;
                    if (enclosesFace(cube, solid, spec)) {
                        cube.hiddenFaces |= 1 << faceIndex;
                        break;
                    }
                }
            }
        }
    }

    private static boolean enclosesFace(Cube cube, Cube solid, FaceSpec face) {
        if (face.nx != 0) {
            float x = face.nx < 0 ? cube.x1 : cube.x2;
            return cube.y1 >= solid.y1 && cube.y2 <= solid.y2 && cube.z1 >= solid.z1 && cube.z2 <= solid.z2
                    && (face.nx < 0 ? solid.x1 < x && solid.x2 >= x : solid.x1 <= x && solid.x2 > x);
        }
        if (face.ny != 0) {
            float y = face.ny < 0 ? cube.y1 : cube.y2;
            return cube.x1 >= solid.x1 && cube.x2 <= solid.x2 && cube.z1 >= solid.z1 && cube.z2 <= solid.z2
                    && (face.ny < 0 ? solid.y1 < y && solid.y2 >= y : solid.y1 <= y && solid.y2 > y);
        }
        float z = face.nz < 0 ? cube.z1 : cube.z2;
        return cube.x1 >= solid.x1 && cube.x2 <= solid.x2 && cube.y1 >= solid.y1 && cube.y2 <= solid.y2
                && (face.nz < 0 ? solid.z1 < z && solid.z2 >= z : solid.z1 <= z && solid.z2 > z);
    }

    private static float detailSize(Cube cube, BlockbenchAnimation animations) {
        float dx = Math.abs(cube.x2 - cube.x1) + HEADWEAR_INFLATION_PIXELS * 2.0F;
        float dy = Math.abs(cube.y2 - cube.y1) + HEADWEAR_INFLATION_PIXELS * 2.0F;
        float dz = Math.abs(cube.z2 - cube.z1) + HEADWEAR_INFLATION_PIXELS * 2.0F;
        float diameter = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) * PIXEL;
        for (Transform parent : cube.parents) diameter *= animations.maximumScale(parent.uuid);
        return CosmeticsLod.detailBucket(diameter);
    }

    private static List<List<GeometryBatch>> buildGeometryBatches(
            List<Cube> cubes, List<Texture> textures, boolean flattenHierarchy,
            BlockbenchAnimation animations, float inflation) {
        List<Map<BatchKey, FloatBuilder>> buildersByTexture = new ArrayList<>(textures.size());
        for (int index = 0; index < textures.size(); index++) {
            buildersByTexture.add(new LinkedHashMap<>());
        }

        Vector3f vertex = new Vector3f();
        Vector3f normal = new Vector3f();
        for (Cube cube : cubes) {
            boolean hasDynamicParent = cube.parents.stream()
                    .anyMatch(transform -> transform.depthFlex() != 0.0F);
            boolean hasAuthoredAnimation = cube.parents.stream()
                     .anyMatch(transform -> animations.animates(transform.uuid));
            boolean limbAttachment = cube.parents.stream().anyMatch(transform -> transform.attachment());
            List<Transform> runtimeParents = !limbAttachment && !hasAuthoredAnimation && (flattenHierarchy || !hasDynamicParent)
                    ? List.of() : cube.parents;
            float detailSize = detailSize(cube, animations);
            Matrix4f local = new Matrix4f();
            if (runtimeParents.isEmpty()) {
                for (Transform parent : cube.parents) parent.applyStatic(local);
            }
            local.mul(cube.localTransform());
            Matrix3f normalTransform = local.get3x3(new Matrix3f());

            for (int faceIndex = 0; faceIndex < FACE_SPECS.length; faceIndex++) {
                if ((cube.hiddenFaces & (1 << faceIndex)) != 0) continue;
                FaceSpec spec = FACE_SPECS[faceIndex];
                Face face = cube.faces.get(spec.name);
                if (face == null || face.textureIndex < 0
                        || face.textureIndex >= textures.size()) continue;
                Texture texture = textures.get(face.textureIndex);
                if (texture.width <= 0 || texture.height <= 0) continue;
                if (isFaceFullyTransparent(texture, face)) continue;

                float detailBatch = texture.emissive ? 0.0F : detailSize;
                Map<BatchKey, FloatBuilder> textureBuilders =
                        buildersByTexture.get(face.textureIndex);
                FloatBuilder builder = textureBuilders.computeIfAbsent(
                        new BatchKey(runtimeParents, detailBatch), ignored -> new FloatBuilder());
                float u0 = face.uv[0] / texture.width;
                float v0 = face.uv[1] / texture.height;
                float u1 = face.uv[2] / texture.width;
                float v1 = face.uv[3] / texture.height;
                int uvShift = Math.floorMod(face.rotation / 90, 4);

                for (int vertexIndex = 0; vertexIndex < 4; vertexIndex++) {
                    int coordinates = vertexIndex * 3;
                    vertex.set((spec.vertices[coordinates] == 0.0F ? cube.x1 - inflation : cube.x2 + inflation) * PIXEL,
                            (spec.vertices[coordinates + 1] == 0.0F ? cube.y1 - inflation : cube.y2 + inflation) * PIXEL,
                            (spec.vertices[coordinates + 2] == 0.0F ? cube.z1 - inflation : cube.z2 + inflation) * PIXEL);
                    local.transformPosition(vertex);
                    int uvIndex = (vertexIndex - uvShift) & 3;
                    builder.add(vertex.x);
                    builder.add(vertex.y);
                    builder.add(vertex.z);
                    builder.add((uvIndex == 0 || uvIndex == 3) ? u0 : u1);
                    builder.add(uvIndex < 2 ? v1 : v0);
                }

                normal.set(spec.nx, spec.ny, spec.nz).mul(normalTransform).normalize();
                builder.add(normal.x);
                builder.add(normal.y);
                builder.add(normal.z);
            }
        }

        List<List<GeometryBatch>> result = new ArrayList<>(textures.size());
        for (int textureIndex = 0; textureIndex < textures.size(); textureIndex++) {
            List<GeometryBatch> textureBatches = new ArrayList<>();
            for (Map.Entry<BatchKey, FloatBuilder> entry
                    : buildersByTexture.get(textureIndex).entrySet()) {
                float[] data = entry.getValue().toArray();
                if (data.length > 0) {
                    textureBatches.add(new GeometryBatch(entry.getKey().parents, entry.getKey().detailSize, data));
                }
            }
            result.add(List.copyOf(textureBatches));
        }
        return List.copyOf(result);
    }

    static Bounds calculateBounds(List<Cube> cubes) {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (Cube cube : cubes) {
            Matrix4f transform = new Matrix4f();
            for (Transform parent : cube.parents) parent.applyStatic(transform);
            transform.mul(cube.localTransform());
            for (float x : new float[]{cube.x1, cube.x2}) {
                for (float y : new float[]{cube.y1, cube.y2}) {
                    for (float z : new float[]{cube.z1, cube.z2}) {
                        Vector3f point = transform.transformPosition(new Vector3f(x * PIXEL, y * PIXEL, z * PIXEL));
                        minX = Math.min(minX, point.x);
                        minY = Math.min(minY, point.y);
                        minZ = Math.min(minZ, point.z);
                        maxX = Math.max(maxX, point.x);
                        maxY = Math.max(maxY, point.y);
                        maxZ = Math.max(maxZ, point.z);
                    }
                }
            }
        }
        if (!Float.isFinite(minX)) return new Bounds(-0.5F, -0.5F, -0.5F, 0.5F, 0.5F, 0.5F);
        return new Bounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    static final class Cube {
        private final float x1, y1, z1, x2, y2, z2;
        private final float ox, oy, oz, rx, ry, rz;
        private final Map<String, Face> faces;
        private Matrix4f localTransform;
        List<Transform> parents = List.of();
        private int hiddenFaces;

        private Cube(float x1, float y1, float z1, float x2, float y2, float z2,
                     float ox, float oy, float oz, float rx, float ry, float rz,
                     Map<String, Face> faces) {
            this.x1 = x1; this.y1 = y1; this.z1 = z1;
            this.x2 = x2; this.y2 = y2; this.z2 = z2;
            this.ox = ox; this.oy = oy; this.oz = oz;
            this.rx = rx; this.ry = ry; this.rz = rz;
            this.faces = faces;
        }

        static Cube read(JsonObject object, Map<String, Integer> textureIndices) {
            if (!"cube".equalsIgnoreCase(string(object, "type"))) return null;
            float[] from = numbers(object.getAsJsonArray("from"), 3);
            float[] to = numbers(object.getAsJsonArray("to"), 3);
            if (from == null || to == null) return null;
            float[] origin = numbersOrDefault(object.getAsJsonArray("origin"), 3, 0.0F);
            float[] rotation = numbersOrDefault(object.getAsJsonArray("rotation"), 3, 0.0F);
            Map<String, Face> faces = new HashMap<>();
            JsonObject rawFaces = object.getAsJsonObject("faces");
            if (rawFaces != null) {
                for (Map.Entry<String, JsonElement> entry : rawFaces.entrySet()) {
                    if (!entry.getValue().isJsonObject()) continue;
                    JsonObject raw = entry.getValue().getAsJsonObject();
                    float[] uv = numbers(raw.getAsJsonArray("uv"), 4);
                    String textureKey = string(raw, "texture");
                    Integer texture = textureIndices.get(textureKey);
                    if (uv != null && texture != null && texture >= 0) {
                        faces.put(entry.getKey().toLowerCase(Locale.ROOT),
                                new Face(uv, texture, integer(raw, "rotation", 0)));
                    }
                }
            }
            return faces.isEmpty() ? null : new Cube(
                    from[0], from[1], from[2], to[0], to[1], to[2],
                    origin[0], origin[1], origin[2], rotation[0], rotation[1], rotation[2], faces);
        }

        private Matrix4f localTransform() {
            if (localTransform == null) {
                localTransform = new Matrix4f()
                        .translation(ox * PIXEL, oy * PIXEL, oz * PIXEL)
                        .rotateZ((float) Math.toRadians(rz))
                        .rotateY((float) Math.toRadians(ry))
                        .rotateX((float) Math.toRadians(rx))
                        .translate(-ox * PIXEL, -oy * PIXEL, -oz * PIXEL);
            }
            return localTransform;
        }
    }

    private record Face(float[] uv, int textureIndex, int rotation) { }

    private record FaceSpec(String name, float[] vertices, float nx, float ny, float nz) { }

    private record BatchKey(List<Transform> parents, float detailSize) { }

    private static final class FloatBuilder {
        private float[] values = new float[BAKED_QUAD_STRIDE * 16];
        private int size;

        void add(float value) {
            if (size == values.length) {
                values = java.util.Arrays.copyOf(values, values.length * 2);
            }
            values[size++] = value;
        }

        float[] toArray() {
            return java.util.Arrays.copyOf(values, size);
        }
    }

    record Transform(String uuid, String name,
                             float ox, float oy, float oz,
                             float rx, float ry, float rz, int depth) {
        Transform atDepth(int value) {
            return new Transform(uuid, name, ox, oy, oz, rx, ry, rz, value);
        }

        void applyStatic(Matrix4f matrix) {
            matrix.translate(ox * PIXEL, oy * PIXEL, oz * PIXEL)
                    .rotateZ((float) Math.toRadians(rz))
                    .rotateY((float) Math.toRadians(ry))
                    .rotateX((float) Math.toRadians(rx))
                    .translate(-ox * PIXEL, -oy * PIXEL, -oz * PIXEL);
        }

        boolean attachment() {
            String suffix = "_attachment";
            return name.regionMatches(true, name.length() - suffix.length(), suffix, 0, suffix.length());
        }

        float depthFlex() {
            return switch (depth) {
                case 0 -> 0.0F;
                case 1 -> 0.08F;
                case 2 -> 0.16F;
                case 3, 4 -> 0.20F;
                case 5 -> 0.16F;
                case 6 -> 0.10F;
                case 7 -> 0.06F;
                default -> 0.04F;
            };
        }

        float sideSign() {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.contains("left") || lower.endsWith("_l") || lower.contains("_l_") ? -1.0F : 1.0F;
        }
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive()
                ? object.get(key).getAsString() : "";
    }

    private static int integer(JsonObject object, String key, int fallback) {
        if (!object.has(key) || !object.get(key).isJsonPrimitive()) return fallback;
        try {
            return object.get(key).getAsInt();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static float[] numbers(JsonArray array, int expected) {
        if (array == null || array.size() != expected) return null;
        float[] values = new float[expected];
        for (int index = 0; index < expected; index++) values[index] = array.get(index).getAsFloat();
        return values;
    }

    private static float[] numbersOrDefault(JsonArray array, int expected, float fallback) {
        float[] values = numbers(array, expected);
        if (values != null) return values;
        values = new float[expected];
        java.util.Arrays.fill(values, fallback);
        return values;
    }
}
