#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 ArcRect;
in vec4 ArcParams;
in vec4 ArcColor1;
in vec4 ArcColor2;

out vec4 vArcRect;
out vec4 vArcParams;
out vec4 vArcColor1;
out vec4 vArcColor2;

void main() {
    vArcRect = ArcRect;
    vArcParams = ArcParams;
    vArcColor1 = ArcColor1;
    vArcColor2 = ArcColor2;

    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
