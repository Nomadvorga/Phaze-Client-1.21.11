#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec4 ShapeA;
in vec4 ShapeB;
in vec4 ShapeC;
in vec4 OutlineColor;
in vec4 Clip;
in vec4 Effects;

out vec4 vColor;
out vec2 vTexCoord;
out vec2 vGlobalPos;
flat out vec4 vShapeA;
flat out vec4 vShapeB;
flat out vec4 vShapeC;
flat out vec4 vOutlineColor;
flat out vec4 vClip;
flat out vec4 vEffects;

void main() {
    vColor = Color * ColorModulator;
    vTexCoord = UV0;
    vGlobalPos = Position.xy;
    vShapeA = ShapeA;
    vShapeB = ShapeB;
    vShapeC = ShapeC;
    vOutlineColor = OutlineColor;
    vClip = Clip;
    vEffects = Effects;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
