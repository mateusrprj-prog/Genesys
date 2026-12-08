#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Glow (AE) — ADBE Glo2, adapted from the V14 shader (old Genesys engine).
// V14 ran in 3 passes (threshold buffer, blur H, blur V + composite). Kinesis
// generic effects are single-pass, so the threshold ramp is evaluated per tap
// and the blur is a 5x5 gaussian (the same OFFSETS/WEIGHTS as V14's 5-tap
// separable blur) sampled straight from the layer. Large radii spread the 5
// taps wide, so the glow gets softer rather than wider in tap count — the
// radius scale matches V14's (step = radius/4 px).
// Params follow the AE effect: threshold 0..100, radius in px, intensity,
// Based On (alpha / colour channels), Composite (above / behind / none),
// Operation (none / normal / add / screen), Dimensions (H+V / H / V).
uniform float u_threshold;  // 0..100
uniform float u_radius;     // px (already scaled to output pixels)
uniform float u_intensity;  // 0..4
uniform int u_basedOn;      // 0 alpha, 1 colour
uniform int u_composite;    // 0 above, 1 behind, 2 none
uniform int u_operation;    // 0 none, 1 normal, 2 add, 3 screen
uniform int u_dimensions;   // 0 H+V, 1 H, 2 V

const float OFFSETS[5] = float[5](-3.2307692308, -1.3846153846, 0.0, 1.3846153846, 3.2307692308);
const float WEIGHTS[5] = float[5](0.0702702703, 0.3162162162, 0.2270270270, 0.3162162162, 0.0702702703);

// One thresholded tap, premultiplied (V14 pass 0, in premultiplied form:
// V14 wrote vec4(o.rgb*r*o.a, o.a*r) with straight o.rgb, i.e. premul.rgb*r).
vec4 glowTap(vec2 uv) {
    vec4 s = texture(u_texture, uv);
    float t = u_threshold * 2.55;
    float r;
    if (u_basedOn == 0) {
        r = clamp((s.a * 255.0 - (t - 16.0)) / 32.0, 0.0, 1.0);
    } else {
        float lum = dot(unpremul(s), vec3(0.2126, 0.7152, 0.0722));
        r = clamp((lum * 255.0 - (t - 16.0)) / 32.0, 0.0, 1.0);
    }
    return vec4(s.rgb * r, s.a * r);
}

void main() {
    vec4 o = texture(u_texture, v_uv);
    vec2 stepUv = vec2(u_radius * 0.25) / u_resolution;
    vec4 g = vec4(0.0);
    if (u_dimensions == 1) {
        for (int i = 0; i < 5; i++) g += glowTap(v_uv + vec2(OFFSETS[i] * stepUv.x, 0.0)) * WEIGHTS[i];
    } else if (u_dimensions == 2) {
        for (int j = 0; j < 5; j++) g += glowTap(v_uv + vec2(0.0, OFFSETS[j] * stepUv.y)) * WEIGHTS[j];
    } else {
        for (int j = 0; j < 5; j++) {
            for (int i = 0; i < 5; i++) {
                g += glowTap(v_uv + vec2(OFFSETS[i] * stepUv.x, OFFSETS[j] * stepUv.y)) * (WEIGHTS[i] * WEIGHTS[j]);
            }
        }
    }
    g.rgb *= u_intensity;
    if (u_basedOn == 0) g.a = min(g.a * u_intensity, 1.0);
    g = clamp(g, 0.0, 1.0);
    g.rgb = min(g.rgb, vec3(g.a));
    vec4 r;
    if (u_operation == 0) {
        r = g;
    } else if (u_operation == 1) {
        r = o + g * (1.0 - o.a);
    } else if (u_operation == 2) {
        float uniao = o.a + g.a - o.a * g.a;
        r = vec4(min(o.rgb + g.rgb, vec3(1.0)), uniao);
    } else {
        r = o + g - o * g;
    }
    if (u_composite == 0) r = o + r * (1.0 - o.a);
    else if (u_composite == 1) r = r + o * (1.0 - r.a);
    r = clamp(r, 0.0, 1.0);
    r.rgb = min(r.rgb, vec3(r.a));
    fragColor = r;
}
