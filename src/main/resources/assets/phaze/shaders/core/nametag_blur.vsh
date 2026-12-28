#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
flat out vec2 Blur;
flat out vec4 Tint;
noperspective out vec2 sceneUv;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // Screen coordinates stay exact even when a reduced source has an odd-sized parent.
    sceneUv = gl_Position.xy / gl_Position.w * 0.5 + 0.5;
    Blur = UV0;
    Tint = Color;
}
