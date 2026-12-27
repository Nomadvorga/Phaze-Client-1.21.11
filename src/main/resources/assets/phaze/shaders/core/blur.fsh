#version 330

#moj_import <phaze:common.glsl>

in vec2 FragCoord;
in vec4 FragColor;

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;

#ifdef PHAZE_GUI_BLUR
flat in vec4 Radius;
flat in vec2 Size;
flat in float Smoothness;
flat in float BlurRadius;
flat in int BlurMode;
flat in vec2 BlurScreenSize;
flat in vec4 PanelFill;
flat in vec4 PanelBorder;
flat in float BorderThickness;
const vec4 TintColor = vec4(0.0);
const float FrameMix = 1.0;
const int RectMask = 0;
#else
layout(std140) uniform BlurCompositeConfig {
    vec4 Radius;
    vec4 TintColor;
    vec2 Size;
    float Smoothness;
    float BlurRadius;
    float FrameMix;
    int RectMask;
    int BlurMode;
    vec2 BlurScreenSize;
    vec2 MaskPadding;
};
#endif

out vec4 fragColor;

vec2 screenUV() {
    return gl_FragCoord.xy / BlurScreenSize;
}

// At strength 2, four bilinear taps form the separable [1, 2, 1] / 4 kernel.
// Above 2, broaden it to five texels per axis while preserving each odd texel's
// weight of 1/4. Alternating lines and checkerboards remain fully attenuated.
vec3 sampleBlurFine(sampler2D image, vec2 uv, float strength) {
    vec2 texel = 1.0 / vec2(textureSize(image, 0));
    if (strength <= 2.0) {
        vec2 o = texel * (max(strength, 0.0) * 0.25);
        return 0.25 * (texture(image, uv + o).rgb + texture(image, uv - o).rgb
                     + texture(image, uv + vec2(o.x, -o.y)).rgb
                     + texture(image, uv + vec2(-o.x, o.y)).rgb);
    }
    float side = 0.25 + min(strength - 2.0, 6.0) / 48.0;
    float center = 1.0 - 2.0 * side;
    vec2 o = texel * (2.0 - 0.25 / side);
    vec3 axial = texture(image, uv + vec2(o.x, 0.0)).rgb
               + texture(image, uv - vec2(o.x, 0.0)).rgb
               + texture(image, uv + vec2(0.0, o.y)).rgb
               + texture(image, uv - vec2(0.0, o.y)).rgb;
    vec3 diagonal = texture(image, uv + o).rgb + texture(image, uv - o).rgb
                  + texture(image, uv + vec2(o.x, -o.y)).rgb
                  + texture(image, uv + vec2(-o.x, o.y)).rgb;
    return center * center * texture(image, uv).rgb + side * (center * axial + side * diagonal);
}

vec3 sampleBlurCurrent() {
    vec2 texSize = vec2(textureSize(Sampler0, 0));
    vec2 texCoord = screenUV();
    vec2 texel = 1.0 / texSize;

    if (BlurRadius <= 0.001) {
        return texture(Sampler0, texCoord).rgb;
    }

    const vec2 DIRS[2] = vec2[](
        vec2(1.000000, 0.000000),
        vec2(0.000000, 1.000000)
    );

    float sigma = max(0.35, 0.35 + BlurRadius * 0.55);
    float pairSupport = clamp(BlurRadius, 0.0, 16.0);
    int pairCount = int(clamp(ceil(pairSupport), 1.0, 16.0));
    vec3 acc = texture(Sampler0, texCoord).rgb;
    float weightSum = 1.0;

    for (int d = 0; d < 2; d++) {
        vec2 dir = DIRS[d] * texel;
        for (int i = 1; i <= 16; i++) {
            if (i > pairCount) {
                continue;
            }

            float fi = float(i);
            float tapFactor = clamp(pairSupport - float(i - 1), 0.0, 1.0);
            if (tapFactor <= 0.0) {
                continue;
            }
            float weight = exp(-0.5 * (fi * fi) / (sigma * sigma));
            weight *= tapFactor;
            vec2 offset = dir * fi;
            vec3 samplePair = texture(Sampler0, texCoord + offset).rgb
                            + texture(Sampler0, texCoord - offset).rgb;
            acc += samplePair * weight;
            weightSum += weight * 2.0;
        }
    }

    return acc / max(weightSum, 0.0001);
}

vec3 sampleBlurSoup() {
    vec2 texSize = vec2(textureSize(Sampler0, 0));
    vec2 texCoord = screenUV();
    vec2 texel = 1.0 / texSize;
    vec2 directionScale = vec2(BlurRadius) * texel;

    if (BlurRadius <= 0.10) {
        return texture(Sampler0, texCoord).rgb;
    }

    const vec2 DIRS[8] = vec2[](
        vec2(1.000000, 0.000000),
        vec2(0.923880, 0.382683),
        vec2(0.707107, 0.707107),
        vec2(0.382683, 0.923880),
        vec2(0.000000, 1.000000),
        vec2(-0.382683, 0.923880),
        vec2(-0.707107, 0.707107),
        vec2(-0.923880, 0.382683)
    );

    float sigma = max(1.2, BlurRadius * 0.85);
    int pairCount = int(clamp(floor(BlurRadius * 0.95), 2.0, 12.0));
    int directionCount = 8;

    vec3 acc = texture(Sampler0, texCoord).rgb;
    float weightSum = 1.0;

    for (int d = 0; d < 8; d++) {
        if (d >= directionCount) {
            continue;
        }

        vec2 dir = DIRS[d] * directionScale;
        for (int i = 1; i <= 12; i++) {
            if (i > pairCount) {
                continue;
            }

            float fi = float(i);
            float w = exp(-0.5 * (fi * fi) / (sigma * sigma));
            vec2 offset = dir * fi;

            vec3 pair = texture(Sampler0, texCoord + offset).rgb
                      + texture(Sampler0, texCoord - offset).rgb;
            acc += pair * w;
            weightSum += 2.0 * w;
        }
    }

    return acc / max(weightSum, 0.0001);
}

