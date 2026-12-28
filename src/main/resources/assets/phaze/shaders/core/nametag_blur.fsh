#version 330

uniform sampler2D Sampler0;
flat in vec2 Blur;
flat in vec4 Tint;
out vec4 fragColor;

void main() {
    vec2 texel = 1.0 / vec2(textureSize(Sampler0, 0));
    vec2 uv = gl_FragCoord.xy * texel;
    vec2 d = texel * Blur.x * 0.5;
    // Four bilinear inner taps and four outer taps. Only fragments inside a label are filtered.
    vec3 filtered = texture(Sampler0, uv).rgb * 4.0;
    filtered += (texture(Sampler0, uv + d).rgb + texture(Sampler0, uv - d).rgb
              + texture(Sampler0, uv + vec2(d.x, -d.y)).rgb
              + texture(Sampler0, uv + vec2(-d.x, d.y)).rgb) * 2.0;
    filtered += texture(Sampler0, uv + vec2(2.0 * d.x, 0.0)).rgb
              + texture(Sampler0, uv - vec2(2.0 * d.x, 0.0)).rgb
              + texture(Sampler0, uv + vec2(0.0, 2.0 * d.y)).rgb
              + texture(Sampler0, uv - vec2(0.0, 2.0 * d.y)).rgb;
    // Composite the tint over translucent blur, then blend that result over the live scene.
    // As the distance fade reaches zero this converges to the ordinary colored backdrop.
    float contribution = min(1.0, Tint.a * 4.0) * Blur.y * 0.86 * (1.0 - Tint.a);
    float alpha = Tint.a + contribution;
    fragColor = vec4((filtered * (contribution / 16.0) + Tint.rgb * Tint.a) / max(alpha, 0.00001), alpha);
}
