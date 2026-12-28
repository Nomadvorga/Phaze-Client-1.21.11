package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.implement.features.modules.hud.MinimapSurface.View;
import vorga.phazeclient.implement.waypoints.Waypoint;

import java.util.List;

public final class MinimapWaypointChecks {
    public static void main(String[] args) {
        checkMarkerRange();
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
        var selected = pins.hit(34.8, 46.4);
        pins.clear();
        pins.clear();
        check(selected.point == null && pins.hit(34.8, 46.4) == null, "disconnect clears waypoint references and hit targets");
        pins.project(rotated, List.of(place), 100, false);
        check(pins.hit(-6, 10).point == place, "map is reusable after a resource reload");
    }

    private static void checkMarkerRange() {
        View full = new View(384, 384, 180, -30, 1, 1, 0, false, 0, 0);
        check(full.markerRangeSquared() > 80 * 80, "full map must ignore a 4-chunk HUD size");
        check(full.extent(180, 180, 2) < 1 && full.markerRangeSquared() >= 2 * 180 * 180,
                "full map corners");
        View zoomed = new View(384, 384, 180, -30, 8, 1, 0, false, 0, 0);
        check(zoomed.markerRangeSquared() < 80 * 80 && zoomed.markerRangeSquared() > 2 * 23 * 23,
                "zoomed map filters distant mobs without cutting corners");
        View circle = new View(128, 128, 0, 0, 2, 0, 1, true, 0, 0);
        check(circle.markerRangeSquared() == 48 * 48, "circle radius plus interpolation margin");
        View rotated = new View(192, 48, 0, 0, 1, 0, 1, false, 0, 0);
        check(rotated.markerRangeSquared() > 90 * 90 + 20 * 20, "rotated oblong corner");
    }

    private static Waypoint point(long id, double x, double z) {
        return new Waypoint(id, "Camp", "minecraft:overworld", x, 65, z, -1, true, false, false, true, 0, 0);
    }

    private static void check(boolean success, String name) {
        if (!success) throw new AssertionError(name);
    }
}
