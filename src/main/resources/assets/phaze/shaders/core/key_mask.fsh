#version 330

in vec2 uv;
flat in vec2 size;
flat in vec4 tint;
flat in int effect;
flat in float p;
out vec4 fragColor;

// Trace each rectangular ring with sub-cell precision, one strip at a time.
float spiral(vec2 grid) {
    vec2 pos = uv * grid;
    vec2 cell = floor(pos);
    vec2 far = grid - 1.0 - cell;
    float ring = min(min(cell.x, cell.y), min(far.x, far.y));
    vec2 span = grid - 2.0 * ring;
    float rank = grid.x * grid.y - span.x * span.y;
    vec2 d = pos - ring;
    if (cell.y == ring) rank += d.x;
    else if (far.x == ring) rank += span.x - 1.0 + d.y;
    else if (far.y == ring) rank += span.x + span.y - 1.0 + d.x;
    else rank += 2.0 * span.x + span.y - 3.0 + d.y;
    return step(rank, p * grid.x * grid.y);
}

// IDs follow the Animation selector. Sand and Head Fill use their own draw paths.
float coverage() {
    if (p >= 1.0 && effect != 2) return 1.0;
    vec2 c = uv * 2.0 - 1.0;
    vec2 d = abs(c);
    vec2 pixel = max(fwidth(c), vec2(0.00001));
    if (effect <= 2) { // Fill, Smooth Fill and Ripple
        float radius = 0.5 * p * min(size.x, size.y);
        if (effect == 0) radius = 0.0;
        if (effect == 1) radius *= min(1.0, 2.0 * (1.0 - p));
        vec2 q = (d - p) * size * 0.5 + radius;
        float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
        return clamp(0.5 - dist / (pixel.x * size.x * 0.5), 0.0, 1.0);
    }
    if (effect == 4) { // Zipper
        bool wide = size.x > 1.5 * size.y;
        float strips = 8.0 + floor(wide ? size.x / size.y : size.y / size.x);
        float band = 1.0 + floor((wide ? uv.x : uv.y) * strips);
        return step((1.0 - (wide ? d.y : d.x)) * band, p * strips);
    }
    if (effect == 5 || effect == 8) {
        // Project the ray onto the perimeter, starting at the upper left.
        vec2 rim = c / max(max(d.x, d.y), 0.00001);
        float edge = d.y >= d.x ? (c.y < 0.0 ? 1.0 + rim.x : 5.0 - rim.x)
                               : (c.x > 0.0 ? 3.0 + rim.y : 7.0 - rim.y);
        if (effect == 8) return step(edge, 8.0 * p);
        float sector = min(7.0, floor(edge));
        float start = sector == 5.0 ? 0.675 : sector * 0.125;
        return p > start ? 1.0 : 0.0;
    }
    if (effect == 6) return spiral(vec2(5.0 * floor(size.x / size.y + 0.5), 5.0));
    if (effect == 9) {
        float axis = (c.x < 0.0) == (c.y < 0.0) ? d.x : d.y;
        return step(1.0 - axis, p);
    }
    float threshold;
    if (effect == 3) threshold = 1.0 - max(d.x, d.y);
    else if (effect == 11) threshold = 1.0 - min(d.x, d.y);
    else if (effect == 12) threshold = min(d.x, d.y);
    else if (effect == 13) threshold = 1.0 - d.x;
    else if (effect == 14) threshold = d.x;
    else if (effect == 15) threshold = 1.0 - d.y;
    else if (effect == 16) threshold = d.y;
    else if (effect == 17) threshold = 1.0 - 0.5 * abs(c.x + c.y);
    else threshold = 0.5 * abs(c.x + c.y);
    return clamp((p - threshold) / max(fwidth(threshold), 0.00001) + 0.5, 0.0, 1.0);
}

void main() {
    fragColor = vec4(tint.rgb, tint.a * coverage());
}
