package vorga.phazeclient.implement.hitrange;

import com.sun.management.ThreadMXBean;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;
import vorga.phazeclient.implement.features.modules.overlay.HitRange;

import java.lang.invoke.MethodHandle;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;

public final class HitRangeHotPathChecks {
    private static final float Y = 0.125F, OUTLINE_EPSILON = 0.0015F;
    private static int checks, textReads;
    private static volatile long sink;

    public static void main(String[] args) throws Throwable {
        HitRange config = HitRange.getInstance();
        String oldMode = config.renderMode.getSelected();
        float oldSegments = config.circleSegments.getValue(), oldRadius = config.radius.getValue(), oldThickness = config.thickness.getValue();
        try {
            colorParity();
            names();
            config.circleSegments.setValue(60); config.radius.setValue(3); config.thickness.setValue(0.15F);
            for (String mode : new String[]{"Line", "Thick", "Filled"}) {
                config.renderMode.setSelected(mode);
                for (boolean transformed : new boolean[]{false, true}) {
                    for (int population : new int[]{1, 10, 50}) population(mode, transformed, population);
                    emissionAllocation(mode, transformed);
                    if (mode.equals("Filled")) {
                        for (int mask = 0; mask < 4; mask++) combinedDisc(transformed, mask);
                    }
                }
            }
            config.circleSegments.setValue(180);
            for (boolean transformed : new boolean[]{false, true}) combinedDisc(transformed, 3);
        } finally {
            config.renderMode.setSelected(oldMode); config.circleSegments.setValue(oldSegments);
            config.radius.setValue(oldRadius); config.thickness.setValue(oldThickness);
        }
        System.out.println("Hit Range hot-path checks passed: " + checks + " (1/10/50/100 complete circles; no GL)");
    }

    private static void colorParity() {
        for (int alpha = 0; alpha <= 255; alpha++) {
            int color = alpha << 24 | 0x4080C0;
            for (int percent = 0; percent <= 100; percent++) {
                float opacity = percent / 100.0F;
                int expected = MathHelper.clamp(Math.round(opacity * 255.0F), 0, 255) << 24 | color & 0x00FFFFFF;
                check(HitRangeCircleRenderer.outlineColor(color, opacity) == expected, "independent filled-outline alpha and unchanged RGB");
            }
        }
        for (float opacity : new float[]{-1, 2, Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY}) {
            int expected = MathHelper.clamp(Math.round(opacity * 255.0F), 0, 255) << 24 | 0x123456;
            check(HitRangeCircleRenderer.outlineColor(0x00123456, opacity) == expected, "same clamp/round edge behavior");
        }
    }

    private static void names() {
        Text playerName = text("player-name"), displayName = text("display-name");
        textReads = 0;
        check(HitRangeCircleRenderer.colorName(playerName, displayName, -123, false) == null && textReads == 0,
                "normal colors never flatten player/display names");
        check("player-name".equals(HitRangeCircleRenderer.colorName(playerName, displayName, -123, true)) && textReads == 1,
                "player-name priority and one text access");
        check("display-name".equals(HitRangeCircleRenderer.colorName(null, displayName, -123, true)) && textReads == 2,
                "display-name fallback unchanged");
        check("-123".equals(HitRangeCircleRenderer.colorName(null, null, -123, true)) && textReads == 2,
                "integer ID fallback unchanged");
    }

    private static Text text(String value) {
        return (Text) Proxy.newProxyInstance(Text.class.getClassLoader(), new Class<?>[]{Text.class}, (proxy, method, arguments) -> {
            if (method.getName().equals("getString")) { textReads++; return value; }
            throw new AssertionError("Unexpected text access: " + method.getName());
        });
    }

    private static void population(String mode, boolean transformed, int population) throws Throwable {
        MatrixStack[] matrices = matrices(population, transformed);
        compareStream(mode, matrices, Y, 0x804080C0);
        if (mode.equals("Filled")) compareStream("Line", matrices, Y + OUTLINE_EPSILON, 0xFF4080C0);
    }

    private static void combinedDisc(boolean transformed, int mask) {
        var legacy = new HitRangeGeometryChecks.LegacyGeometry(HitRange.getInstance());
        try (BufferAllocator a = new BufferAllocator(1048576); BufferAllocator b = new BufferAllocator(1048576);
             BufferAllocator c = new BufferAllocator(1048576); BufferAllocator d = new BufferAllocator(1048576)) {
            BufferBuilder oldFill = new BufferBuilder(a, HitRangeGeometryChecks.drawMode("Filled"), VertexFormats.POSITION_COLOR);
            BufferBuilder oldLines = new BufferBuilder(b, HitRangeGeometryChecks.drawMode("Line"), VertexFormats.POSITION_COLOR);
            BufferBuilder newFill = new BufferBuilder(c, HitRangeGeometryChecks.drawMode("Filled"), VertexFormats.POSITION_COLOR);
            BufferBuilder newLines = new BufferBuilder(d, HitRangeGeometryChecks.drawMode("Line"), VertexFormats.POSITION_COLOR);
            boolean fill = (mask & 1) != 0, lines = (mask & 2) != 0;
            for (MatrixStack matrix : matrices(100, transformed)) {
                if (fill) legacy.emit("Filled", matrix, oldFill, Y, 0x804080C0);
                if (lines) legacy.emit("Line", matrix, oldLines, Y + OUTLINE_EPSILON, 0xFF4080C0);
                HitRangeCircleRenderer.drawFilledCircle(matrix, fill ? newFill : null, lines ? newLines : null,
                        Y, 0x804080C0, 0xFF4080C0);
            }
            compareLayer(oldFill, newFill, fill);
            compareLayer(oldLines, newLines, lines);
        }
    }

