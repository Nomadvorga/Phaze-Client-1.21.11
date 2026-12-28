#version 330

uniform sampler2D Sampler0;
flat in vec2 Blur;
flat in vec4 Tint;
noperspective in vec2 sceneUv;
out vec4 fragColor;

// Binomial Gaussian approximation [1 8 28 56 70 56 28 8 1] / 256.
// Each linear lookup combines two adjacent weights. The shared low-pass pyramid
// keeps the footprint contiguous even for the largest radius.
const float center = 70.0 / 256.0;
const float inner = 84.0 / 256.0;
const float outer = 9.0 / 256.0;
const float nearStep = 4.0 / 3.0;
const float farStep = 28.0 / 9.0;

vec3 row(vec2 uv, vec2 dx) {
    return texture(Sampler0, uv).rgb * center
         + (texture(Sampler0, uv + dx * nearStep).rgb + texture(Sampler0, uv - dx * nearStep).rgb) * inner
         + (texture(Sampler0, uv + dx * farStep).rgb + texture(Sampler0, uv - dx * farStep).rgb) * outer;
}

void main() {
    vec2 stepUv = Blur.x / vec2(textureSize(Sampler0, 0));
    vec2 dx = vec2(stepUv.x, 0.0), dy = vec2(0.0, stepUv.y);
    vec3 filtered = row(sceneUv, dx) * center
        + (row(sceneUv + dy * nearStep, dx) + row(sceneUv - dy * nearStep, dx)) * inner
        + (row(sceneUv + dy * farStep, dx) + row(sceneUv - dy * farStep, dx)) * outer;
    // At full strength the translucent tint sits on filtered scene colour only.
    // Fade back to the live image at distance or when lowering background opacity.
    float coverage = min(1.0, Tint.a * 4.0) * Blur.y * (1.0 - Tint.a);
    float alpha = Tint.a + coverage;
    fragColor = vec4((filtered * coverage + Tint.rgb * Tint.a) / max(alpha, 0.00001), alpha);
}
