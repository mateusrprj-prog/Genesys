#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Black & White (AE) — ADBE Black & White, port of the V14 shader (old Genesys engine).
// Six sliders weight the hue sectors (reds, yellows, greens, cyans, blues, magentas),
// with the Photoshop/AE defaults (40/60/40/60/20/80). Achromatic pixels stay neutral:
// the hue weight fades to 100 for chroma < 0.05, so a grey never becomes 40% (the "reds"
// value). Optional tint (a Photoshop extra, not in the AE effect).
uniform float u_reds;
uniform float u_yellows;
uniform float u_greens;
uniform float u_cyans;
uniform float u_blues;
uniform float u_magentas;
uniform vec4 u_tintColor;
uniform float u_tintAmount; // 0..100

float bwFactor(float h) {
    if (h < 1.0) return mix(u_reds, u_yellows, h);
    if (h < 2.0) return mix(u_yellows, u_greens, h - 1.0);
    if (h < 3.0) return mix(u_greens, u_cyans, h - 2.0);
    if (h < 4.0) return mix(u_cyans, u_blues, h - 3.0);
    if (h < 5.0) return mix(u_blues, u_magentas, h - 4.0);
    return mix(u_magentas, u_reds, h - 5.0);
}

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 col = unpremul(p);
    float mx = max(col.r, max(col.g, col.b));
    float mn = min(col.r, min(col.g, col.b));
    float chroma = mx - mn;
    float hue = 0.0;
    if (chroma > 0.0001) {
        if (mx == col.r) hue = mod((col.g - col.b) / chroma, 6.0);
        else if (mx == col.g) hue = (col.b - col.r) / chroma + 2.0;
        else hue = (col.r - col.g) / chroma + 4.0;
    }
    float lum = dot(col, vec3(0.299, 0.587, 0.114));
    float f = mix(100.0, bwFactor(hue), smoothstep(0.0, 0.05, chroma));
    float gray = clamp(lum * f / 100.0, 0.0, 1.0);
    vec3 outc = mix(vec3(gray), u_tintColor.rgb * gray, u_tintAmount / 100.0);
    fragColor = premul(outc, p.a);
}
