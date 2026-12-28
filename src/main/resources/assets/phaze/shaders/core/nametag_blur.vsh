#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
flat out vec2 Blur;
flat out vec4 Tint;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    Blur = UV0;
    Tint = Color;
}
