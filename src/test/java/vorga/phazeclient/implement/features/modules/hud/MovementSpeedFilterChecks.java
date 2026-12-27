package vorga.phazeclient.implement.features.modules.hud;

public final class MovementSpeedFilterChecks {
    public static void main(String[] args) {
        interpolate();
        average();
        cadence();
        sparseTicks();
        fastMovement();
        resets();
        System.out.println("Movement speed interpolation, averaging, sparse ticks, fast movement and reset checks passed");
    }

    private static void interpolate() {
        var filter = new MovementSpeedFilter();
        expect(speed(filter, 0, 0, 0, 0, 0), 0, "stationary");
        for (int frame = 0; frame <= 6; frame++) {
            float phase = frame / 6.0F;
            expect(speed(filter, 1, phase, 0, 0, .3), frame, "120 Hz acceleration");
            expect(speed(filter, 1, phase, 0, 0, .3), frame, "duplicate composition");
        }
        expect(speed(filter, 2, 0, 0, .3, .6), 6, "tick continuity");
        expect(speed(filter, 2, .75F, 0, .3, .6), 6, "constant speed");
        expect(speed(filter, 3, .5F, 0, .6, .6), 3, "deceleration");
        expect(speed(filter, 4, 0, 0, .6, .6001), 0, "stopped");
        expect(speed(filter, 4, 1, 0, .6, .6001), 0, "noise cutoff");
    }

    private static void average() {
        var filter = new MovementSpeedFilter();
        speed(filter, 0, 0, 8, 0, 0);
        speed(filter, 1, 0, 8, 0, .5);
        expect(speed(filter, 2, .5F, 8, .5, 1), 0, "125 ms boundary");
        expect(speed(filter, 3, .75F, 8, 1, 1.5), 2.5, "halfway to first average");
        expect(speed(filter, 5, 0, 8, 2, 2.5), 5, "first average");
        expect(speed(filter, 7, .5F, 8, 3, 3.5), 7.5, "second average");
        expect(speed(filter, 7, .5F, 50, 3, 3.5), 10, "new rate baseline");
        expect(speed(filter, 8, .6F, 50, 3.5, 3.5), 5, "50 Hz boundary");
        expect(speed(filter, 8, .8F, 50, 3.5, 3.5), 3.75, "sub-tick interpolation");
        expect(speed(filter, 8, .8F, 0, 3.5, 3.5), 0, "average disabled");
    }

    private static void cadence() {
        for (int rate : new int[] {0, 1, 7, 8, 20, 37, 50}) {
            var sparse = new MovementSpeedFilter();
            var dense = new MovementSpeedFilter();
            double x = 0;
            for (int tick = 0; tick < 200; tick++) {
                double next = x + (tick % 7) * .05;
                for (int frame = 0; frame < 12; frame++) {
                    float phase = frame / 12.0F;
                    double actual = speed(dense, tick, phase, rate, x, next);
                    if (frame == 9) {
                        expect(speed(sparse, tick, phase, rate, x, next), actual, "20 vs 240 FPS at " + rate);
                    }
                }
                x = next;
            }
        }
    }

    private static void sparseTicks() {
        for (int rate : new int[] {0, 1, 7, 8, 20, 37, 50}) {
            var sparse = new MovementSpeedFilter();
            var dense = new MovementSpeedFilter();
            double x = 0;
            for (int tick = 0; tick <= 120; tick++) {
                // Each four-tick interval has a known constant velocity, including full stops.
                double next = x + ((tick + 3) / 4 % 3) * .25;
                for (int frame = 0; frame < 6; frame++) {
                    float phase = frame / 6.0F;
                    double actual = speed(dense, tick, phase, rate, x, next);
                    if (tick % 4 == 0 && frame == 1) {
                        expect(speed(sparse, tick, phase, rate, x, next), actual, "5 vs 120 FPS at " + rate);
                    }
                }
                x = next;
            }
        }

        var filter = new MovementSpeedFilter();
        speed(filter, 0, 0, 0, 0, .25);
        expect(speed(filter, 4, 0, 0, 1.75, 1.75), 10, "start at last skipped velocity");
        expect(speed(filter, 4, .5F, 0, 1.75, 1.75), 5, "decelerate after skipped ticks");
        expect(speed(filter, 6, 0, 0, 501.75, 502), 5, "ignore teleport in skipped tick");
        expect(speed(filter, 26, .5F, 0, 602, 602), 0, "ignore teleport diluted over skipped ticks");
    }

