package vorga.phazeclient.implement.cosmetics;

final class CosmeticsLod {
    static final double REFERENCE_FOCAL_PIXELS = 360.0D / Math.tan(Math.toRadians(35.0D));
    private static final double DETAIL_PIXEL_LIMIT = 0.55D;

    private CosmeticsLod() { }

    static double projectionScale(float m00, float m11, float m23, float m33, int width, int height) {
        if (width <= 0 || height <= 0 || !Float.isFinite(m00) || !Float.isFinite(m11)
                || !Float.isFinite(m23) || !Float.isFinite(m33)
                || Math.abs(m23) < 0.5F || Math.abs(m33) > 0.0001F) return Double.POSITIVE_INFINITY;
        double focalPixels = Math.max(Math.abs(m00) * width, Math.abs(m11) * height) * 0.5D;
        if (!(focalPixels > 0.0D)) return Double.POSITIVE_INFINITY;
        return Math.max(1.0D, focalPixels / REFERENCE_FOCAL_PIXELS);
    }

    static double effectiveDistanceSq(double depth, double projectionScale) {
        if (!Double.isFinite(depth) || !(projectionScale > 0.0D)) return 0.0D;
        double nearDepth = Math.max(0.0D, depth - 3.0D);
        double distance = nearDepth / projectionScale;
        return distance * distance;
    }

    static float detailThreshold(double effectiveDistanceSq) {
        if (!(effectiveDistanceSq > 16.0D * 16.0D) || !Double.isFinite(effectiveDistanceSq)) return 0.0F;
        return (float) (DETAIL_PIXEL_LIMIT * Math.sqrt(effectiveDistanceSq) / REFERENCE_FOCAL_PIXELS);
    }

    static float detailBucket(float diameter) {
        if (!(diameter > 0.0F) || !Float.isFinite(diameter) || diameter > 2.0F / 16.0F) return 0.0F;
        float bucket = 0.25F / 16.0F;
        while (bucket < diameter) bucket *= 2.0F;
        return bucket;
    }

    static double animationTime(double distanceSq, double time) {
        if (distanceSq <= 16.0D * 16.0D) return time;
        double rate = distanceSq <= 32.0D * 32.0D ? 30.0D : 15.0D;
        return Math.floor(time * rate) / rate;
    }

    static double physicsInterval(double distanceSq) {
        if (!(distanceSq > 16.0D * 16.0D) || !Double.isFinite(distanceSq)) return 0.0D;
        return distanceSq <= 32.0D * 32.0D ? 1.0D / 30.0D : 1.0D / 15.0D;
    }
}
