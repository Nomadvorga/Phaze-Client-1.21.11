#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec4 MsdfParams;

out vec2 TexCoord;
out vec4 FragColor;
out vec4 vMsdfParams;
out vec2 GlobalPos;

void main() {
    TexCoord = UV0;
    FragColor = Color * ColorModulator;
    vMsdfParams = MsdfParams;
    GlobalPos = Position.xy;

    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
