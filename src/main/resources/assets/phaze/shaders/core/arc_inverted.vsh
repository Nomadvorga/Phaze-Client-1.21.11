#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 ArcRect;
in vec4 ArcParams;

out vec4 vArcRect;
out vec4 vArcParams;

void main() {
    vArcRect = ArcRect;
    vArcParams = ArcParams;

    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
