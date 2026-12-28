package vorga.phazeclient.implement.waypoints;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.text.StringVisitable;
import net.minecraft.text.Text;
import org.joml.Matrix4f;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Check the render-side caches and vertex payload without opening a client or creating a GL context. */
public final class WaypointRenderingChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        try {
            sortOrder();
            labelChanges();
            rectangleColors();
        } finally {
            WaypointRenderer.clear();
        }
        System.out.println("Waypoint rendering checks passed: " + checks);
    }

    private static void sortOrder() throws Exception {
        Method add = method("add", int.class, int.class, int.class, String.class, int.class,
                boolean.class, boolean.class, boolean.class, boolean.class, double.class);
        Method sort = method("sortFarToNear");
        Field count = field(WaypointRenderer.class, "count"), order = field(WaypointRenderer.class, "order");
        Field pool = field(WaypointRenderer.class, "POOL");
        Random random = new Random(369);
        for (int size : new int[]{1, 10, 25, 50, 100, 100, 100, 25, 1, 0, 100}) {
            count.setInt(null, 0);
            Integer[] expected = new Integer[size];
            int[] distances = new int[size];
            for (int i = 0; i < size; i++) {
                expected[i] = i;
                distances[i] = random.nextInt(9); // Many ties, including after the previous order changed.
                add.invoke(null, i, 0, 0, "Base", -1, true, false, false, false, (double) distances[i]);
            }
            Arrays.sort(expected, (a, b) -> Integer.compare(distances[b], distances[a]));
            sort.invoke(null);
            Object[] actual = (Object[]) order.get(null);
            List<?> marks = (List<?>) pool.get(null);
            for (int i = 0; i < size; i++) {
                check(actual[i] == marks.get(expected[i]), "stable far-to-near order preserves ties and all points");
            }
        }
        WaypointRenderer.clear();
        check(count.getInt(null) == 0 && ((List<?>) pool.get(null)).isEmpty(), "disconnect retires all old bearings");
        for (Object point : (Object[]) order.get(null)) check(point == null, "sorted array releases label references");
    }

    private static void labelChanges() throws Exception {
        Method add = method("add", int.class, int.class, int.class, String.class, int.class,
                boolean.class, boolean.class, boolean.class, boolean.class, double.class);
        add.invoke(null, 0, 0, 0, "Camp", -1, true, false, false, false, 100.0);
        Object mark = ((List<?>) field(WaypointRenderer.class, "POOL").get(null)).getFirst();
        Class<?> type = mark.getClass();
        Method update = method("updateLabel", type, TextRenderer.class);
        Field label = field(type, "labelTextObject");
        TextRenderer font = new TextRenderer(null) {
            @Override public int getWidth(StringVisitable value) { return value.getString().length(); }
        };
        update.invoke(null, mark, font);
        Object original = label.get(mark);
        field(type, "meters").setDouble(mark, 23.9);
        update.invoke(null, mark, font);
        check(original == label.get(mark), "name-only label survives a change of distance");
        field(type, "distance").setBoolean(mark, true);
        update.invoke(null, mark, font);
        check("Camp [23m]".equals(((Text) label.get(mark)).getString()), "distance becomes visible immediately");
        field(type, "text").setBoolean(mark, false);
        update.invoke(null, mark, font);
        Object distance = label.get(mark);
        field(type, "name").set(mark, "Other");
        update.invoke(null, mark, font);
        check(distance == label.get(mark) && "[23m]".equals(((Text) distance).getString()),
                "distance-only label survives a change of hidden name");
        field(type, "distance").setBoolean(mark, false);
        check(Boolean.FALSE.equals(update.invoke(null, mark, font)), "hidden text never emits a stale label");
    }

    private static void rectangleColors() throws Exception {
        Method rect = method("rect", BufferBuilder.class, Matrix4f.class,
                float.class, float.class, float.class, float.class, int.class);
        Matrix4f matrix = new Matrix4f().translate(7, -1, 5).rotateXYZ(.1F, .3F, .7F).scale(.2F, -.2F, .2F);
        try (BufferAllocator a = new BufferAllocator(16384); BufferAllocator b = new BufferAllocator(16384)) {
            BufferBuilder actual = new BufferBuilder(a, VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            BufferBuilder reference = new BufferBuilder(b, VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            for (int alpha = 0; alpha <= 255; alpha++) {
                int color = alpha << 24 | (255 - alpha) << 16 | alpha << 8 | 0xBA;
                rect.invoke(null, actual, matrix, -3F, 1F, 2F, 9F, color);
                float red = (255 - alpha) / 255F, green = alpha / 255F, blue = 0xBA / 255F;
                reference.vertex(matrix, -3, 1, 0).color(red, green, blue, alpha / 255F);
                reference.vertex(matrix, -3, 9, 0).color(red, green, blue, alpha / 255F);
                reference.vertex(matrix, 2, 9, 0).color(red, green, blue, alpha / 255F);
                reference.vertex(matrix, 2, 1, 0).color(red, green, blue, alpha / 255F);
            }
            try (BuiltBuffer before = reference.end(); BuiltBuffer after = actual.end()) {
                check(before.getBuffer().mismatch(after.getBuffer()) == -1,
                        "packed colors preserve all 256 fade steps, vertex winding and positions");
            }
        }
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... arguments) throws Exception {
        Method method = WaypointRenderer.class.getDeclaredMethod(name, arguments);
        method.setAccessible(true);
        return method;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
}
