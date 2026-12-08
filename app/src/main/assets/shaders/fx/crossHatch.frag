#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// crossHatch — Hachura mangá (screentone de linhas).
// Manga screentone: diagonal hatching whose density follows luminance — one
// direction in the midtones, crossed in the shadows (two directions below
// 1/3 luminance). Single-pass approximation: hard luminance bands, no dot
// screentone (that is `halftone`), lines are pure darkening, no ink texture.
uniform float u_spacing;    // px between lines
uniform float u_angle;      // degrees
uniform float u_lineWidth;  // px
uniform float u_darkness;   // 0..1
uniform float u_invert;     // 0/1, hatch the brights instead of the darks

void main() {
    vec2 px = toPx(v_uv);
    vec4 layer = texture(u_texture, v_uv);
    vec3 base = unpremul(layer);
    float l = luma(base);
    if (u_invert > 0.5) l = 1.0 - l;
    vec2 d1 = dirOf(u_angle);
    vec2 d2 = dirOf(u_angle + 90.0);
    float s1 = abs(fract(dot(px, d1) / u_spacing + 0.5) - 0.5) * u_spacing;
    float s2 = abs(fract(dot(px, d2) / u_spacing + 0.5) - 0.5) * u_spacing;
    float w = u_lineWidth * 0.5;
    float pat1 = 1.0 - smoothstep(w * 0.5, w, s1);
    float pat2 = 1.0 - smoothstep(w * 0.5, w, s2);
    float hatch = 0.0;
    if (l < 0.66) hatch = max(hatch, pat1);
    if (l < 0.33) hatch = max(hatch, pat2);
    vec3 c = base * (1.0 - u_darkness * hatch);
    fragColor = premul(c, layer.a);
}
