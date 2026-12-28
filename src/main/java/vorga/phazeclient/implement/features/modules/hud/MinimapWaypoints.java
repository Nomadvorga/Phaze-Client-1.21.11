package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.chunk.ChunkStatus;
import vorga.phazeclient.implement.features.modules.hud.MinimapSurface.View;
import vorga.phazeclient.implement.waypoints.Waypoint;
import vorga.phazeclient.implement.waypoints.WaypointStore;

import java.util.List;

/** One projection for painting and hit testing. Positions are in map pixels relative to its centre. */
final class MinimapWaypoints {
    private static final double INSET = 6;
    private static final double HALF_SIZE = 4.5;
    private final Pin[] pins = new Pin[WaypointStore.MAX_PER_WORLD];
    private int count;

    static final class Pin {
        Waypoint point;
        double x, y;
        boolean pinned;
    }

    void clear() {
        while (count > 0) pins[--count].point = null;
    }

    void project(View view, List<Waypoint> points, double range, boolean distant) {
        int previous = count;
        count = 0;
        for (int i = 0; i < points.size(); i++) {
            Waypoint point = points.get(i);
            if (point.displayBits() == 0) continue;
            double dx = point.x() - view.x(), dz = point.z() - view.z();
            if (dx * dx + dz * dz > range * range) continue;
            double x = view.projectX(dx, dz), y = view.projectY(dx, dz);
            double extent = view.extent(x, y, INSET);
            if (extent > 1 && !distant) continue;
            Pin pin = pins[count];
            if (pin == null) pins[count] = pin = new Pin();
            pin.point = point;
            pin.pinned = extent > 1;
            pin.x = x / Math.max(1, extent);
            pin.y = y / Math.max(1, extent);
            count++;
        }
        for (int i = count; i < previous; i++) pins[i].point = null;
    }

    Pin hit(double x, double y) {
        for (int i = count - 1; i >= 0; i--) {
            Pin pin = pins[i];
            if (Math.abs(x - pin.x) <= HALF_SIZE && Math.abs(y - pin.y) <= HALF_SIZE) return pin;
        }
        return null;
    }

    void draw(DrawContext context, Waypoint hidden) {
        for (int i = 0; i < count; i++) {
            Pin pin = pins[i];
            if (pin.point != hidden) drawPin(context, pin.x, pin.y, pin.point.color(), pin.pinned);
        }
    }

    static void drawPin(DrawContext context, double x, double y, int color, boolean pinned) {
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate((float) x, (float) y);
            if (pinned) {
                matrices.rotate((float) Math.atan2(x, -y));
                matrices.scale(1.4f, 1);
                MinimapSurface.symbol(context, 5.4f, 0xEE101218, true);
                matrices.translate(0, .65f);
                MinimapSurface.symbol(context, 3.45f, color, true);
            } else {
                matrices.rotate((float) Math.PI);
                matrices.scale(1.5f, 1);
                MinimapSurface.symbol(context, 5.4f, 0xEE101218, true);
                matrices.scale(1 / 1.5f, 1);
                matrices.translate(0, 1);
                MinimapSurface.symbol(context, 3.55f, 0xFF101218, false);
                MinimapSurface.symbol(context, 2.55f, color, false);
            }
        } finally { matrices.popMatrix(); }
    }

    /** Stay on the original vertical layer where possible. Never request terrain for an unloaded chunk. */
    static double landingY(ClientWorld world, double x, double z, double originalY) {
        int bx = MathHelper.floor(x), bz = MathHelper.floor(z);
        var chunk = world.getChunkManager().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false);
        if (chunk == null) return originalY;
        int bottom = world.getBottomY(), top = world.getTopYInclusive();
        int start = MathHelper.clamp(MathHelper.floor(originalY), bottom, top);
        BlockPos.Mutable cursor = new BlockPos.Mutable(bx, start, bz);
        boolean air = chunk.getBlockState(cursor).isAir();
        int step = air ? -1 : 1;
        for (int y = start + step; y >= bottom && y <= top; y += step) {
            if (chunk.getBlockState(cursor.set(bx, y, bz)).isAir() != air) return air ? y + 1 : y;
        }
        return originalY;
    }
}
