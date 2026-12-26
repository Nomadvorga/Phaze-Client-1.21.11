package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.implement.features.modules.hud.MinimapSurface.View;
import vorga.phazeclient.implement.waypoints.Waypoint;

import java.util.List;

public final class MinimapWaypointChecks {
    public static void main(String[] args) {
        MinimapWaypoints pins = new MinimapWaypoints();
        View rotated = new View(128, 80, 100, -200, 2, 0, 1, false, 1, 0);
        Waypoint place = point(1, 105, -197);
        Waypoint over = point(2, 105, -197);
        pins.project(rotated, List.of(place, over), 100, false);
        check(pins.hit(-6, 10).point == over, "frontmost waypoint after rotation");
        check(pins.hit(-1.5, 14.5) != null && pins.hit(-1.49, 10) == null, "nine-pixel hit target");
        pins.project(rotated, List.of(place.withDisplayBits(0)), 100, true);
        check(pins.hit(-6, 10) == null, "hidden waypoints clear the hit target");
        Waypoint far = point(3, 150, -200);
        pins.project(rotated, List.of(far), 50, true);
        check(pins.hit(0, 34).pinned, "rectangular edge");
        pins.project(rotated, List.of(far), 49, true);
        check(pins.hit(0, 34) == null, "maximum distance");
        pins.project(rotated, List.of(far), 100, false);
        check(pins.hit(0, 34) == null, "off-map points disabled");
        View round = new View(128, 128, 0, 0, 1, 1, 0, true, 1, 0);
        pins.project(round, List.of(point(4, 60, 80)), 100, true);
        check(pins.hit(34.8, 46.4).pinned, "circular edge");
    }

    private static Waypoint point(long id, double x, double z) {
        return new Waypoint(id, "Camp", "minecraft:overworld", x, 65, z, -1, true, false, false, true, 0, 0);
    }

    private static void check(boolean success, String name) {
        if (!success) throw new AssertionError(name);
    }
}
