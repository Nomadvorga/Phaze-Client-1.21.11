#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in vec4 BlurRadii;
in vec4 BlurConfig;
in vec4 BlurTarget;

out vec2 FragCoord;
out vec4 FragColor;
flat out vec4 Radius;
flat out vec2 Size;
flat out float Smoothness;
flat out float BlurRadius;
flat out int BlurMode;
flat out vec2 BlurScreenSize;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    Size = BlurConfig.xy;
    Smoothness = BlurConfig.z;
    BlurRadius = BlurConfig.w;
    Radius = BlurRadii;
    BlurScreenSize = BlurTarget.xy;
    BlurMode = int(floor(UV0.x / 2.0));
    vec2 uv = vec2(UV0.x - float(BlurMode) * 2.0, UV0.y);
    FragCoord = (uv * (Size + 2.0 * BlurTarget.zw) - BlurTarget.zw) / max(Size, vec2(0.001));
    FragColor = Color;
}
