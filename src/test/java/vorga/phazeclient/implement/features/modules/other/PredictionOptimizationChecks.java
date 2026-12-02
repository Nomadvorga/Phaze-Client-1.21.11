package vorga.phazeclient.implement.features.modules.other;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** CPU-only: exact old tail selection, shader-aware reject safety and complete 1/10/50 geometry. */
public final class PredictionOptimizationChecks {
    private static final Matrix4f PROJECTION = projection(70, 16F / 9);
    private static int checks;

    public static void main(String[] args) {
        exactTailViews();
        shaderClipSafety();
        fadeAndOrder();
        completeEntityBudgets();
        nativePayloadParity();
        System.out.println("Prediction optimization checks passed: " + checks + " (CPU only; no client/GPU)");
    }

    private static void exactTailViews() {
        Random random = new Random(47450620261202L);
        for (int scene = 0; scene < 180; scene++) {
            List<Vec3d> path = new ArrayList<>();
            double origin = scene % 3 == 0 ? 29_999_000.125 : 0;
            int length = 2 + random.nextInt(500);
            for (int i = 0; i < length; i++) {
                double t = i * 0.08;
                // Include self-crossing paths, ties, duplicate points and Minecraft's large world coordinates.
                Vec3d point = scene % 2 == 0
                        ? new Vec3d(origin + t, 80 + t * 0.6 - t * t * 0.025, -origin - t * 2)
                        : new Vec3d(origin + Math.sin(t) * 5, 80 + Math.sin(t * 2), -origin - Math.cos(t) * 5);
                path.add(i > 0 && i % 17 == 0 ? path.getLast() : point);
            }
            Predictions.TrajectoryResult result = new Predictions.TrajectoryResult(path, path.getLast().add(0.001, 0, 0),
                    HitResult.Type.values()[scene % 3], Direction.UP, null);
            Predictions.ProjectileTrail trail = new Predictions.ProjectileTrail(null, result);
            for (int frame = 0; frame < 40; frame++) {
                int index = random.nextInt(length - 1);
                Vec3d current = path.get(index).lerp(path.get(index + 1), random.nextDouble())
                        .add(random.nextDouble() * 0.01, random.nextDouble() * 0.01, random.nextDouble() * 0.01);
                List<Vec3d> old = trail.getRemainingPath(current);
                PredictionTrailSlice slice = trail.renderPath(current);
                check(old.size() == slice.size(), "spatial pruning retains the exact closest segment and tail size");
                for (int i = 0; i < old.size(); i++) {
                    Vec3d expected = i == old.size() - 1 && result.type() != HitResult.Type.MISS ? result.impact() : old.get(i);
                    check(slice.get(i).equals(expected), "tail view preserves every exact coordinate and impact override");
                }
            }
        }
        List<Vec3d> path = path(0, 300);
        PredictionTrailSlice slice = new PredictionTrailSlice();
        for (int tick = 0; tick < 20; tick++) {
            // The real module reuses this list but publishes a new result each simulation tick.
            if (tick > 0) for (int i = 0; i < path.size(); i++) path.set(i, path.get(i).add(0.2, 0.03, -0.1));
            Predictions.TrajectoryResult result = result(path);
            for (int frame = 0; frame < 50; frame++) {
                Vec3d head = path.getFirst().lerp(path.get(1), frame / 50.0);
                PredictionTrailSlice same = slice.prepare(result, head);
                check(same == slice && same.size() == 301, "one render view retains all 300 segments at every tick alpha");
                check(slice.getFirst() == head && slice.getLast() == result.impact(), "moving head and exact landing are never stale");
                check(slice.testedSegments() <= 16 && slice.rejectedGroups() >= 18,
                        "regular live flight checks at most one 16-segment group instead of rescanning 300");
            }
        }
        List<Vec3d> tied = new ArrayList<>();
        for (int i = 0; i < 100; i++) tied.add(new Vec3d((i & 1) == 0 ? -1 : 1, 0, -3));
        slice.prepare(result(tied), new Vec3d(0, 0, -3));
        check(slice.size() == tied.size(), "equal-distance self-intersections keep the first original segment");
    }

