#version 330
#moj_import <minecraft:light.glsl>
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
uniform sampler2D Sampler2;
layout(std140) uniform Bones { vec4 rows[1020]; };

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 vertexPerFaceColorBack;
out vec4 vertexPerFaceColorFront;
out vec4 lightMapColor;
out vec4 overlayColor;
out vec2 texCoord0;

void main() {
    int b = 6 * (int(ModelOffset.x) + gl_InstanceID * UV1.y + UV1.x);
    vec4 n2 = rows[b+5];
    if (UV2.x > 0 && float(UV2.x) < n2.w * 4096.0) {
        gl_Position = vec4(2.0,2.0,2.0,1.0);
        return;
    }
    vec4 local = vec4(Position, 1.0);
    vec3 p = vec3(dot(rows[b],local),dot(rows[b+1],local),dot(rows[b+2],local));
    vec4 n0 = rows[b+3], n1 = rows[b+4];
    vec3 normal = normalize(vec3(dot(n0.xyz,Normal),dot(n1.xyz,Normal),dot(n2.xyz,Normal)));
    gl_Position = ProjMat * ModelViewMat * vec4(p,1.0);
    sphericalVertexDistance = fog_spherical_distance(p);
    cylindricalVertexDistance = fog_cylindrical_distance(p);
    vec2 directionalLight = minecraft_compute_light(Light0_Direction,Light1_Direction,normal);
    vec4 tint = Color * vec4(vec3(abs(n0.w)), n0.w < 0.0 ? n1.w : 1.0);
    vertexPerFaceColorBack = minecraft_mix_light_separate(-directionalLight,tint);
    vertexPerFaceColorFront = minecraft_mix_light_separate(directionalLight,tint);
    int light = floatBitsToInt(n1.w);
    lightMapColor = n0.w < 0.0 ? vec4(1.0) : texelFetch(Sampler2,ivec2((light>>4)&15,(light>>20)&15),0);
    overlayColor = vec4(1.0);
    texCoord0 = UV0;
}
