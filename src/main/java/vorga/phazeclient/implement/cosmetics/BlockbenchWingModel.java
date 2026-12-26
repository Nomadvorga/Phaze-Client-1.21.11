package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import vorga.phazeclient.api.system.snapshot.CardSnapshotCache;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class BlockbenchWingModel {
    private static final Map<String, SharedTexture> SHARED_TEXTURES = new HashMap<>();
    private static final float PIXEL = 1.0F / 16.0F;
    private static final float HEADWEAR_INFLATION_PIXELS = 0.01F;
    private static final Vector3f NORMAL_VECTOR_SCRATCH = new Vector3f();
    private static final Vector3f POSITION_VECTOR_SCRATCH = new Vector3f();
    private static final int BAKED_QUAD_STRIDE = 23;
    private static final FaceSpec[] FACE_SPECS = {
            new FaceSpec("north", new float[]{1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1, 0}, 0, 0, -1),
            new FaceSpec("south", new float[]{0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1}, 0, 0, 1),
            new FaceSpec("west", new float[]{0, 0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0}, -1, 0, 0),
            new FaceSpec("east", new float[]{1, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1}, 1, 0, 0),
            new FaceSpec("up", new float[]{0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0}, 0, 1, 0),
            new FaceSpec("down", new float[]{0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 1}, 0, -1, 0)
    };

    private final List<Texture> textures;
    private final List<List<GeometryBatch>> animatedBatchesByTexture;
    private final List<List<GeometryBatch>> staticBatchesByTexture;
    private final Bounds bounds;
    private Bounds catalogBounds;
    private final Map<String, List<Transform>> markerPaths;
    private final List<Bubble> bubbles;
    private final Texture trailTexture;
    private final List<GeometryBatch> trailBatches;
    private final boolean trail;
    private final Vector3f attachmentPivot;
    private final float unitRadius;
    private final MatrixStack.Entry cpuPose = new MatrixStack().peek();
    private final BlockbenchAnimation animations;
    private final BlockbenchAnimation.Clip walk, tuck;
    private BlockbenchAnimation.Clip motion, posedMotion;
    private BlockbenchAnimation.Clip animation;
    private double animationTime;
    private double motionTime, posedMotionTime;
    private float motionWeight, posedMotionWeight;
    private final Map<Transform, GroupPose> groupPoses = new java.util.IdentityHashMap<>();
    private final Matrix4f gpuPosition = new Matrix4f();
    private final Matrix3f gpuNormal = new Matrix3f();
    private final Map<String, Attachment> attachments;
    private int poseStamp;
    private BlockbenchAnimation.Clip posedAnimation;
    private long posedTime = Long.MIN_VALUE;
    private double localAnimationTime, localMotionTime;
    private CosmeticsPhysics.Pose posedPhysics;
    private final float[] mixedValues = new float[9];
    private final float[] targetValues = new float[9];
    private final SharedPose[] sharedPoses = {new SharedPose(), new SharedPose(), new SharedPose()};
    private long sharedPoseAccess;
    private long sharedPoseBuilds;
    private long sharedPoseHits;

    private BlockbenchWingModel(List<Cube> cubes, List<Texture> textures,
                                Map<String, List<Transform>> markerPaths,
                                String attachmentGroup,
                                CosmeticsState.CosmeticType type,
                                BlockbenchAnimation animations) {
        this.animations = animations;
        this.walk = animations.clips().get("walk");
        this.tuck = animations.clips().get("tuck");
        this.animation = animations.select("idle");
        this.markerPaths = Map.copyOf(markerPaths);
        this.trail = type == CosmeticsState.CosmeticType.TRAIL;
        this.bounds = calculateBounds(cubes);
        this.attachmentPivot = findAttachmentPivot(
                markerPaths, attachmentGroup, type, bounds, cubes
        );
        unitRadius = calculateRadius();
        float inflation = type == CosmeticsState.CosmeticType.HAT ? HEADWEAR_INFLATION_PIXELS : 0.0F;
        removeEnclosedFaces(cubes, textures, animations);
        this.animatedBatchesByTexture = buildGeometryBatches(cubes, textures, false, animations, inflation);
        boolean hasAnimatedGroups = cubes.stream()
                .flatMap(cube -> cube.parents.stream())
                .anyMatch(transform -> transform.depthFlex() != 0.0F);
        this.staticBatchesByTexture = hasAnimatedGroups
                ? shareIdenticalBatches(animatedBatchesByTexture,
                        buildGeometryBatches(cubes, textures, true, animations, inflation))
                : animatedBatchesByTexture;
        List<Texture> registered = new ArrayList<>(textures);
        if (trail) {
            int width = textures.stream().mapToInt(t -> t.width).sum();
            int height = textures.stream().mapToInt(t -> t.height).max().orElse(1);
            NativeImage atlas = new NativeImage(width, height, false);
            atlas.fillRect(0, 0, width, height, 0);
            List<GeometryBatch> combined = new ArrayList<>();
            int left = 0;
            for (int t = 0; t < textures.size(); t++) {
                Texture texture = textures.get(t);
                for (int y = 0; y < texture.height; y++) for (int x = 0; x < texture.width; x++)
                    atlas.setColorArgb(left + x, y, texture.image.getColorArgb(x, y));
                for (GeometryBatch part : staticBatchesByTexture.get(t)) {
                    float[] vertices = part.vertices.clone();
                    for (int q = 0; q < vertices.length; q += BAKED_QUAD_STRIDE) {
                        for (int v = q; v < q + 20; v += 5) {
                            vertices[v + 3] = (left + vertices[v + 3] * texture.width) / width;
                            vertices[v + 4] = vertices[v + 4] * texture.height / height;
                        }
                    }
                    combined.add(new GeometryBatch(part.parents, part.detailSize, vertices, texture.emissive));
                }
                left += texture.width;
            }
            trailTexture = new Texture(-1, "trail_atlas", width, height, atlas, false, true);
            trailBatches = List.copyOf(combined);
            registered.add(trailTexture);
        } else {
            trailTexture = null;
            trailBatches = List.of();
        }
        this.textures = List.copyOf(registered);
        for (Cube cube : cubes) {
            for (Transform transform : cube.parents) groupPoses.computeIfAbsent(transform, GroupPose::new);
        }
        this.attachments = buildAttachments(this.markerPaths, trail ? List.of(trailBatches) : this.staticBatchesByTexture);
        this.bubbles = trail ? markerPaths.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("bubble_"))
                .map(entry -> new Bubble(entry.getValue().getLast(), attachments.get(entry.getKey()))).toList() : List.of();
        for (Texture texture : textures) {
            texture.binaryGlow = !trail && texture.emissive && texture.opaquePixels != null
                    && !texture.opaquePixels.intersects(texture.translucentPixels);
            texture.opaquePixels = null;
            texture.translucentPixels = null;
        }
    }

    private record Attachment(Vector3f pivot, List<List<GeometryBatch>> layers) {}
    private record Bubble(Transform origin, Attachment attachment) {}

    private static List<List<GeometryBatch>> shareIdenticalBatches(
            List<List<GeometryBatch>> original, List<List<GeometryBatch>> candidate) {
        List<List<GeometryBatch>> result = new ArrayList<>(candidate.size());
        boolean allShared = true;
        for (int texture = 0; texture < candidate.size(); texture++) {
            List<GeometryBatch> source = original.get(texture);
            Map<BatchKey, GeometryBatch> byKey = new HashMap<>();
            for (GeometryBatch batch : source) byKey.put(new BatchKey(batch.parents, batch.detailSize), batch);
            List<GeometryBatch> shared = new ArrayList<>(candidate.get(texture).size());
            for (GeometryBatch batch : candidate.get(texture)) {
                GeometryBatch same = byKey.get(new BatchKey(batch.parents, batch.detailSize));
                shared.add(same != null && Arrays.equals(same.vertices, batch.vertices) ? same : batch);
            }
            boolean identical = shared.size() == source.size();
            for (int batch = 0; identical && batch < shared.size(); batch++) identical = shared.get(batch) == source.get(batch);
            result.add(identical ? source : List.copyOf(shared));
            allShared &= identical;
        }
        return allShared ? original : List.copyOf(result);
    }

    private static Map<String, Attachment> buildAttachments(Map<String, List<Transform>> paths,
                                                            List<List<GeometryBatch>> layers) {
        Map<String, Attachment> map = new HashMap<>();
        for (var entry : paths.entrySet()) {
            String marker = entry.getKey();
            if (!marker.endsWith("_attachment") && !marker.startsWith("bubble_")) continue;
            List<List<GeometryBatch>> selected = new ArrayList<>(layers.size());
            for (var layer : layers) {
                List<GeometryBatch> parts = new ArrayList<>();
                for (var batch : layer) {
                    for (var parent : batch.parents) if (parent.name.equals(marker)) {
                        parts.add(batch);
                        break;
                    }
                }
                selected.add(parts.size() == layer.size() ? layer : List.copyOf(parts));
            }
            map.put(marker, new Attachment(groupPivotInModelSpace(entry.getValue()), List.copyOf(selected)));
        }
        return Map.copyOf(map);
    }

    static BlockbenchWingModel load(Path file) throws IOException {
        return load(file, "", CosmeticsState.CosmeticType.WING, "");
    }

    static BlockbenchWingModel load(Path file, String textureVariant) throws IOException {
        return load(file, textureVariant, CosmeticsState.CosmeticType.WING, "");
    }

    static BlockbenchWingModel load(Path file, String textureVariant,
                                    CosmeticsState.CosmeticType type) throws IOException {
        return load(file, textureVariant, type, "");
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
        } catch (Throwable error) {
            closeDecodedTextures(textures);
            throw error;
        }
    }

    private static BlockbenchWingModel buildModel(JsonObject source, List<Texture> textures,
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
                } catch (Throwable error) {
                    image.close();
                    throw error;
                }
            }
            return result;
        } catch (Throwable error) {
            closeDecodedTextures(result);
            if (error instanceof IOException io) throw io;
            throw new IOException("Could not decode embedded Blockbench texture", error);
        }
    }

    private static void closeDecodedTextures(List<Texture> textures) {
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

    private static Vector3f findAttachmentPivot(Map<String, List<Transform>> paths,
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

    private static Vector3f groupPivotInModelSpace(List<Transform> path) {
        Matrix4f parentTransform = new Matrix4f();
        for (int index = 0; index < path.size() - 1; index++) {
            path.get(index).applyStatic(parentTransform);
        }
        Transform group = path.getLast();
        return parentTransform.transformPosition(new Vector3f(
                group.ox * PIXEL, group.oy * PIXEL, group.oz * PIXEL
        )).mul(1.0F / PIXEL);
    }

    Bounds bounds() {
        return bounds;
    }

    Bounds catalogBounds() {
        animate("idle", 0);
        if (catalogBounds != null) return catalogBounds;
        preparePose(CosmeticsRenderer.STATIC_POSE);
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        Vector3f point = new Vector3f();
        for (List<GeometryBatch> batches : staticBatchesByTexture) {
            for (GeometryBatch batch : batches) {
                Matrix4f chain = batch.parents.isEmpty() ? null : groupChain(batch.parents, CosmeticsRenderer.STATIC_POSE);
                for (int offset = 0; offset < batch.vertices.length; offset += BAKED_QUAD_STRIDE) {
                    for (int vertex = 0; vertex < 20; vertex += 5) {
                        int index = offset + vertex;
                        point.set(batch.vertices[index], batch.vertices[index + 1], batch.vertices[index + 2]);
                        if (chain != null) chain.transformPosition(point);
                        minX = Math.min(minX, point.x); minY = Math.min(minY, point.y); minZ = Math.min(minZ, point.z);
                        maxX = Math.max(maxX, point.x); maxY = Math.max(maxY, point.y); maxZ = Math.max(maxZ, point.z);
                    }
                }
            }
        }
        catalogBounds = Float.isFinite(minX) ? new Bounds(minX, minY, minZ, maxX, maxY, maxZ) : bounds;
        return catalogBounds;
    }

    float cullingRadius(float scale) {
        return unitRadius * Math.abs(scale) + 0.5F;
    }

    private float calculateRadius() {
        Bounds attached = attachedBounds(0, 0, 0, 1);
        float x = Math.max(Math.abs(attached.minX()), Math.abs(attached.maxX()));
        float y = Math.max(Math.abs(attached.minY()), Math.abs(attached.maxY()));
        float z = Math.max(Math.abs(attached.minZ()), Math.abs(attached.maxZ()));
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    Bounds headAttachedBounds() {
        return attachedBounds(-0.5F, 0.0F);
    }

    Bounds attachedBounds(float targetY, float targetZ) {
        return attachedBounds(0, targetY, targetZ, 1);
    }

    Bounds attachedBounds(float targetX, float targetY, float targetZ, float scale) {
        float x = targetX - attachmentPivot.x * PIXEL * scale;
        float y = targetY + attachmentPivot.y * PIXEL * scale;
        float z = targetZ - attachmentPivot.z * PIXEL * scale;
        return new Bounds(x + bounds.minX * scale, y - bounds.maxY * scale, z + bounds.minZ * scale,
                x + bounds.maxX * scale, y - bounds.minY * scale, z + bounds.maxZ * scale);
    }

    float attachmentYForVisualCenter(float targetY) {
        return targetY + bounds.centerY() - attachmentPivot.y * PIXEL;
    }

    void transformToAttachment(MatrixStack matrices, float targetX, float targetY,
                               float targetZ, float scale, boolean flipY,
                               float yawDegrees) {
        matrices.translate(targetX, targetY, targetZ);
        if (yawDegrees != 0.0F) {
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yawDegrees));
        }
        matrices.scale(scale, flipY ? -scale : scale, scale);
        matrices.translate(-attachmentPivot.x * PIXEL,
                -attachmentPivot.y * PIXEL, -attachmentPivot.z * PIXEL);
    }

    void renderTrailStamp(MatrixStack matrices, VertexConsumerProvider consumers, int light, int variant, float fade) {
        List<GeometryBatch> selected = trailBatches;
        if (!bubbles.isEmpty()) {
            Bubble part = bubbles.get(Math.floorMod(variant, bubbles.size()));
            Transform bubble = part.origin;
            matrices.translate((attachmentPivot.x - bubble.ox) * PIXEL, (attachmentPivot.y - bubble.oy) * PIXEL,
                    (attachmentPivot.z - bubble.oz) * PIXEL);
            selected = part.attachment.layers.getFirst();
        }
        if (trailTexture == null || trailTexture.id == null || selected.isEmpty()) return;
        preparePose(CosmeticsRenderer.STATIC_POSE);
        int alpha = (int) (255 * fade) << 24;
        if (consumers instanceof CosmeticsWorldBatch world) {
            world.beforeGpu();
            var mesh = CosmeticsGpuRenderer.begin(trailBatches, trailTexture.id, light, true, selected);
            if (mesh != null) {
                var entry = matrices.peek();
                for (GeometryBatch part : mesh.bones) {
                    float brightness = part.emissive ? pulseBrightness(part) / 255f : 1f;
                    Matrix4f chain = part.parents.isEmpty() ? null : groupChain(part.parents, CosmeticsRenderer.STATIC_POSE);
                    if (chain == null) mesh.bone(entry.getPositionMatrix(), entry.getNormalMatrix(), 0, brightness, (alpha >>> 24) / 255f);
                    else {
                        gpuPosition.set(entry.getPositionMatrix()).mul(chain);
                        gpuNormal.set(entry.getNormalMatrix()).mul(groupNormal(part.parents, chain));
                        mesh.bone(gpuPosition, gpuNormal, 0, brightness, (alpha >>> 24) / 255f);
                    }
                }
                return;
            }
        }
        VertexConsumer out = consumers.getBuffer(trailTexture.layer);
        for (GeometryBatch part : selected)
            renderSingleBatch(part, trailTexture, out, matrices, light, CosmeticsRenderer.STATIC_POSE, alpha);
    }

    void translateAttachmentTo(MatrixStack matrices, float targetX, float targetY, float targetZ) {
        matrices.translate(targetX - attachmentPivot.x * PIXEL,
                targetY - attachmentPivot.y * PIXEL,
                targetZ - attachmentPivot.z * PIXEL);
    }

    void render(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                CosmeticsPhysics.Pose physics, MatrixStack.Entry stableLightingEntry) {
        render(matrices, consumers, light, physics, stableLightingEntry, 0.0F);
    }

    void render(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                CosmeticsPhysics.Pose physics, MatrixStack.Entry stableLightingEntry, float detailThreshold) {
        boolean flattenHierarchy = physics == CosmeticsRenderer.STATIC_POSE;
        renderInternal(matrices, consumers, light, physics, -1, flattenHierarchy, null, detailThreshold, CosmeticsRenderer.previewAlpha());
    }

    void animate(String clip, double elapsedSeconds) {
        motionWeight = 0;
        if (animations.isEmpty()) return;
        animation = animations.select(clip);
        animationTime = elapsedSeconds;
    }

    void animateMovement(double elapsedSeconds, float amount) {
        animate("idle", elapsedSeconds);
        motionTime = elapsedSeconds;
        motion = walk;
        if (walk != null) motionWeight = Math.clamp(amount, 0.0F, 1.0F);
    }

    void animateJacket(double elapsedSeconds, float amount, float limbFrequency, boolean crouching) {
        animateStride(elapsedSeconds, amount, limbFrequency);
        if (tuck == null || !crouching) return;
        motion = tuck;
        motionTime = tuck.length();
        motionWeight = 1;
    }

    void animateStride(double elapsedSeconds, float amount, float limbFrequency) {
        animateMovement(elapsedSeconds, amount);
        if (motionWeight > 0) motionTime = limbFrequency * .6662F * motion.length() / (2 * Math.PI);
    }

    void renderCatalog(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                       MatrixStack.Entry stableLightingEntry) {
        renderInternal(matrices, consumers, light, CosmeticsRenderer.STATIC_POSE,
                -1, true);
    }

    void renderLimb(String marker, MatrixStack matrices, VertexConsumerProvider consumers, int light,
                    boolean slimArm) {
        Attachment attachment = attachments.get(marker);
        if (attachment == null) return;
        Vector3f pivot = attachment.pivot;
        matrices.push();
        try {
            if (slimArm) matrices.translate(marker.startsWith("right") ? PIXEL * 0.25F : -PIXEL * 0.25F, 0, 0);
            matrices.scale(slimArm ? -0.75F : -1.0F, -1.0F, 1.0F);
            matrices.translate(-pivot.x * PIXEL, -pivot.y * PIXEL, -pivot.z * PIXEL);
            renderAttachment(attachment, matrices, consumers, light);
        } finally {
            matrices.pop();
        }
    }

    void renderBodyAttachment(String marker, MatrixStack matrices, VertexConsumerProvider consumers, int light) {
        Attachment attachment = attachments.get(marker);
        if (attachment == null) return;
        Vector3f pivot = attachment.pivot;
        matrices.push();
        try {
            matrices.scale(1.0F, -1.0F, 1.0F);
            matrices.translate(-pivot.x * PIXEL, -pivot.y * PIXEL, -pivot.z * PIXEL);
            renderAttachment(attachment, matrices, consumers, light);
        } finally {
            matrices.pop();
        }
    }

    void renderOutline(MatrixStack matrices, VertexConsumerProvider consumers,
                       CosmeticsPhysics.Pose physics, int color) {
        preparePose(physics);
        VertexConsumer lines = consumers.getBuffer(net.minecraft.client.render.RenderLayers.lines());
        List<List<GeometryBatch>> batches = physics == CosmeticsRenderer.STATIC_POSE
                ? staticBatchesByTexture : animatedBatchesByTexture;
        for (List<GeometryBatch> textureBatches : batches) {
            for (GeometryBatch batch : textureBatches) {
                Matrix4f chain = batch.parents.isEmpty() ? null : groupChain(batch.parents, physics);
                if (chain != null) {
                    matrices.push();
                    matrices.peek().getPositionMatrix().mul(chain);
                    matrices.peek().getNormalMatrix().mul(groupNormal(batch.parents, chain));
                }
                try {
                    float[] vertices = batch.vertices;
                    for (int quad = 0; quad < vertices.length; quad += BAKED_QUAD_STRIDE) {
                        for (int edge = 0; edge < 4; edge++) {
                            int from = quad + edge * 5;
                            int to = quad + ((edge + 1) & 3) * 5;
                            float dx = vertices[to] - vertices[from];
                            float dy = vertices[to + 1] - vertices[from + 1];
                            float dz = vertices[to + 2] - vertices[from + 2];
                            float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                            if (length < 0.00001F) continue;
                            MatrixStack.Entry position = matrices.peek();
                            position.getPositionMatrix().transformDirection(dx, dy, dz, NORMAL_VECTOR_SCRATCH).normalize();
                            float nx = NORMAL_VECTOR_SCRATCH.x;
                            float ny = NORMAL_VECTOR_SCRATCH.y;
                            float nz = NORMAL_VECTOR_SCRATCH.z;
                            lines.vertex(position, vertices[from], vertices[from + 1], vertices[from + 2])
                                    .color(color).normal(nx, ny, nz);
                            lines.vertex(position, vertices[to], vertices[to + 1], vertices[to + 2])
                                    .color(color).normal(nx, ny, nz);
                        }
                    }
                } finally {
                    if (chain != null) matrices.pop();
                }
            }
        }
    }

    private void renderInternal(MatrixStack matrices, VertexConsumerProvider consumers,
                                 int light, CosmeticsPhysics.Pose physics,
                                 int targetTexture, boolean flattenHierarchy) {
        renderInternal(matrices, consumers, light, physics, targetTexture, flattenHierarchy, null, 0.0F, CosmeticsRenderer.previewAlpha());
    }

    private void renderAttachment(Attachment attachment, MatrixStack matrices, VertexConsumerProvider consumers, int light) {
        renderInternal(matrices, consumers, light, CosmeticsRenderer.STATIC_POSE, -1, true, attachment, 0, CosmeticsRenderer.previewAlpha());
    }

    private void renderInternal(MatrixStack matrices, VertexConsumerProvider consumers,
                                int light, CosmeticsPhysics.Pose physics,
                                int targetTexture, boolean flattenHierarchy, Attachment attachment, float detailThreshold, float opacity) {
        preparePose(physics);
        List<List<GeometryBatch>> batchesByTexture = attachment != null ? attachment.layers
                : flattenHierarchy ? staticBatchesByTexture : animatedBatchesByTexture;
        int alpha = (int) (255 * opacity) << 24;
        for (int textureIndex = 0; textureIndex < batchesByTexture.size(); textureIndex++) {
            if (targetTexture >= 0 && targetTexture != textureIndex) continue;
            Texture texture = textures.get(textureIndex);
            if (texture.id == null) continue;
            List<GeometryBatch> batches = batchesByTexture.get(textureIndex);
            if (batches.isEmpty()) continue;
            if (consumers instanceof CosmeticsWorldBatch worldBatch && (trail || (opacity == 1f
                    && (!texture.translucent || texture.binaryGlow)))) {
                worldBatch.beforeGpu();
                var mesh = CosmeticsGpuRenderer.begin(batches, texture.id, texture.emissive ? 0x00F000F0 : light, trail);
                if (mesh != null) {
                    var entry = matrices.peek();
                    for (int i = 0; i < mesh.bones.size(); i++) {
                        GeometryBatch part = mesh.bones.get(i);
                        float brightness = texture.emissive ? pulseBrightness(part) / 255f : 1f;
                        float quantizedOpacity = (alpha >>> 24) / 255f;
                        Matrix4f chain = part.parents.isEmpty() ? null : groupChain(part.parents, physics);
                        if (chain == null) {
                            mesh.bone(entry.getPositionMatrix(), entry.getNormalMatrix(), detailThreshold, brightness, quantizedOpacity);
                        } else {
                            gpuPosition.set(entry.getPositionMatrix()).mul(chain);
                            gpuNormal.set(entry.getNormalMatrix()).mul(groupNormal(part.parents, chain));
                            mesh.bone(gpuPosition, gpuNormal, detailThreshold, brightness, quantizedOpacity);
                        }
                    }
                    continue;
                }
            }
            VertexConsumer out = consumers.getBuffer(texture.layer);
            for (int i = 0, n = batches.size(); i < n; i++) {
                GeometryBatch batch = batches.get(i);
                if (batch.hidden(detailThreshold)) continue;
                renderSingleBatch(batch, texture, out, matrices, light, physics, alpha);
            }
        }
    }

    private int pulseBrightness(GeometryBatch batch) {
        int phase = batch.parents.isEmpty() ? 0 : batch.parents.get(batch.parents.size() - 1).name.hashCode();
        double period = animation == null ? 3 : Math.max(.001, animation.length());
        double wave = 0.5 + 0.5 * Math.sin((animationTime % period) / period * Math.PI * 2 + (phase & 15) * Math.PI / 8);
        return (int) (175 + 80 * wave);
    }

    private void renderSingleBatch(GeometryBatch batch, Texture texture, VertexConsumer out,
                                   MatrixStack matrices, int light, CosmeticsPhysics.Pose physics, int alpha) {
        float[] vertices = !trail && physics == CosmeticsRenderer.STATIC_POSE && motionWeight == 0
                && !batch.parents.isEmpty() ? sharedGeometry(batch) : null;
        boolean shared = vertices != null;
        if (!shared) vertices = batch.vertices;
        Matrix4f chain = shared || batch.parents.isEmpty() ? null : groupChain(batch.parents, physics);
        MatrixStack.Entry position = matrices.peek();
        if (chain != null) {
            cpuPose.getPositionMatrix().set(position.getPositionMatrix()).mul(chain);
            cpuPose.getNormalMatrix().set(position.getNormalMatrix()).mul(groupNormal(batch.parents, chain));
            position = cpuPose;
        }
        {
            int tint = 0xFFFFFFFF;
            if (texture.emissive || batch.emissive) {
                int brightness = pulseBrightness(batch);
                tint = 0xFF000000 | brightness << 16 | brightness << 8 | brightness;
            }
            tint = alpha | (tint & 0x00FFFFFF);
            emitBatch(vertices, out, position, texture.emissive || batch.emissive ? 0x00F000F0 : light, tint);
        }
    }

    private static void emitBatch(float[] data, VertexConsumer out,
                                   MatrixStack.Entry position, int light, int color) {
        Matrix4f posMat = position.getPositionMatrix();
        float determinant = posMat.determinant3x3();
        boolean gui = CosmeticsRenderer.isRenderingPreview() || vorga.phazeclient.implement.hud.PaperDollRenderer.isDrawing();
        boolean reverse = gui ? determinant > 0 : determinant < 0;
        if (!reverse && out instanceof CosmeticsBatchWriter writer
                && writer.phaze$writeCosmetics(data, position, light, color)) return;
        float m00 = posMat.m00(), m01 = posMat.m01(), m02 = posMat.m02();
        float m10 = posMat.m10(), m11 = posMat.m11(), m12 = posMat.m12();
        float m20 = posMat.m20(), m21 = posMat.m21(), m22 = posMat.m22();
        float m30 = posMat.m30(), m31 = posMat.m31(), m32 = posMat.m32();
        var normMat = position.getNormalMatrix();
        float n00 = normMat.m00, n01 = normMat.m01, n02 = normMat.m02;
        float n10 = normMat.m10, n11 = normMat.m11, n12 = normMat.m12;
        float n20 = normMat.m20, n21 = normMat.m21, n22 = normMat.m22;
        for (int offset = 0; offset < data.length; offset += BAKED_QUAD_STRIDE) {
            float dnx = data[offset + 20], dny = data[offset + 21], dnz = data[offset + 22];
            float nx = n00 * dnx + n10 * dny + n20 * dnz;
            float ny = n01 * dnx + n11 * dny + n21 * dnz;
            float nz = n02 * dnx + n12 * dny + n22 * dnz;
            float lenSq = nx * nx + ny * ny + nz * nz;
            if (Math.abs(lenSq - 1.0F) > 1.0E-3F && lenSq > 1.0E-10F) {
                float inv = (float) (1.0 / Math.sqrt(lenSq));
                nx *= inv;
                ny *= inv;
                nz *= inv;
            }
            for (int vertex = 0; vertex < 4; vertex++) {
                int v = (reverse ? (-vertex & 3) : vertex) * 5;
                int o = offset + v;
                float x = data[o], y = data[o + 1], z = data[o + 2];
                out.vertex(
                        m00 * x + m10 * y + m20 * z + m30,
                        m01 * x + m11 * y + m21 * z + m31,
                        m02 * x + m12 * y + m22 * z + m32,
                        color, data[o + 3], data[o + 4], OverlayTexture.DEFAULT_UV,
                        light, nx, ny, nz);
            }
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
            boolean limbAttachment = cube.parents.stream().anyMatch(transform -> transform.name.endsWith("_attachment"));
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

    private float[] blendedValues(String uuid, BlockbenchAnimation.Bone moving, float[] idle, CosmeticsPhysics.Pose physics) {
        if (moving != null) {
            motion.sampleLocal(moving, localMotionTime, targetValues);
            for (int i = 0; i < idle.length; i++) mixedValues[i] = idle[i] + (targetValues[i] - idle[i]) * motionWeight;
            return mixedValues;
        }
        if ((physics.flap() < .0001F && physics.glide() < .0001F && physics.fold() < .0001F)
                || !"idle".equals(animation.name()) || animations.clips().size() == 1) return idle;
        System.arraycopy(idle, 0, mixedValues, 0, idle.length);
        blendWingClip(uuid, idle, "flap", physics.flap());
        blendWingClip(uuid, idle, "glide", physics.glide());
        blendWingClip(uuid, idle, "fold", physics.fold());
        return mixedValues;
    }

    private void blendWingClip(String uuid, float[] idle, String name, float weight) {
        if (weight < .0001F) return;
        BlockbenchAnimation.Clip clip = animations.clips().get(name);
        if (clip == null || !clip.bones().containsKey(uuid)) return;
        clip.sample(uuid, "fold".equals(name) ? clip.length() * weight : animationTime, targetValues);
        for (int i = 0; i < idle.length; i++) mixedValues[i] += (targetValues[i] - idle[i]) * weight;
    }

    private Matrix4f groupChain(List<Transform> parents, CosmeticsPhysics.Pose physics) {
        if (parents.isEmpty()) return null;
        GroupPose last = groupPoses.get(parents.getLast());
        if (last.stamp == poseStamp) return last.chain;
        Matrix4f previous = null;
        for (int i = 0, n = parents.size(); i < n; i++) {
            Transform transform = parents.get(i);
            GroupPose pose = i == n - 1 ? last : groupPoses.get(transform);
            if (pose.stamp != poseStamp) {
                float flex = transform.depthFlex();
                var bone = animation == null ? null : animation.bones().get(transform.uuid);
                var moving = motionWeight > 0 ? motion.bones().get(transform.uuid) : null;
                if (animation != null && (bone != null || moving != null)) {
                    if (pose.sampledClip != animation || pose.sampledTime != posedTime) {
                        animation.sampleLocal(bone, localAnimationTime, pose.animationValues);
                        pose.sampledClip = animation;
                        pose.sampledTime = posedTime;
                    }
                    if (previous == null) pose.chain.identity();
                    else pose.chain.set(previous);
                    BlockbenchAnimation.apply(pose.chain, transform.ox, transform.oy, transform.oz,
                            transform.rx, transform.ry, transform.rz, blendedValues(transform.uuid, moving, pose.animationValues, physics),
                            physics.segmentYaw() * flex * pose.side, physics.segmentPitch() * flex);
                } else {
                    if (previous == null) pose.chain.set(pose.pivotRotation);
                    else pose.chain.set(previous).mul(pose.pivotRotation);
                    if (flex != 0.0F && animations.isEmpty() && !transform.name.endsWith("_attachment")) {
                        pose.chain.rotateY((float) Math.toRadians(physics.segmentYaw() * flex * pose.side));
                        pose.chain.rotateX((float) Math.toRadians(physics.segmentPitch() * flex));
                    }
                }
                pose.chain.translate(-transform.ox * PIXEL, -transform.oy * PIXEL, -transform.oz * PIXEL);
                pose.stamp = poseStamp;
            }
            previous = pose.chain;
        }
        return previous;
    }

    private Matrix3f groupNormal(List<Transform> parents, Matrix4f chain) {
        GroupPose pose = groupPoses.get(parents.getLast());
        if (pose.normalStamp != poseStamp) {
            chain.normal(pose.normal);
            pose.normalStamp = poseStamp;
        }
        return pose.normal;
    }

    private void preparePose(CosmeticsPhysics.Pose physics) {
        long time = animation == null ? 0L : Double.doubleToLongBits(animationTime);
        if (posedAnimation == animation && posedTime == time && motionWeight == posedMotionWeight
                && (motionWeight == 0 || posedMotion == motion && posedMotionTime == motionTime) && physics.equals(posedPhysics)) return;
        if (animation != null && (posedAnimation != animation || posedTime != time)) {
            localAnimationTime = animation.localTime(animationTime);
        }
        if (motionWeight > 0) localMotionTime = motion.localTime(motionTime);
        posedMotion = motion;
        posedMotionTime = motionTime;
        posedMotionWeight = motionWeight;
        posedAnimation = animation;
        posedTime = time;
        posedPhysics = physics;
        poseStamp++;
    }

    private float[] sharedGeometry(GeometryBatch batch) {
        long time = animation == null ? 0L : Double.doubleToLongBits(animationTime);
        SharedPose selected = null;
        for (SharedPose pose : sharedPoses) {
            if (pose.valid && pose.clip == animation && pose.time == time) { selected = pose; break; }
        }
        if (selected == null) {
            selected = sharedPoses[0];
            for (SharedPose pose : sharedPoses) if (pose.used < selected.used) selected = pose;
            selected.valid = true;
            selected.clip = animation;
            selected.time = time;
            selected.generation++;
        }
        selected.used = ++sharedPoseAccess;
        BakedBatch baked = selected.batches.get(batch);
        if (baked == null) {
            baked = new BakedBatch();
            selected.batches.put(batch, baked);
        }
        if (baked.generation == selected.generation) {
            sharedPoseHits++;
            return baked.vertices;
        }
        if (baked.seenGeneration != selected.generation) {
            baked.seenGeneration = selected.generation;
            return null;
        }
        if (baked.vertices == null) baked.vertices = batch.vertices.clone();
        preparePose(CosmeticsRenderer.STATIC_POSE);
        Matrix4f transform = groupChain(batch.parents, CosmeticsRenderer.STATIC_POSE);
        Matrix3f normal = groupNormal(batch.parents, transform);
        for (int offset = 0; offset < batch.vertices.length; offset += BAKED_QUAD_STRIDE) {
            for (int vertex = 0; vertex < 20; vertex += 5) {
                int index = offset + vertex;
                transform.transformPosition(batch.vertices[index], batch.vertices[index + 1],
                        batch.vertices[index + 2], POSITION_VECTOR_SCRATCH);
                baked.vertices[index] = POSITION_VECTOR_SCRATCH.x;
                baked.vertices[index + 1] = POSITION_VECTOR_SCRATCH.y;
                baked.vertices[index + 2] = POSITION_VECTOR_SCRATCH.z;
            }
            normal.transform(batch.vertices[offset + 20], batch.vertices[offset + 21],
                    batch.vertices[offset + 22], NORMAL_VECTOR_SCRATCH).normalize();
            baked.vertices[offset + 20] = NORMAL_VECTOR_SCRATCH.x;
            baked.vertices[offset + 21] = NORMAL_VECTOR_SCRATCH.y;
            baked.vertices[offset + 22] = NORMAL_VECTOR_SCRATCH.z;
        }
        baked.generation = selected.generation;
        sharedPoseBuilds++;
        return baked.vertices;
    }

    private static final class SharedPose {
        private final Map<GeometryBatch, BakedBatch> batches = new java.util.IdentityHashMap<>();
        private BlockbenchAnimation.Clip clip;
        private long time, used, generation;
        private boolean valid;
    }

    private static final class BakedBatch {
        private float[] vertices;
        private long generation = Long.MIN_VALUE;
        private long seenGeneration = Long.MIN_VALUE;
    }

    private static final class GroupPose {
        private final Matrix4f pivotRotation = new Matrix4f();
        private final Matrix4f chain = new Matrix4f();
        private final Matrix3f normal = new Matrix3f();
        private final float[] animationValues = new float[9];
        private BlockbenchAnimation.Clip sampledClip;
        private long sampledTime = Long.MIN_VALUE;
        private final float side;
        private int stamp = Integer.MIN_VALUE;
        private int normalStamp = Integer.MIN_VALUE;

        private GroupPose(Transform transform) {
            pivotRotation.translation(transform.ox * PIXEL, transform.oy * PIXEL, transform.oz * PIXEL)
                    .rotateZ((float) Math.toRadians(transform.rz))
                    .rotateY((float) Math.toRadians(transform.ry))
                    .rotateX((float) Math.toRadians(transform.rx));
            side = transform.sideSign();
        }
    }

    private static Bounds calculateBounds(List<Cube> cubes) {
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

    void registerTextures(String modelKey) throws IOException {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null) throw new IOException("Minecraft client is not ready");
        for (int index = 0; index < textures.size(); index++) {
            Texture texture = textures.get(index);
            if (texture.image == null) throw new IOException("Texture was already uploaded or released");
            String contentKey = texture.sharedKey;
            SharedTexture shared = SHARED_TEXTURES.get(contentKey);
            if (shared == null) {
                Identifier id = Identifier.of("phaze", "dynamic/cosmetics/shared/" + contentKey);
                client.getTextureManager().destroyTexture(id);
                NativeImage image = texture.image;
                var uploaded = new NativeImageBackedTexture(() -> "Phaze cosmetic", image);
                texture.image = null;
                try {
                    client.getTextureManager().registerTexture(id, uploaded);
                } catch (Throwable error) {
                    uploaded.close();
                    throw error;
                }
                shared = new SharedTexture(id);
                SHARED_TEXTURES.put(contentKey, shared);
            } else {
                texture.image.close();
                texture.image = null;
            }
            shared.references++;
            Identifier id = shared.id;
            texture.id = id;
            if (trail) texture.layer = net.minecraft.client.render.RenderLayers.entityTranslucentEmissive(id, false);
            else texture.layer = texture.translucent ? net.minecraft.client.render.RenderLayers.entityTranslucent(id) : net.minecraft.client.render.RenderLayers.entityCutoutNoCull(id);
        }
    }

    private static String textureContentKey(NativeImage image) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            int width = image.getWidth(), height = image.getHeight();
            digest.update((byte) (width >>> 24)); digest.update((byte) (width >>> 16));
            digest.update((byte) (width >>> 8)); digest.update((byte) width);
            digest.update((byte) (height >>> 24)); digest.update((byte) (height >>> 16));
            digest.update((byte) (height >>> 8)); digest.update((byte) height);
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                int color = image.getColorArgb(x, y);
                digest.update((byte) (color >>> 24)); digest.update((byte) (color >>> 16));
                digest.update((byte) (color >>> 8)); digest.update((byte) color);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    void discardDecoded() {
        closeDecodedTextures(textures);
    }

    void close() {
        closeDecodedTextures(textures);
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && RenderSystem.isOnRenderThread()) {
            for (var parts : animatedBatchesByTexture) CosmeticsGpuRenderer.release(parts);
            if (staticBatchesByTexture != animatedBatchesByTexture) {
                for (var parts : staticBatchesByTexture) CosmeticsGpuRenderer.release(parts);
            }
            for (Attachment attachment : attachments.values()) {
                for (var parts : attachment.layers) CosmeticsGpuRenderer.release(parts);
            }
            CosmeticsGpuRenderer.release(trailBatches);
            for (Texture texture : textures) if (texture.id != null) {
                SharedTexture shared = SHARED_TEXTURES.get(texture.sharedKey);
                if (shared != null && --shared.references == 0) {
                    SHARED_TEXTURES.remove(texture.sharedKey);
                    client.getTextureManager().destroyTexture(shared.id);
                }
                texture.id = null;
                texture.layer = null;
            }
        }
        for (SharedPose pose : sharedPoses) pose.batches.clear();
    }

    private static final class Texture {
        private final int fileId;
        private final String uuid;
        private final int width;
        private final int height;
        private final boolean emissive;
        private final boolean translucent;
        private NativeImage image;
        private java.util.BitSet opaquePixels;
        private java.util.BitSet translucentPixels;
        private Identifier id;
        private RenderLayer layer;
        private boolean binaryGlow;
        private final String sharedKey;

        private Texture(int fileId, String uuid, int width, int height, NativeImage image, boolean emissive, boolean translucent) {
            this.fileId = fileId;
            this.uuid = uuid;
            this.width = width;
            this.height = height;
            this.image = image;
            this.sharedKey = image == null ? null : textureContentKey(image);
            this.emissive = emissive;
            this.translucent = translucent || emissive;
        }
    }

    private static final class SharedTexture {
        private final Identifier id;
        private int references;
        private SharedTexture(Identifier id) { this.id = id; }
    }


    private enum DiscardingVertexConsumer implements VertexConsumer {
        INSTANCE;
        @Override public VertexConsumer color(int argb) { return this; }
        @Override public VertexConsumer lineWidth(float width) { return this; }
        @Override public VertexConsumer vertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer color(int red, int green, int blue, int alpha) { return this; }
        @Override public VertexConsumer texture(float u, float v) { return this; }
        @Override public VertexConsumer overlay(int u, int v) { return this; }
        @Override public VertexConsumer light(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
    }

    private static final class Cube {
        private final float x1, y1, z1, x2, y2, z2;
        private final float ox, oy, oz, rx, ry, rz;
        private final Map<String, Face> faces;
        private Matrix4f localTransform;
        private List<Transform> parents = List.of();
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

    record GeometryBatch(List<Transform> parents, float detailSize, float[] vertices, boolean emissive) {
        GeometryBatch(List<Transform> parents, float detailSize, float[] vertices) {
            this(parents, detailSize, vertices, false);
        }
        private boolean hidden(float threshold) { return detailSize > 0.0F && detailSize < threshold; }
    }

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

    private record Transform(String uuid, String name,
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

    record Bounds(float minX, float minY, float minZ,
                  float maxX, float maxY, float maxZ) {
        float width() { return Math.max(0.001F, maxX - minX); }
        float height() { return Math.max(0.001F, maxY - minY); }
        float depth() { return Math.max(0.001F, maxZ - minZ); }
        float centerX() { return (minX + maxX) * 0.5F; }
        float centerY() { return (minY + maxY) * 0.5F; }
        float centerZ() { return (minZ + maxZ) * 0.5F; }
        boolean frontIsXAxis() { return width() < depth(); }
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
