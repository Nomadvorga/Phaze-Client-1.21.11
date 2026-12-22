#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 InvRect;
in vec4 InvRadius;
in vec2 InvParams;

out vec4 vInvRect;
out vec4 vInvRadius;
out vec2 vInvParams;

void main() {
    vInvRect = InvRect;
    vInvRadius = InvRadius;
    vInvParams = InvParams;

    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
