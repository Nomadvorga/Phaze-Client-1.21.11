package vorga.phazeclient.implement.cosmetics;

import java.util.Arrays;

final class CosmeticsDepthSort {
    static int key(float depth) {
        int bits = Float.floatToIntBits(depth);
        return ~(bits ^ ((bits >> 31) | Integer.MIN_VALUE));
    }

    static void sort(int[] keys, int[] order, int[] work, int[] counts, int size) {
        int[] source = order, target = work;
        for (int shift = 0; shift < 32; shift += 8) {
            Arrays.fill(counts, 0);
            for (int i = 0; i < size; i++) counts[(keys[source[i]] >>> shift) & 255]++;
            int sum = 0;
            for (int i = 0; i < counts.length; i++) {
                int count = counts[i];
                counts[i] = sum;
                sum += count;
            }
            for (int i = 0; i < size; i++) {
                int item = source[i];
                target[counts[(keys[item] >>> shift) & 255]++] = item;
            }
            int[] swap = source;
            source = target;
            target = swap;
        }
    }
}
