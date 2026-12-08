#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Cell Pattern (AE) — ADBE Cell Pattern, port of the V15 shader (old Genesys engine).
// Voronoi F1/F2 with 6 patterns (Bubbles, Crystallize, Pillow, Mixed Crystals,
// Kaleidoscope, Tubular). The AE effect has more patterns (Worms, Cracks, ...);
// these 6 cover the most used ones. Generator: combines with the layer through
// the mode/mix parameters (u_mode/u_mix come from common.glsl).
uniform int u_pattern;    // 0 bubbles, 1 crystallize, 2 pillow, 3 mixed crystals, 4 kaleidoscope, 5 tubular
uniform float u_invert;   // 0/1 (BOOLEAN params arrive as float)
uniform float u_contrast; // multiplier, 1 = unchanged
uniform float u_brightness; // -1..1
uniform float u_size;     // cell density multiplier
uniform vec2 u_offset;    // uv
uniform float u_evolution;// degrees
uniform float u_seed;     // "seed" INTEGER params arrive as float

vec2 hash22(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.xx + q.yz) * q.zy);
}

void main() {
    vec4 o = texture(u_texture, v_uv);
    float aspect = u_resolution.x / u_resolution.y;
    vec2 uv = (v_uv - u_offset) * vec2(aspect, 1.0);
    vec2 p = uv * max(u_size, 1.0) * 0.1 + vec2(u_evolution * 0.005, u_evolution * 0.003);
    vec2 ip = floor(p);
    vec2 fp = fract(p);
    float f1 = 8.0;
    float f2 = 8.0;
    float cellHash = 0.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 h = hash22(ip + g + vec2(u_seed * 0.13, u_seed * 0.07));
            vec2 r = g + h - fp;
            float d = dot(r, r);
            if (d < f1) { f2 = f1; f1 = d; cellHash = h.x; }
            else if (d < f2) { f2 = d; }
        }
    }
    f1 = sqrt(f1);
    f2 = sqrt(f2);
    float v = 0.0;
    if (u_pattern == 0) v = clamp((f2 - f1) * 3.0, 0.0, 1.0);
    else if (u_pattern == 1) v = cellHash;
    else if (u_pattern == 2) v = 1.0 - f1;
    else if (u_pattern == 3) v = clamp((f1 + cellHash) * 0.5, 0.0, 1.0);
    else if (u_pattern == 4) v = 0.5 + 0.5 * cos(f1 * 6.2831853);
    else v = abs(sin(f1 * 9.0));
    v = (v - 0.5) * u_contrast + 0.5 + u_brightness;
    if (u_invert > 0.5) v = 1.0 - v;
    fragColor = combine(o, vec4(vec3(clamp(v, 0.0, 1.0)), 1.0));
}
