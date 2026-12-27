package vorga.phazeclient.implement.hud;

import vorga.phazeclient.implement.features.modules.hud.PaperDoll;

record HudFrame(boolean chatEditing, double mouseX, double mouseY, boolean mouseDown,
                float deltaSeconds, float guiScale, float screenWidth, float screenHeight, int scaledHeight, long nowNs) {
    float inverseGuiScale() { return 1 / guiScale; }

    float maxX(HudState state) { return Math.max(0, screenWidth - state.width); }
    float maxY(HudState state) {
        return Math.max(0, (state.owner instanceof PaperDoll ? scaledHeight * guiScale : screenHeight) - state.height);
    }
}
