#version 330

#ifdef TERRAIN_MAP
uniform sampler2D Sampler0;
#endif

in vec2 atlasUV;
in vec2 localPos;
flat in vec2 halfSize;
flat in vec4 tint;
flat in ivec2 shape;
out vec4 fragColor;

void main() {
    bool circle = shape.x != 0;
    float pixel = max(length(dFdx(localPos)), 0.0001);
#ifdef TERRAIN_MAP
    // Filter only the portion of a texel crossed by a screen pixel. This keeps
    // block centres sharp at high zoom while allowing fractional motion.
    vec2 size = vec2(textureSize(Sampler0, 0));
    vec2 pos = atlasUV * size;
    vec2 footprint = clamp(fwidth(pos), vec2(0.001), vec2(1.0));
    vec2 boundary = floor(pos + 0.5);
    vec2 uv = boundary + clamp((pos - boundary) / footprint, -0.5, 0.5);
    vec3 terrain = texture(Sampler0, uv / size).rgb;
    vec2 inset = halfSize - abs(localPos);
    float edge = circle ? halfSize.x - length(localPos) : min(inset.x, inset.y);
    float rim = shape.y > 0 ? clamp((float(shape.y) - edge) / pixel + 0.5, 0.0, 1.0) : 0.0;
    float coverage = circle ? clamp(edge / pixel + 0.5, 0.0, 1.0) : 1.0;
    fragColor = vec4(mix(terrain, tint.rgb, rim * tint.a), coverage);
#else
    float r = float(shape.y) * 0.01;
    float h = 0.8 * r;
    const float slope = 0.5 / 1.6;
    float side = (slope * (localPos.y + h) - abs(localPos.x)) * inversesqrt(1.0 + slope * slope);
    float edge = circle ? r - length(localPos) : min(side, h - localPos.y);
    fragColor = vec4(tint.rgb, tint.a * clamp(edge / pixel + 0.5, 0.0, 1.0));
#endif
}