    private static void fastMovement() {
        for (int rate : new int[] {0, 7, 50}) {
            var filter = new MovementSpeedFilter();
            expect(speed(filter, 0, 0, rate, 0, 12), 0, "unconfirmed fast step");
            expect(speed(filter, 0, 1, rate, 0, 12), 0, "same tick cannot confirm itself");
            expect(speed(filter, 1, 0, rate, 12, 24), 240, "continuous fast steps");
            expect(speed(filter, 2, .75F, rate, 24, 36), 240, "hold fast movement");
            expect(speed(filter, 8, .5F, rate, 96, 108), 240, "sparse fast movement");
            expect(speed(filter, 9, 0, rate, 108, 608), 0, "isolated spike at speed");
            expect(speed(filter, 10, 0, rate, 608, 108), 0, "spike reversal");
            expect(speed(filter, 11, 0, rate, 108, 108.5), 10, "recover after spike reversal");
            filter.reset();
            speed(filter, 0, 0, rate, 0, 12);
            expect(speed(filter, 1, .5F, rate, 312, 324), 0, "disconnected fast steps");
            filter.reset();
            expect(speed(filter, 2, 0, rate, 324, 336), 0, "reset discards pending step");
        }

        var filter = new MovementSpeedFilter();
        expect(speed(filter, 0, 0, 0, 0, 7.5), 150, "approach fast movement");
        expect(speed(filter, 1, 0, 0, 7.5, 16), 150, "cross threshold continuously");
        expect(speed(filter, 1, .5F, 0, 7.5, 16), 160, "interpolate across threshold");
        expect(speed(filter, 2, 0, 0, 16, 26), 170, "accelerate above threshold");
        expect(speed(filter, 2, .5F, 0, 16, 26), 185, "interpolate above threshold");
        expect(speed(filter, 2, .75F, 8, 16, 26), 200, "preserve confirmed motion on rate change");
        filter.reset();
        speed(filter, 0, 0, 0, 0, 0);
        expect(speed(filter, 3, 0, 0, 24, 36), 240, "skipped steps confirm fast motion");
        filter.reset();
        filter.sample(0, 0, 0, false, 0, 0, 0, 0, 0, 12, 9);
        expect(filter.sample(1, 1, 0, false, 0, 0, 12, 9, 0, 24, 18), 300, "fast diagonal");
        expect(filter.sample(2, 1, 0, true, 0, 0, 12, 9, 0, 24, 18), 180, "project confirmed motion");
    }

    private static void resets() {
        var filter = new MovementSpeedFilter();
        expect(filter.sample(0, 0, 0, false, 0, 0, 0, 0, .3, .4, 0), 10, "vertical motion");
        expect(filter.sample(0, 0, 0, true, 0, 0, 0, 0, .3, .4, 0), 6, "ground only");
        expect(filter.sample(1, 1, 0, true, 0, .3, .4, 0, .4, 128, 0), 0, "vertical teleport");
        expect(speed(filter, 2, 0, 8, 10, 10.5), 10, "new average");
        expect(speed(filter, 2, .5F, 8, 300, 300), 0, "same-tick correction");
        expect(speed(filter, 3, .5F, 8, 100, 100.2), 4, "both endpoints replaced");
        expect(speed(filter, 5, .5F, 8, 900, 900), 0, "teleport between frames");
        expect(speed(filter, 6, 0, 8, 900, 1200), 0, "discard position spike");
        expect(speed(filter, 7, 0, 8, 1200, 1200.5), 10, "resume without spike");
        filter.reset();
        expect(speed(filter, 8, 0, 8, 1200.5, 1200.5), 0, "world or player reset");
        expect(filter.sample(3_000_000_000L, 9, 0, false, 8, 1200.5, 0, 0, 1201, 0, 0), 10, "idle timeout");
        expect(speed(filter, 0, 0, 8, 1201, 1201), 0, "clock rollback");
        expect(speed(filter, 0, .25F, 8, 1200.5, 1201), 10, "previous endpoint corrected");
        expect(speed(filter, 1, 0, 8, 1201, Double.NaN), 0, "invalid measurement");
    }

    private static double speed(MovementSpeedFilter filter, int age, float phase, int rate, double x, double nextX) {
        long now = age * 50_000_000L + Math.round(phase * 50_000_000.0);
        return filter.sample(now, age, phase, false, rate, x, 0, 0, nextX, 0, 0);
    }

    private static void expect(double actual, double expected, String label) {
        if (!(Math.abs(actual - expected) < 1.0e-6)) {
            throw new AssertionError(label + " expected " + expected + ", got " + actual);
        }
    }
}
