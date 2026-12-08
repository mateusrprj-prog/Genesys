#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// kaleidoscope — Caleidoscópio.
// Folds the layer into `segments` mirrored wedges around `center`. Single-pass
// approximation: hard fold (no blending at the seams), edges clamp, so wedges
// sampling outside the frame show a stretched edge.
uniform int u_segments;     // 2..16
uniform vec2 u_center;      // uv
uniform float u_rotation;   // degrees
uniform float u_zoom;       // 0.5..4

void main() {
    vec2 p = toPx(v_uv - u_center) / max(u_zoom, 0.001);
    p = rotate2(p, u_rotation);
    float ang = atan(p.y, p.x);
    float r = length(p);
    float seg = 6.28318530718 / float(max(u_segments, 2));
    ang = mod(ang, seg);
    if (ang > seg * 0.5) ang = seg - ang;
    vec2 p2 = vec2(cos(ang), sin(ang)) * r;
    vec2 uv2 = u_center + toUv(p2);
    fragColor = texture(u_texture, uv2);
}