    private static void shaderClipSafety() {
        Random random = new Random(90214474506L);
        int rejected = 0;
        for (int frame = 0; frame < 120; frame++) {
            int screenWidth = new int[]{320, 854, 1920, 3840}[frame % 4];
            int screenHeight = new int[]{200, 480, 1080, 2160}[frame % 4];
            float width = new float[]{1, 2, 6, 8}[frame % 4];
            Matrix4f projection = projection(new float[]{30, 70, 110}[frame % 3], (float) screenWidth / screenHeight);
            Matrix4f view = new Matrix4f().rotateXYZ(frame * .013F, frame * .017F, frame * .007F);
            Matrix4f model = new Matrix4f().translate(.3F, -.7F, .2F).rotateXYZ(.02F, -.03F, .07F).scale(.75F, 1.3F, 2);
            Matrix4f clip = new Matrix4f(projection).scale(PredictionLineCuller.VIEW_SHRINK).mul(view).mul(model);
            PredictionLineCuller culler = new PredictionLineCuller();
            culler.set(clip, width, screenWidth, screenHeight);
            for (int segment = 0; segment < 600; segment++) {
                double depth = Math.pow(10, random.nextDouble() * 5 - 2);
                Vec3d a = new Vec3d((random.nextDouble() * 6 - 3) * depth, (random.nextDouble() * 4 - 2) * depth, -depth);
                Vec3d b = a.add((random.nextDouble() * 4 - 2) * depth, (random.nextDouble() * 4 - 2) * depth,
                        (random.nextDouble() * 4 - 2) * depth);
                if (culler.reject(a.x, a.y, a.z, b.x, b.y, b.z)) {
                    rejected++;
                    check(outsideShaderEnvelope(a, b, model, view, projection, width, screenWidth, screenHeight),
                            "rejected segment's full expanded shader quad lies outside one real homogeneous clip plane");
                }
            }
        }
        check(rejected > 10_000, "safety oracle exercises real rejection, including far/near/screen planes and affine transforms");
        PredictionLineCuller culler = new PredictionLineCuller();
        culler.set(new Matrix4f(PROJECTION).scale(PredictionLineCuller.VIEW_SHRINK), 6, 854, 480);
        check(!culler.reject(-100, 0, 1, 100, 0, -4), "eye-plane crossing remains GPU clipped");
        check(!culler.reject(-100, 0, -4, 100, 0, -4), "line crossing the viewport cannot be culled by its outside endpoints");
        for (int side : new int[]{-1, 1}) {
            double x = side * 5 / PROJECTION.m00();
            check(!culler.reject(x, 0, -5, x, .1, -5), "line-width coverage at a viewport edge survives");
        }
        check(!culler.reject(Double.NaN, 0, -3, 100, 0, -3), "uncertain/nonfinite inputs fail open");
        culler.set(new Matrix4f(), 2, 0, 0);
        check(!culler.reject(100, 100, -100, 101, 100, -100), "unknown framebuffer dimensions disable rejection");
    }

    /** Enclose all possible normal directions, using the shader's separate float position multiplies. */
    private static boolean outsideShaderEnvelope(Vec3d a, Vec3d b, Matrix4f model, Matrix4f view,
                                                  Matrix4f projection, float width, int screenWidth, int screenHeight) {
        Vector4f first = shaderPosition(a, model, view, projection), second = shaderPosition(b, model, view, projection);
        for (int plane = 0; plane < 6; plane++) {
            boolean outside = true;
            for (Vector4f point : new Vector4f[]{first, second}) {
                double distance = plane == 0 ? point.w + point.x : plane == 1 ? point.w - point.x
                        : plane == 2 ? point.w + point.y : plane == 3 ? point.w - point.y
                        : plane == 4 ? point.w + point.z : point.w - point.z;
                double expansion = plane < 2 ? Math.abs(point.w) * width / screenWidth
                        : plane < 4 ? Math.abs(point.w) * width / screenHeight : 0;
                if (!(distance + expansion < 0)) outside = false;
            }
            if (outside) return true;
        }
        return false;
    }

    private static Vector4f shaderPosition(Vec3d point, Matrix4f model, Matrix4f view, Matrix4f projection) {
        Vector3f local = model.transformPosition((float) point.x, (float) point.y, (float) point.z, new Vector3f());
        Vector4f position = view.transform(new Vector4f(local, 1));
        position.x *= PredictionLineCuller.VIEW_SHRINK;
        position.y *= PredictionLineCuller.VIEW_SHRINK;
        position.z *= PredictionLineCuller.VIEW_SHRINK;
        return projection.transform(position);
    }

