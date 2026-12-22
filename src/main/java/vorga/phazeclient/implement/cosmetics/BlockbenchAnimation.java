package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BlockbenchAnimation {
    private static final float PIXEL = 1.0F / 16.0F;
    private final Map<String, Clip> clips;
    private final List<String> warnings;
    private final Clip idle;

    private BlockbenchAnimation(Map<String, Clip> clips, List<String> warnings) {
        this.clips = Map.copyOf(clips);
        this.warnings = List.copyOf(warnings);
        Clip first = clips.values().stream().findFirst().orElse(null);
        idle = clips.getOrDefault("idle", first);
    }

    static BlockbenchAnimation read(JsonObject model) {
        Map<String, Clip> clips = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        JsonArray animations = model.getAsJsonArray("animations");
        if (animations != null) {
            for (JsonElement element : animations) {
                String name = "unnamed";
                try {
                    JsonObject source = element.getAsJsonObject();
                    name = text(source, "name", name);
                    Clip clip = Clip.read(source, name);
                    if (!clip.bones.isEmpty()) clips.put(name, clip);
                } catch (RuntimeException unsupported) {
                    warnings.add(name + ": " + unsupported.getMessage());
                }
            }
        }
        return new BlockbenchAnimation(clips, warnings);
    }

    boolean isEmpty() { return clips.isEmpty(); }
    List<String> warnings() { return warnings; }
    Map<String, Clip> clips() { return clips; }
    Clip select(String name) { return clips.getOrDefault(name, idle); }
    boolean animates(String uuid) {
        for (Clip clip : clips.values()) if (clip.bones.containsKey(uuid)) return true;
        return false;
    }

    float maximumScale(String uuid) {
        float maximum = 1.0F;
        for (Clip clip : clips.values()) {
            Bone bone = clip.bones.get(uuid);
            if (bone == null || bone.curves[2] == null) continue;
            float bound = 1.0F;
            boolean spline = false;
            for (Key key : bone.curves[2].keys) {
                spline |= "catmullrom".equals(key.interpolation);
                for (int axis = 0; axis < 3; axis++) {
                    bound = Math.max(bound, Math.max(Math.abs(key.pre[axis]), Math.abs(key.post[axis])));
                }
            }
            maximum = Math.max(maximum, spline ? bound * 2.0F : bound);
        }
        return maximum;
    }

    static void apply(Matrix4f matrix, float ox, float oy, float oz,
                      float rx, float ry, float rz, float[] value) {
        apply(matrix, ox, oy, oz, rx, ry, rz, value, 0, 0);
    }

    static void apply(Matrix4f matrix, float ox, float oy, float oz,
                      float rx, float ry, float rz, float[] value, float yaw, float pitch) {
        matrix.translate((ox + value[0]) * PIXEL, (oy + value[1]) * PIXEL, (oz + value[2]) * PIXEL);
        rz += value[5];
        ry += value[4];
        rx += value[3];
        if (rz != 0) matrix.rotateZ((float) Math.toRadians(rz));
        if (ry != 0) matrix.rotateY((float) Math.toRadians(ry));
        if (rx != 0) matrix.rotateX((float) Math.toRadians(rx));
        if (yaw != 0) matrix.rotateY((float) Math.toRadians(yaw));
        if (pitch != 0) matrix.rotateX((float) Math.toRadians(pitch));
        if (value[6] != 1 || value[7] != 1 || value[8] != 1) {
            matrix.scale(nonzero(value[6]), nonzero(value[7]), nonzero(value[8]));
        }
    }

    private static float nonzero(float value) { return value == 0.0F ? 0.00001F : value; }

    static final class Clip {
        private final String name;
        private final double length;
        private final String loop;
        private final Map<String, Bone> bones;

        private Clip(String name, double length, String loop, Map<String, Bone> bones) {
            this.name = name;
            this.length = length;
            this.loop = loop;
            this.bones = Map.copyOf(bones);
        }

        String name() { return name; }
        double length() { return length; }
        Map<String, Bone> bones() { return bones; }

        private static Clip read(JsonObject source, String name) {
            for (String property : new String[]{"anim_time_update", "blend_weight", "start_delay", "loop_delay"}) {
                String expression = text(source, property, "");
                if (!expression.isBlank()) throw new IllegalArgumentException("unsupported " + property);
            }
            String loop = text(source, "loop", "once");
            if (!List.of("once", "hold", "loop").contains(loop)) {
                throw new IllegalArgumentException("unsupported loop mode " + loop);
            }
            double length = number(source.get("length"), 0);
            if (length < 0) throw new IllegalArgumentException("negative animation length");
            Map<String, Bone> bones = new LinkedHashMap<>();
            JsonObject animators = source.getAsJsonObject("animators");
            if (animators != null) {
                for (Map.Entry<String, JsonElement> entry : animators.entrySet()) {
                    JsonObject animator = entry.getValue().getAsJsonObject();
                    if (!"bone".equals(text(animator, "type", "bone"))) {
                        throw new IllegalArgumentException("unsupported animator type");
                    }
                    if (animator.has("rotation_global") && animator.get("rotation_global").getAsBoolean()
                            || animator.has("quaternion_interpolation") && animator.get("quaternion_interpolation").getAsBoolean()) {
                        throw new IllegalArgumentException("global/quaternion rotation is unsupported");
                    }
                    Bone bone = Bone.read(animator.getAsJsonArray("keyframes"));
                    if (!bone.empty()) bones.put(entry.getKey(), bone);
                }
            }
            return new Clip(name, length, loop, bones);
        }

        double localTime(double elapsed) {
            if (!Double.isFinite(elapsed) || elapsed < 0) return Double.NaN;
            if (length <= 0) return 0;
            return switch (loop) {
                case "loop" -> elapsed % length;
                case "hold" -> Math.min(elapsed, length);
                default -> elapsed > length ? Double.NaN : elapsed;
            };
        }

        void sample(String uuid, double elapsed, float[] result) {
            sampleLocal(bones.get(uuid), localTime(elapsed), result);
        }

        void sampleLocal(Bone bone, double time, float[] result) {
            neutral(result);
            if (bone != null && Double.isFinite(time)) bone.sample(time, loop.equals("loop"), result);
        }
    }

    static void neutral(float[] result) {
        result[0] = result[1] = result[2] = result[3] = result[4] = result[5] = 0;
        result[6] = result[7] = result[8] = 1;
    }

    static final class Bone {
        private final Curve[] curves;

        private Bone(Curve[] curves) { this.curves = curves; }

        private static Bone read(JsonArray keyframes) {
            List<List<Key>> channels = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            if (keyframes != null) for (JsonElement element : keyframes) {
                JsonObject source = element.getAsJsonObject();
                int channel = switch (text(source, "channel", "")) {
                    case "position" -> 0;
                    case "rotation" -> 1;
                    case "scale" -> 2;
                    default -> throw new IllegalArgumentException("unsupported keyframe channel");
                };
                channels.get(channel).add(Key.read(source, channel == 2 ? 1 : 0));
            }
            Curve[] curves = new Curve[3];
            for (int channel = 0; channel < 3; channel++) {
                List<Key> keys = channels.get(channel);
                keys.sort(Comparator.comparingDouble(key -> key.time));
                for (int index = 1; index < keys.size(); index++) {
                    if (keys.get(index - 1).time == keys.get(index).time) {
                        throw new IllegalArgumentException("duplicate channel keyframe time");
                    }
                }
                if (!keys.isEmpty()) curves[channel] = new Curve(keys.toArray(Key[]::new));
            }
            return new Bone(curves);
        }

        boolean empty() { return curves[0] == null && curves[1] == null && curves[2] == null; }

        void sample(double time, boolean loop, float[] result) {
            for (int channel = 0; channel < 3; channel++) {
                if (curves[channel] != null) curves[channel].sample(time, loop, result, channel * 3);
            }
        }
    }

    private record Key(double time, String interpolation, float[] pre, float[] post) {
        private static Key read(JsonObject source, float fallback) {
            String interpolation = text(source, "interpolation", "linear");
            if (!List.of("linear", "step", "catmullrom").contains(interpolation)) {
                throw new IllegalArgumentException("unsupported interpolation " + interpolation);
            }
            JsonArray points = source.getAsJsonArray("data_points");
            if (points == null || points.isEmpty() || points.size() > 2) {
                throw new IllegalArgumentException("expected one or two keyframe data points");
            }
            float[] pre = vector(points.get(0).getAsJsonObject(), fallback);
            float[] post = points.size() == 1 ? pre : vector(points.get(1).getAsJsonObject(), fallback);
            double time = number(source.get("time"), 0);
            if (time < 0) throw new IllegalArgumentException("negative keyframe time");
            return new Key(time, interpolation, pre, post);
        }
    }

    private record Curve(Key[] keys) {
        void sample(double time, boolean loop, float[] result, int offset) {
            int low = 0, high = keys.length;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (keys[middle].time < time) low = middle + 1;
                else high = middle;
            }
            if (low == 0 || low < keys.length && keys[low].time == time) {
                System.arraycopy(keys[low].pre, 0, result, offset, 3);
                return;
            }
            Key before = keys[low - 1];
            if (low == keys.length || before.interpolation.equals("step")) {
                System.arraycopy(before.post, 0, result, offset, 3);
                return;
            }
            Key after = keys[low];
            float alpha = (float) ((time - before.time) / (after.time - before.time));
            boolean catmullrom = before.interpolation.equals("catmullrom") || after.interpolation.equals("catmullrom");
            Key previous = low > 1 ? keys[low - 2] : loop && keys.length >= 3 ? keys[keys.length - 2] : before;
            Key next = low + 1 < keys.length ? keys[low + 1] : loop && keys.length >= 3 ? keys[1] : after;
            for (int axis = 0; axis < 3; axis++) {
                float start = before.post[axis], end = after.pre[axis];
                if (catmullrom) {
                    float p0 = before.pre == before.post ? previous.post[axis] : start;
                    float p3 = after.pre == after.post ? next.pre[axis] : end;
                    float tangent0 = (end - p0) * 0.5F;
                    float tangent1 = (p3 - start) * 0.5F;
                    float a2 = alpha * alpha, a3 = a2 * alpha;
                    result[offset + axis] = (2 * start - 2 * end + tangent0 + tangent1) * a3
                            + (-3 * start + 3 * end - 2 * tangent0 - tangent1) * a2
                            + tangent0 * alpha + start;
                } else result[offset + axis] = start + (end - start) * alpha;
            }
        }
    }

    private static float[] vector(JsonObject source, float fallback) {
        return new float[]{(float) number(source.get("x"), fallback),
                (float) number(source.get("y"), fallback), (float) number(source.get("z"), fallback)};
    }

    private static double number(JsonElement source, double fallback) {
        if (source == null) return fallback;
        double value;
        try { value = Double.parseDouble(source.getAsString()); }
        catch (RuntimeException expression) { throw new IllegalArgumentException("Molang expressions are unsupported: " + source); }
        if (!Double.isFinite(value) || Math.abs(value) > Float.MAX_VALUE) {
            throw new IllegalArgumentException("non-finite animation value");
        }
        return value;
    }

    private static String text(JsonObject source, String property, String fallback) {
        return source.has(property) ? source.get(property).getAsString() : fallback;
    }
}
