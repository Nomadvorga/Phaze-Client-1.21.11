package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public final class BlockbenchAnimationChecks {
    private static final Path MODELS = Path.of("src/main/resources/assets/phaze/cosmetics/models");
    private static int assertions;

    public static void main(String[] args) throws Exception {
        bundledModels();
        realCurves();
        loopModesAndDiscontinuities();
        pivotsAndNormals();
        unsupportedData();
        profileSampler();
        System.out.println("Blockbench animations: " + assertions + " checks passed");
    }

    private static void bundledModels() throws Exception {
        int models = 0, animated = 0, clips = 0, keyframes = 0;
        float[] value = new float[9];
        try (var paths = Files.list(MODELS)) {
            for (Path path : paths.filter(file -> file.toString().endsWith(".bbmodel")).toList()) {
                models++;
                JsonObject source = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                BlockbenchAnimation animations = BlockbenchAnimation.read(source);
                require(animations.warnings().isEmpty(), path + ": " + animations.warnings());
                if (!animations.isEmpty()) animated++;
                Set<String> groups = new HashSet<>();
                collectGroups(source.get("outliner"), groups);
                if (!source.has("animations")) continue;
                require(animations.clips().size() == source.getAsJsonArray("animations").size(), "all clips retained: " + path);
                for (JsonElement element : source.getAsJsonArray("animations")) {
                    clips++;
                    JsonObject animation = element.getAsJsonObject();
                    BlockbenchAnimation.Clip clip = animations.select(animation.get("name").getAsString());
                    for (var entry : animation.getAsJsonObject("animators").entrySet()) {
                        JsonObject bone = entry.getValue().getAsJsonObject();
                        require(groups.contains(entry.getKey()), "bone UUID resolves in outliner: " + entry.getKey());
                        if (!bone.has("keyframes")) continue;
                        for (JsonElement rawKey : bone.getAsJsonArray("keyframes")) {
                            keyframes++;
                            JsonObject key = rawKey.getAsJsonObject();
                            double time = key.get("time").getAsDouble();
                            clip.sample(entry.getKey(), time, value);
                            JsonObject point = key.getAsJsonArray("data_points").get(0).getAsJsonObject();
                            int offset = switch (key.get("channel").getAsString()) {
                                case "position" -> 0;
                                case "rotation" -> 3;
                                case "scale" -> 6;
                                default -> throw new AssertionError("unexpected channel");
                            };
                            int axis = 0;
                            for (String name : new String[]{"x", "y", "z"}) {
                                float expected = point.get(name).getAsFloat(), actual = value[offset + axis++];
                                if (offset == 3 && time == clip.length() && "loop".equals(animation.get("loop").getAsString())) {
                                    float difference = (expected - actual) % 360;
                                    near(0, Math.min(Math.abs(difference), 360 - Math.abs(difference)), "rotation closes modulo full turn " + path);
                                } else near(expected, actual, "authored key " + path + " / " + time);
                            }
                        }
                        for (int frame = 0; frame < 61; frame++) {
                            clip.sample(entry.getKey(), clip.length() * frame / 60.0, value);
                            for (float component : value) require(Float.isFinite(component), "finite sampled pose");
                            float bound = animations.maximumScale(entry.getKey());
                            for (int axis = 6; axis < 9; axis++) require(Math.abs(value[axis]) <= bound + .00001F,
                                    "LOD scale bound covers actual animated scale and spline overshoot");
                        }
                    }
                }
            }
        }
        require(models == 239 && animated == models && clips >= 150 && keyframes > 4209, "complete bundled catalog coverage");
    }

    private static void collectGroups(JsonElement element, Set<String> groups) {
        if (element == null) return;
        if (element.isJsonArray()) for (JsonElement child : element.getAsJsonArray()) collectGroups(child, groups);
        else if (element.isJsonObject()) {
            JsonObject group = element.getAsJsonObject();
            if (group.has("uuid")) groups.add(group.get("uuid").getAsString());
            collectGroups(group.get("children"), groups);
        }
    }

    private static BlockbenchAnimation load(String model) throws Exception {
        return BlockbenchAnimation.read(JsonParser.parseString(Files.readString(MODELS.resolve(model))).getAsJsonObject());
    }

    private static void realCurves() throws Exception {
        float[] value = new float[9];
        BlockbenchAnimation.Clip angel = load("angel.bbmodel").select("idle");
        String halo = "63135ecd-3504-429a-a202-baba4c8753df";
        angel.sample(halo, 0.125, value);
        near(0.151875F, value[1], "halo first interval with wrapped tangent");
        angel.sample(halo, 0.375, value);
        near(0.3665F, value[1], "halo curved midpoint, differs from linear 0.3415");
        angel.sample(halo, 2.125, value);
        near(0.151875F, value[1], "halo repeats");
        angel.sample(halo, 2_000_000_000.125, value);
        near(0.151875F, value[1], "double precision clock keeps subframe phase");
        float[] earlier = new float[9], later = new float[9];
        angel.sample(halo, 2 - 0.0001, earlier);
        angel.sample(halo, 0.0001, later);
        near(-earlier[1], later[1], "continuous velocity across loop seam");

        BlockbenchAnimation.Clip frog = load("frog.bbmodel").select("idle");
        String eye = "dddd3db6-c8cf-4926-a8cd-f3823b7ba587";
        frog.sample(eye, 1.44, value);
        near(0.55F, value[7], "half closed frog eye");
        near(1, value[6], "blink leaves eye width intact");
        frog.sample(eye, 1.48, value);
        near(0.1F, value[7], "authored fully closed blink");
        JsonObject frogSource = JsonParser.parseString(Files.readString(MODELS.resolve("frog.bbmodel"))).getAsJsonObject();
        JsonObject eyeGroup = findGroup(frogSource.has("groups") ? frogSource.get("groups") : frogSource.get("outliner"), eye);
        require(eyeGroup != null, "frog eye has authored pivot");
        var origin = eyeGroup.getAsJsonArray("origin");
        float ox = origin.get(0).getAsFloat(), oy = origin.get(1).getAsFloat(), oz = origin.get(2).getAsFloat();
        Matrix4f blink = new Matrix4f();
        BlockbenchAnimation.apply(blink, ox, oy, oz, 0, 0, 0, value);
        blink.translate(-ox / 16, -oy / 16, -oz / 16);
        Vector3f hinge = blink.transformPosition(new Vector3f(ox / 16, oy / 16, oz / 16));
        near(ox / 16, hinge.x, "real frog blink keeps authored pivot x");
        near(oy / 16, hinge.y, "real frog blink keeps authored pivot y");
        near(oz / 16, hinge.z, "real frog blink keeps authored pivot z");
        frog.sample(eye, 1.54, value);
        near(0.55F, value[7], "eye reopens");

        BlockbenchAnimation.Clip headphones = load("cat_headphones.bbmodel").select("idle");
        headphones.sample("28d4904c-1265-4036-8f13-c1d3f36d7267", 1.04, value);
        near(6, value[5], "Blockbench 5 numeric strings interpolate");
        headphones.sample("a2b487cf-b6e3-4800-ad3d-64b857008d9d", 0.125, value);
        near(-3.415F, value[3], "headphone tassel curved rotation");
        near(6.4125F, value[5], "headphone tassel second axis");

        BlockbenchAnimation.Clip fold = load("angel_wings.bbmodel").select("fold");
        fold.sample("34f6c83e-07de-4ee1-a17b-3f04a3f1f782", 10, value);
        near(-24, value[4], "fold holds its final authored yaw");
        near(-8.8F, value[5], "fold holds its final authored roll");
    }

    private static void loopModesAndDiscontinuities() {
        String data = """
                {"animations":[{"name":"idle","length":2,"loop":"LOOP_MODE","animators":{"bone":{
                "type":"bone","keyframes":[
                {"channel":"position","time":0,"interpolation":"step","data_points":[{"x":0}]},
                {"channel":"position","time":1,"interpolation":"linear","data_points":[{"x":10},{"x":20}]},
                {"channel":"position","time":2,"interpolation":"linear","data_points":[{"x":40}]}]}}}]}
                """;
        float[] value = new float[9];
        BlockbenchAnimation.Clip once = parse(data.replace("LOOP_MODE", "once")).select("idle");
        once.sample("bone", 0.9, value);
        near(0, value[0], "step holds preceding key");
        once.sample("bone", 1, value);
        near(10, value[0], "exact discontinuity uses pre value");
        once.sample("bone", 1.5, value);
        near(30, value[0], "linear departs from post value");
        once.sample("bone", 2, value);
        near(40, value[0], "once includes end key");
        once.sample("bone", 2.1, value);
        near(0, value[0], "once releases pose after end");
        near(1, value[7], "once restores neutral scale");
        parse(data.replace("LOOP_MODE", "hold")).select("idle").sample("bone", 10, value);
        near(40, value[0], "hold retains end");
        parse(data.replace("LOOP_MODE", "loop")).select("idle").sample("bone", 2, value);
        near(0, value[0], "loop wraps at exact duration");
        once.sample("bone", -1, value);
        near(0, value[0], "negative time stays neutral");
        once.sample("missing", 1, value);
        near(0, value[0], "unanimated group stays neutral");
    }

    private static void pivotsAndNormals() {
        float[] value = new float[9];
        BlockbenchAnimation.neutral(value);
        value[0] = 16; value[5] = 90; value[6] = 2; value[7] = 0.5F;
        Matrix4f parent = new Matrix4f();
        BlockbenchAnimation.apply(parent, 16, 32, 0, 0, 0, 0, value);
        parent.translate(-1, -2, 0);
        Vector3f point = parent.transformPosition(new Vector3f(1, 2, 0));
        near(2, point.x, "pivot follows position channel");
        near(2, point.y, "rotation/scale preserve hinge");
        parent.transformPosition(2, 2, 0, point);
        near(2, point.x, "point rotates about authored hinge");
        near(4, point.y, "point scales before rotating");

        Matrix4f child = new Matrix4f(parent);
        BlockbenchAnimation.neutral(value);
        value[5] = 90;
        BlockbenchAnimation.apply(child, 32, 32, 0, 0, 0, 0, value);
        child.translate(-2, -2, 0);
        child.transformPosition(3, 2, 0, point);
        near(1.5F, point.x, "child inherits parent nonuniform scale in parent axes");
        near(4, point.y, "child pivot follows animated parent");

        BlockbenchAnimation.neutral(value);
        value[3] = 30;
        Matrix4f additive = new Matrix4f();
        BlockbenchAnimation.apply(additive, 0, 0, 0, 60, 0, 0, value);
        additive.transformPosition(0, 1, 0, point);
        near(0, point.y, "rest and animated Euler angles add");
        near(1, point.z, "authored additive rotation");
        Vector3f tangent = parent.transformDirection(new Vector3f(1, -1, 0));
        Vector3f normal = new Matrix3f(parent).invert().transpose().transform(new Vector3f(1, 1, 0)).normalize();
        near(0, normal.dot(tangent), "inverse transpose keeps normals perpendicular under blink scale");
    }

    private static void unsupportedData() {
        String expression = """
                {"animations":[{"name":"idle","length":1,"loop":"loop","animators":{"bone":{"keyframes":[
                {"channel":"rotation","time":0,"data_points":[{"x":"query.anim_time * 10"}]}]}}}]}
                """;
        BlockbenchAnimation unsupported = parse(expression);
        require(unsupported.isEmpty() && unsupported.warnings().size() == 1, "unsupported Molang is explicit and safe");
        BlockbenchAnimation nonfinite = parse(expression.replace("query.anim_time * 10", "NaN"));
        require(nonfinite.isEmpty() && !nonfinite.warnings().isEmpty(), "non-finite values cannot poison render matrices");
        require(loadEmpty().isEmpty(), "models without animations retain static rendering");
    }

    private static JsonObject findGroup(JsonElement element, String uuid) {
        if (element == null) return null;
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                JsonObject found = findGroup(child, uuid);
                if (found != null) return found;
            }
        } else if (element.isJsonObject()) {
            JsonObject group = element.getAsJsonObject();
            if (group.has("uuid") && uuid.equals(group.get("uuid").getAsString())) return group;
            return findGroup(group.get("children"), uuid);
        }
        return null;
    }

    private static void profileSampler() throws Exception {
        BlockbenchAnimation.Clip clip = load("cat_headphones.bbmodel").select("idle");
        float[] value = new float[9];
        Matrix4f matrix = new Matrix4f();
        for (int frame = 0; frame < 100_000; frame++) samplePose(clip, frame / 60.0, value, matrix);
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(bean instanceof com.sun.management.ThreadMXBean allocation) || !allocation.isThreadAllocatedMemorySupported()) return;
        allocation.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        long allocatedBefore = allocation.getThreadAllocatedBytes(thread);
        long started = System.nanoTime();
        for (int frame = 0; frame < 300_000; frame++) samplePose(clip, frame / 60.0, value, matrix);
        long elapsed = System.nanoTime() - started;
        long allocated = allocation.getThreadAllocatedBytes(thread) - allocatedBefore;
        require(allocated < 16_384, "sampling/composition allocate no per-frame objects: " + allocated + " bytes");
        require(Float.isFinite(matrix.m00()), "profiled transforms remain finite");
        System.out.println("Animation CPU sample + pivot composition: " + elapsed / 300_000 + " ns/pose, "
                + allocated + " allocated bytes over 300000 poses (not a GPU/FPS benchmark)");
    }

    private static void samplePose(BlockbenchAnimation.Clip clip, double time, float[] value, Matrix4f matrix) {
        clip.sample("a2b487cf-b6e3-4800-ad3d-64b857008d9d", time, value);
        matrix.identity();
        BlockbenchAnimation.apply(matrix, -3, 30, -1, 0, 0, 0, value);
        matrix.translate(3.0F / 16, -30.0F / 16, 1.0F / 16);
    }

    private static BlockbenchAnimation loadEmpty() { return parse("{}"); }
    private static BlockbenchAnimation parse(String data) { return BlockbenchAnimation.read(JsonParser.parseString(data).getAsJsonObject()); }
    private static void near(float expected, float actual, String message) {
        require(Float.isFinite(actual) && Math.abs(expected - actual) < 0.0001F,
                message + ": expected " + expected + ", got " + actual);
    }
    private static void require(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
