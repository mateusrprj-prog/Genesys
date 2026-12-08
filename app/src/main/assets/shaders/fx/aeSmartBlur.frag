#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Smart Blur (AE) — ADBE Smart Blur, port of the V15 shader (old Genesys engine).
// A 5x5 weighted blur that is only applied where the local contrast (3x3
// min/max luma) is below the threshold, so edges stay sharp. The AE effect
// also has an Edge Only mode and a larger radius; here the radius is the tap
// spacing (0..50 px) and there is no Edge Only mode.
uniform float u_radius;    // px (already scaled to output pixels)
uniform float u_threshold; // 0..1
uniform float u_mixAmount; // 0..1

void main() {
    vec4 o = texture(u_texture, v_uv);
    if (u_radius <= 0.0 || u_mixAmount <= 0.0) { fragColor = o; return; }
    vec2 st = (vec2(u_radius) / u_resolution) * 0.5;
    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    float lmin = 1.0;
    float lmax = 0.0;
    for (int j = -2; j <= 2; j++) {
        for (int i = -2; i <= 2; i++) {
            vec2 off = vec2(float(i), float(j)) * st;
            vec4 c = texture(u_texture, v_uv + off);
            float l = luma(unpremul(c));
            if (i >= -1 && i <= 1 && j >= -1 && j <= 1) { lmin = min(lmin, l); lmax = max(lmax, l); }
            float w = 1.0 / (1.0 + float(abs(i) + abs(j)));
            acc += unpremul(c) * w;
            wsum += w;
        }
    }
    vec3 blurred = acc / wsum;
    float edge = lmax - lmin;
    float k = 1.0 - smoothstep(u_threshold, u_threshold * 1.5 + 0.001, edge);
    vec3 outc = mix(unpremul(o), blurred, k * clamp(u_mixAmount, 0.0, 1.0));
    fragColor = premul(outc, o.a);
}
