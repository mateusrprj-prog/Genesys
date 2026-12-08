#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Glint (BCC) — BCC Glint, adapted from the V14 shader (old Genesys engine).
// V14 ran in 2 passes (a half-resolution threshold buffer, then the rays).
// Kinesis generic effects are single-pass, so the threshold is evaluated per
// tap: up to 8 rays x 6 steps x 2 sides = 96 texture reads at the maximum
// (48 at the default 4 rays). The ray falloff is quadratic, as in V14.
uniform float u_threshold; // 0..1
uniform float u_intensity; // 0..4
uniform float u_rayLength; // px (already scaled to output pixels)
uniform int u_rayCount;    // 2..8
uniform float u_angle;     // degrees
uniform vec4 u_glintColor;

void main() {
    vec4 o = texture(u_texture, v_uv);
    if (u_rayLength <= 0.0 || u_intensity <= 0.0) { fragColor = o; return; }
    vec2 texel = 1.0 / u_resolution;
    vec3 acc = vec3(0.0);
    int n = max(u_rayCount, 1);
    for (int d = 0; d < 8; d++) {
        if (d >= n) break;
        float a = radians(u_angle) + float(d) * 3.14159265 / float(n);
        vec2 dir = vec2(cos(a), sin(a));
        vec3 s = vec3(0.0);
        float w = 0.0;
        for (int i = 1; i <= 6; i++) {
            float f = float(i) / 6.0;
            float fall = (1.0 - f) * (1.0 - f);
            vec2 off = dir * texel * u_rayLength * f;
            vec4 s0 = texture(u_texture, v_uv + off);
            vec4 s1 = texture(u_texture, v_uv - off);
            float m0 = smoothstep(u_threshold, u_threshold + 0.08, luma(unpremul(s0)));
            float m1 = smoothstep(u_threshold, u_threshold + 0.08, luma(unpremul(s1)));
            s += s0.rgb * m0 * fall;
            s += s1.rgb * m1 * fall;
            w += 2.0 * fall;
        }
        acc += s / max(w, 0.0001);
    }
    vec3 glow = acc * u_glintColor.rgb * u_intensity;
    fragColor = vec4(clamp(unpremul(o) + glow, 0.0, 1.0) * o.a, o.a);
}