    private static void fadeAndOrder() {
        MatrixStack matrices = new MatrixStack();
        List<Vec3d> path = List.of(new Vec3d(-100, 0, -4), new Vec3d(-90, 0, -4), new Vec3d(-1, 0, -4),
                new Vec3d(1, .1, -4), new Vec3d(90, .2, -4), new Vec3d(100, .2, -4));
        try (PredictionRenderBatch reference = new PredictionRenderBatch(); PredictionRenderBatch current = new PredictionRenderBatch()) {
            for (float fade : new float[]{0, .5F, 2, 8, 99, 200}) {
                reference.begin(matrices, new Quaternionf(), PROJECTION, 800, 6, true);
                current.begin(matrices, new Quaternionf(), PROJECTION, 800, 6, true);
                current.cullLines(new Matrix4f(PROJECTION).scale(PredictionLineCuller.VIEW_SHRINK), 854, 480);
                reference.trail(path, Vec3d.ZERO, 0x804287C9, fade);
                current.trail(path, Vec3d.ZERO, 0x804287C9, fade);
                try (BuiltBuffer old = reference.endLines(); BuiltBuffer kept = current.endLines()) {
                    int stride = VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH.getVertexSize();
                    int segmentBytes = stride * 4, cursor = 0;
                    ByteBuffer a = old.getBuffer(), b = kept.getBuffer();
                    for (int offset = 0; offset < b.remaining(); offset += segmentBytes) {
                        while (cursor < a.remaining() && !sameSegment(a, cursor, b, offset, segmentBytes)) cursor += segmentBytes;
                        check(cursor < a.remaining(), "culling retains exact ordered vertices, fade alpha, packed normal and width without bridges");
                        cursor += segmentBytes;
                    }
                    check(kept.getDrawParameters().vertexCount() < old.getDrawParameters().vertexCount(),
                            "invisible offscreen segments save actual native vertex/upload work at every fade setting");
                    check(current.lineSegments() * 4 == kept.getDrawParameters().vertexCount(), "submitted line evidence matches the real native buffer");
                }
            }
        }
    }

    private static boolean sameSegment(ByteBuffer a, int offsetA, ByteBuffer b, int offsetB, int bytes) {
        for (int i = 0; i < bytes; i++) {
            if (a.get(offsetA + i) != b.get(offsetB + i)) return false;
        }
        return true;
    }

    private static void completeEntityBudgets() {
        for (int count : new int[]{1, 10, 50}) {
            try (PredictionRenderBatch batch = new PredictionRenderBatch()) {
                MatrixStack matrices = new MatrixStack();
                batch.begin(matrices, new Quaternionf(), PROJECTION, 800, 2, true);
                batch.cullLines(new Matrix4f(PROJECTION).scale(PredictionLineCuller.VIEW_SHRINK), 1920, 1080);
                int tested = 0;
                for (int entity = 0; entity < count; entity++) {
                    double x = (entity - (count - 1) * .5) * .01;
                    List<Vec3d> points = path(x, 300);
                    PredictionTrailSlice slice = new PredictionTrailSlice().prepare(result(points), points.getFirst().lerp(points.get(1), .5));
                    tested += slice.testedSegments();
                    batch.trail(slice, Vec3d.ZERO, -1, 0);
                    batch.sphere((float) x, 0, -3, .35F, 0xC0FFFFFF);
                    batch.glow((float) x, 0, -3, .7F, 0x70FFFFFF);
                }
                try (BuiltBuffer lines = batch.endLines(); BuiltBuffer bodies = batch.endMarkers(); BuiltBuffer glows = batch.endGlows()) {
                    check(lines.getDrawParameters().vertexCount() == count * 300 * 4, "all requested paths retain every one of 300 segments");
                    check(bodies.getDrawParameters().vertexCount() == count * 12 * 18 * 4, "all requested nearby markers retain full original sphere detail");
                    check(glows.getDrawParameters().vertexCount() == count * 4, "all requested glow quads remain present");
                    check(batch.lineSegments() == count * 300 && batch.rejectedLineSegments() == 0,
                            "1/10/50 all-visible workload has no entity cap or line quality cut");
                    check(batch.linePositionTransforms() == count * 301,
                            "shared endpoints need 301 exact position transforms instead of 600 per 300-segment path");
                    check(batch.spheres() == count && batch.glows() == count, "marker evidence includes every requested entity");
                    check(tested <= count * 16, "closest-segment work scales by 16 exact tests per live path rather than 300");
                    int bytes = lines.getBuffer().remaining() + bodies.getBuffer().remaining() + glows.getBuffer().remaining();
                    check(bytes == count * 41_520, "exact full-detail upload budget: expected=" + count * 41_520
                            + " actual=" + bytes + " lineStride=" + VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH.getVertexSize()
                            + " lineBytes=" + lines.getBuffer().remaining() + " markerBytes=" + bodies.getBuffer().remaining()
                            + " glowBytes=" + glows.getBuffer().remaining());
                    System.out.println("CPU geometry budget live=" + count + " lineSegments=" + batch.lineSegments()
                            + " sphereVertices=" + bodies.getDrawParameters().vertexCount() + " glowVertices="
                            + glows.getDrawParameters().vertexCount() + " bytes=" + bytes + " nearestTests=" + tested);
                }
                batch.begin(matrices, new Quaternionf(), PROJECTION, 800, 2, true);
                batch.cullLines(new Matrix4f(PROJECTION).scale(PredictionLineCuller.VIEW_SHRINK), 1920, 1080);
                for (int entity = 0; entity < count; entity++) {
                    List<Vec3d> points = path(100 + entity, 300);
                    batch.trail(new PredictionTrailSlice().prepare(result(points), points.getFirst()), Vec3d.ZERO, -1, 2);
                }
                check(batch.endLines() == null && batch.rejectedLineSegments() == count * 300,
                        "wholly offscreen tails avoid every native line upload without changing the simulation path");
            }
        }
    }

