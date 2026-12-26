#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;

out vec2 atlasUV;
out vec2 localPos;
flat out vec2 halfSize;
flat out vec4 tint;
flat out ivec2 shape;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    atlasUV = UV0;
    localPos = vec2(UV1);
    halfSize = abs(localPos);
    shape = UV2;
    tint = Color * ColorModulator;
}