    private static void compareLayer(BufferBuilder oldLayer, BufferBuilder newLayer, boolean visible) {
        try (BuiltBuffer expected = oldLayer.endNullable(); BuiltBuffer actual = newLayer.endNullable()) {
            check(visible ? actual != null && expected != null && expected.getDrawParameters().equals(actual.getDrawParameters())
                            && expected.getBuffer().mismatch(actual.getBuffer()) == -1 : actual == null && expected == null,
                    "paired disc and outline preserve both independent 100-player streams and omit transparent layers");
        }
    }

    private static void compareStream(String mode, MatrixStack[] matrices, float y, int color) throws Throwable {
        MethodHandle emit = HitRangeGeometryChecks.emitter(mode);
        HitRangeGeometryChecks.LegacyGeometry legacy = new HitRangeGeometryChecks.LegacyGeometry(HitRange.getInstance());
        try (BufferAllocator a = new BufferAllocator(262144); BufferAllocator b = new BufferAllocator(262144)) {
            BufferBuilder before = new BufferBuilder(a, HitRangeGeometryChecks.drawMode(mode), VertexFormats.POSITION_COLOR);
            BufferBuilder after = new BufferBuilder(b, HitRangeGeometryChecks.drawMode(mode), VertexFormats.POSITION_COLOR);
            for (MatrixStack matrix : matrices) {
                legacy.emit(mode, matrix, before, y, color);
                emit.invokeExact(matrix, after, y, color);
            }
            try (BuiltBuffer original = before.end(); BuiltBuffer current = after.end()) {
                int perCircle = mode.equals("Line") ? 120 : mode.equals("Thick") ? 240 : 180;
                check(current.getDrawParameters().vertexCount() == matrices.length * perCircle, "all requested circles emitted: " + matrices.length + " " + mode);
                check(original.getDrawParameters().equals(current.getDrawParameters()), "unchanged population topology");
                check(original.getBuffer().mismatch(current.getBuffer()) == -1, "bit-identical multi-circle stream, " + mode);
                if (mode.equals("Thick")) {
                    original.sortQuads(a, com.mojang.blaze3d.systems.VertexSorter.BY_DISTANCE);
                    current.sortQuads(b, com.mojang.blaze3d.systems.VertexSorter.BY_DISTANCE);
                    check(original.getSortedBuffer().mismatch(current.getSortedBuffer()) == -1, "unchanged 1/10/50-circle transparent sorting");
                }
                sink += current.getDrawParameters().vertexCount();
            }
        }
    }

    private static MatrixStack[] matrices(int count, boolean transformed) {
        MatrixStack[] matrices = new MatrixStack[count];
        for (int i = 0; i < count; i++) {
            MatrixStack matrix = matrices[i] = new MatrixStack();
            matrix.translate((i % 10) * 5.375 - 24.0625, (i % 3) * 0.03125 - 2.5625, (i / 10) * 4.125 - 18.25);
            if (transformed) matrix.multiplyPositionMatrix(new Matrix4f().rotateXYZ(0.13F, 1.27F, -0.45F).scale(0.35F, 1.75F, 2.25F));
        }
        return matrices;
    }

    private static void emissionAllocation(String mode, boolean transformed) throws Throwable {
        var baseBean = ManagementFactory.getThreadMXBean();
        if (!(baseBean instanceof ThreadMXBean bean) || !bean.isThreadAllocatedMemorySupported())
            throw new AssertionError("This allocation check requires a JVM with thread allocation counters");
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        MethodHandle emit = HitRangeGeometryChecks.emitter(mode);
        MatrixStack[] matrices = matrices(50, transformed);
        try (BufferAllocator allocator = new BufferAllocator(262144)) {
            for (int frame = 0; frame < 1000; frame++) {
                BufferBuilder builder = new BufferBuilder(allocator, HitRangeGeometryChecks.drawMode(mode), VertexFormats.POSITION_COLOR);
                for (MatrixStack matrix : matrices) emit.invokeExact(matrix, builder, Y, 0x804080C0);
                try (BuiltBuffer built = builder.end()) { sink += built.getDrawParameters().vertexCount(); }
                allocator.clear();
            }
            long allocated = 0, thread = Thread.currentThread().threadId();
            for (int frame = 0; frame < 100; frame++) {
                BufferBuilder builder = new BufferBuilder(allocator, HitRangeGeometryChecks.drawMode(mode), VertexFormats.POSITION_COLOR);
                long start = bean.getThreadAllocatedBytes(thread);
                for (MatrixStack matrix : matrices) emit.invokeExact(matrix, builder, Y, 0x804080C0);
                allocated += bean.getThreadAllocatedBytes(thread) - start;
                try (BuiltBuffer built = builder.end()) { sink += built.getDrawParameters().vertexCount(); }
                allocator.clear();
            }
            double bytesPerCircle = allocated / 5000.0;
            check(bytesPerCircle <= 1.0, "emission allocation budget <= 1 B/circle: " + mode + " was " + bytesPerCircle);
            System.out.println("Emission heap: " + mode + ", " + (transformed ? "rotated" : "translated") + " = " + bytesPerCircle + " B/circle");
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
