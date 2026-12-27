package vorga.phazeclient.implement.hud;

final class HudMath {
    private HudMath() { }
    static boolean isHovered(double mouseX, double mouseY, float x, float y, float width, float height) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }
    static boolean isNearRect(double mouseX, double mouseY, float x, float y, float width, float height, float distance) {
        return mouseX >= x - distance && mouseX <= x + width + distance
                && mouseY >= y - distance && mouseY <= y + height + distance;
    }
    static float approachExp(float current, float target, float speed, float dt) {
        if (Math.abs(target - current) < 0.001f) return target;
        return current + (target - current) * (1 - (float) Math.exp(-speed * dt));
    }
}