vec3 sampleBlurKawase() {
    vec2 texSize = vec2(textureSize(Sampler0, 0));
    vec2 texCoord = screenUV();
    vec2 texel = 1.0 / texSize;

    if (BlurRadius <= 0.10) {
        return texture(Sampler0, texCoord).rgb;
    }


    int passes = int(clamp(BlurRadius * 0.5, 1.0, 6.0));
    float invPasses = 1.0 / float(passes);

    vec3 acc = texture(Sampler0, texCoord).rgb;
    float weightSum = 1.0;

    for (int p = 0; p < 6; p++) {
        if (p >= passes) {
            continue;
        }

        float passOffset = (float(p) + 0.5) * BlurRadius * invPasses;
        vec2 o = texel * passOffset;

        vec3 ring = texture(Sampler0, texCoord + vec2( o.x,  o.y)).rgb
                  + texture(Sampler0, texCoord + vec2( o.x, -o.y)).rgb
                  + texture(Sampler0, texCoord + vec2(-o.x,  o.y)).rgb
                  + texture(Sampler0, texCoord + vec2(-o.x, -o.y)).rgb;

        float fp = float(p);
        float sigma = max(1.0, float(passes) * 0.6);
        float w = exp(-0.5 * (fp * fp) / (sigma * sigma));

        acc += ring * w;
        weightSum += 4.0 * w;
    }

    return acc / max(weightSum, 0.0001);
}

vec3 sampleBlurBox() {
    vec2 texSize = vec2(textureSize(Sampler0, 0));
    vec2 texCoord = screenUV();
    vec2 texel = 1.0 / texSize;

    if (BlurRadius <= 0.10) {
        return texture(Sampler0, texCoord).rgb;
    }

    int radius = int(clamp(BlurRadius, 1.0, 8.0));
    vec3 acc = vec3(0.0);
    int sampleCount = 0;

    for (int x = -radius; x <= radius; x++) {
        for (int y = -radius; y <= radius; y++) {
            vec2 offset = vec2(float(x), float(y)) * texel;
            acc += texture(Sampler0, texCoord + offset).rgb;
            sampleCount++;
        }
    }

    return acc / float(sampleCount);
}

vec3 sampleBlur() {
    if (BlurMode == 5) {
        vec2 uv = screenUV();
        vec3 fine = sampleBlurFine(Sampler1, uv, 8.0);
        return mix(fine, texture(Sampler0, uv).rgb, smoothstep(8.0, 12.0, BlurRadius));
    }
    if (BlurMode == 4) return sampleBlurFine(Sampler0, screenUV(), BlurRadius);
    if (BlurMode == 3) {
        return sampleBlurBox();
    }
    if (BlurMode == 2) {
        return sampleBlurKawase();
    }
    if (BlurMode == 1) {
        return sampleBlurSoup();
    }
    return sampleBlurCurrent();
}

void main() {
    float coverage = 1.0;
    float distance = 0.0;
    float edgeWidth = max(1.0, Smoothness);
    if (RectMask == 0) {
        vec2 halfSize = Size * 0.5;
        distance = rdist(halfSize - FragCoord * Size, halfSize, Radius);
        coverage = 1.0 - smoothstep(-0.5 * edgeWidth, 0.5 * edgeWidth, distance);
    }

    if (coverage == 0.0) discard;
#ifdef PHAZE_GUI_SOLID
    vec4 base = PanelFill;
#else
    vec3 blurred = sampleBlur();
    if (FrameMix < 0.999) {
        vec2 texCoord = screenUV();
        blurred = mix(texture(Sampler1, texCoord).rgb, blurred, clamp(FrameMix, 0.0, 1.0));
    }
    vec3 tinted = mix(blurred, TintColor.rgb, clamp(TintColor.a, 0.0, 1.0));
    vec4 base = vec4(tinted * FragColor.rgb, FragColor.a);
#endif
#ifdef PHAZE_GUI_BLUR
#ifndef PHAZE_GUI_SOLID
    if (PanelFill.a > 0.0) {
        // The sampler and fill share the outer mask. Apply its coverage only once.
        float weight = base.a * (1.0 - PanelFill.a);
        base.a = PanelFill.a + weight;
        base.rgb = (PanelFill.rgb * PanelFill.a + base.rgb * weight) / base.a;
    }
#endif
    if (PanelBorder.a > 0.0 && BorderThickness > 0.0) {
        // Insetting the signed distance also shrinks the inner corner radius.
        float inner = 1.0 - smoothstep(-0.5 * edgeWidth, 0.5 * edgeWidth, distance + BorderThickness);
        float stroke = (coverage - inner) * PanelBorder.a;
        if (stroke > 0.0) {
            float weight = (coverage - stroke) * base.a;
            float alpha = weight + stroke;
            fragColor = vec4((base.rgb * weight + PanelBorder.rgb * stroke) / alpha, alpha);
            return;
        }
    }
#endif
    if (base.a == 0.0) discard;
    fragColor = vec4(base.rgb, base.a * coverage);
}