    private static void nativePayloadParity() {
        Random random = new Random(47450623);
        try (BufferAllocator oldAllocator = new BufferAllocator(4096); BufferAllocator allocator = new BufferAllocator(4096)) {
            PredictionLineBuffer packed = new PredictionLineBuffer(allocator);
            check(packed.end() == null, "an empty native writer owns no unfinished allocation");
            BufferBuilder reference = new BufferBuilder(oldAllocator, VertexFormat.DrawMode.LINES, VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH);
            // 80,000 vertices crosses the 16-bit index boundary, with repeated native reallocations.
            for (int segment = 0; segment < 20_000; segment++) {
                float x = segment % 13 == 0 ? -0F : random.nextFloat() * 400 - 200;
                float y = random.nextFloat() * 200 - 100, z = random.nextFloat() * -1000;
                float ex = x + random.nextFloat(), ey = y - random.nextFloat(), ez = z - random.nextFloat();
                float nx = random.nextFloat() * 4 - 2, ny = random.nextFloat() * 4 - 2, nz = random.nextFloat() * 4 - 2;
                if (segment % 29 == 0) nx = Float.NaN;
                float width = new float[]{1, 1.5F, 2, 4, 6, 8}[segment % 6];
                int a = random.nextInt(), b = random.nextInt();
                reference.vertex(x, y, z).color(a).normal(nx, ny, nz).lineWidth(width);
                reference.vertex(ex, ey, ez).color(b).normal(nx, ny, nz).lineWidth(width);
                packed.segment(x, y, z, ex, ey, ez, a, b, nx, ny, nz, width);
            }
            try (BuiltBuffer old = reference.end(); BuiltBuffer current = packed.end()) {
                check(old.getDrawParameters().equals(current.getDrawParameters()), "native writer preserves all vanilla draw/index metadata");
                check(current.getDrawParameters().indexType() == VertexFormat.IndexType.INT,
                        "complete large scenes use the correct index width without a vertex/entity cap");
                ByteBuffer a = old.getBuffer(), b = current.getBuffer();
                check(a.remaining() == b.remaining(), "native writer preserves the complete byte count");
                for (int i = 0; i < a.remaining(); i++) check(a.get(i) == b.get(i),
                        "every payload byte equals vanilla, including RGBA, clamped/NaN normals, all width bytes and duplication");
            }
        }
        try (PredictionRenderBatch batch = new PredictionRenderBatch()) {
            MatrixStack matrices = new MatrixStack();
            List<Vec3d> path = path(0, 2);
            batch.begin(matrices, new Quaternionf(), PROJECTION, 800, 2, true);
            batch.trail(path, Vec3d.ZERO, -1, 0);
            matrices.translate(1, 0, 0);
            batch.trail(path, Vec3d.ZERO, -1, 0);
            try (BuiltBuffer built = batch.endLines()) {
                int nextTrail = 2 * 4 * VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH.getVertexSize();
                check(built.getBuffer().getFloat(nextTrail) == built.getBuffer().getFloat(0) + 1,
                        "endpoint reuse cannot survive a caller's matrix change between trail calls");
            }
        }
    }

    static List<Vec3d> path(double x, int segments) {
        List<Vec3d> points = new ArrayList<>();
        for (int i = 0; i <= segments; i++) points.add(new Vec3d(x, .2 - i * .0005, -3 - i * .1));
        return points;
    }

    static Predictions.TrajectoryResult result(List<Vec3d> path) {
        return new Predictions.TrajectoryResult(path, path.getLast(), HitResult.Type.BLOCK, Direction.UP, null);
    }

    private static Matrix4f projection(float fov, float aspect) {
        return new Matrix4f().perspective((float) Math.toRadians(fov), aspect, .05F, 1024);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
