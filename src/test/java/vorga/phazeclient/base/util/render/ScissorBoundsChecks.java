package vorga.phazeclient.base.util.render;

/** Runs against the exact conversion used by ScissorManager, without a GL context. */
public final class ScissorBoundsChecks {
    public static void main(String[] args) {
        equal(ScissorBounds.physical(20.25, 21.5, 64, 64, 1, 200), new ScissorBounds(20, 114, 65, 65));
        equal(ScissorBounds.physical(10.25, 5.75, 3.5, 2.5, 2, 100), new ScissorBounds(20, 83, 8, 6));
        equal(ScissorBounds.physical(0.2, 0.2, 1.1, 1.1, 1.5, 20), new ScissorBounds(0, 18, 2, 2));
        equal(ScissorBounds.physical(-0.75, -0.75, 2, 2, 2, 100), new ScissorBounds(0, 97, 3, 5));
        // A disjoint nested intersection remains empty, even when its origin is fractional.
        check(ScissorBounds.physical(5.25, 6.25, 0, 4, 2, 100).width() == 0, "empty x remains empty");
        check(ScissorBounds.physical(5.25, 6.25, 4, 0, 2, 100).height() == 0, "empty y remains empty");
        for (double scale : new double[]{1, 1.5, 2, 3, 4}) {
            for (double origin : new double[]{0, 0.01, 0.25, 0.5, 0.99, 14.2}) {
                ScissorBounds box = ScissorBounds.physical(origin, origin, 7.3, 7.3, scale, 1000);
                check(box.x() <= origin * scale, "left expands outward");
                check(box.x() + box.width() >= (origin + 7.3) * scale, "right expands outward");
                check(box.y() <= 1000 - (origin + 7.3) * scale, "bottom expands outward");
                check(box.y() + box.height() >= 1000 - origin * scale, "top expands outward");
            }
        }
        System.out.println("Scissor physical fractional bounds checks passed");
    }
    private static void equal(ScissorBounds actual, ScissorBounds expected) {
        check(actual.equals(expected), actual + " != " + expected);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
