#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
#ifndef PHAZE_GUI_SOLID
in vec4 Color;
#ifdef PHAZE_GUI_COMPACT
in vec2 UV0;
#else
in vec4 BlurRadii;
in vec4 BlurTarget;
#endif
#endif
in vec4 BlurConfig;
in vec4 PanelStyle;

out vec2 FragCoord;
out vec4 FragColor;
flat out vec4 Radius;
flat out vec2 Size;
flat out float Smoothness;
flat out float BlurRadius;
flat out int BlurMode;
flat out vec2 BlurScreenSize;
flat out vec4 PanelFill;
flat out vec4 PanelBorder;
flat out float BorderThickness;

vec4 panelColor(int rgb, int alpha) {
    return vec4((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, alpha) / 255.0;
}

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    Size = BlurConfig.xy;
    BlurRadius = BlurConfig.w;
    int flags = int(PanelStyle.z);
    BlurMode = (flags >> 16) & 15;
    vec2 uv = vec2((flags >> 20) & 1, (flags >> 21) & 1);
#ifdef PHAZE_GUI_COMPACT
    Smoothness = 1.0;
    Radius = vec4(BlurConfig.z);
    vec2 pad = vec2(0.5);
#ifdef PHAZE_GUI_SOLID
    BlurScreenSize = vec2(1.0);
#else
    BlurScreenSize = UV0;
#endif
#else
    Smoothness = BlurConfig.z;
    Radius = BlurRadii;
    BlurScreenSize = BlurTarget.xy;
    vec2 pad = BlurTarget.zw;
#endif
    FragCoord = (uv * (Size + 2.0 * pad) - pad) / max(Size, vec2(0.001));
#ifdef PHAZE_GUI_SOLID
    FragColor = vec4(1.0);
#else
    FragColor = Color;
#endif
    PanelFill = panelColor(int(PanelStyle.x), (flags >> 8) & 255);
    PanelBorder = panelColor(int(PanelStyle.y), flags & 255);
    BorderThickness = PanelStyle.w;
}
