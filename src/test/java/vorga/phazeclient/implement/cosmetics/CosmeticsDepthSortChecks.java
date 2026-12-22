package vorga.phazeclient.implement.cosmetics;

import java.util.Arrays;
import java.util.Random;

public final class CosmeticsDepthSortChecks {
    public static void main(String[] args) {
        int capacity = 20000, checks = 0;
        int[] keys = new int[capacity], order = new int[capacity], work = new int[capacity], counts = new int[256];
        Random random = new Random(0x5048415A45L);
        float[] special = {Float.NEGATIVE_INFINITY, -Float.MAX_VALUE, -1, -Float.MIN_VALUE,
                -0.0f, 0.0f, Float.MIN_VALUE, 1, Float.MAX_VALUE, Float.POSITIVE_INFINITY,
                Float.NaN, Float.intBitsToFloat(0xFFC01234)};
        for (int size : new int[]{0, 1, 2, 31, 256, 4096, capacity, 17, 1, 8192}) {
            for (int pattern = 0; pattern < 4; pattern++) {
                float[] depths = new float[size];
                Integer[] expected = new Integer[size];
                for (int i = 0; i < size; i++) {
                    depths[i] = switch (pattern) {
                        case 0 -> Float.intBitsToFloat(random.nextInt());
                        case 1 -> special[i % special.length];
                        case 2 -> (i / 7) % 19;
                        default -> 42;
                    };
                    keys[i] = CosmeticsDepthSort.key(depths[i]);
                    order[i] = i;
                    expected[i] = i;
                }
                Arrays.sort(expected, (a, b) -> Float.compare(depths[b], depths[a]));
                CosmeticsDepthSort.sort(keys, order, work, counts, size);
                for (int i = 0; i < size; i++) {
                    if (order[i] != expected[i]) throw new AssertionError(
                            "Unstable depth order: size=" + size + " pattern=" + pattern + " position=" + i);
                    checks++;
                }
            }
        }
        System.out.println("Cosmetics depth ordering checks passed: " + checks);
    }
}
