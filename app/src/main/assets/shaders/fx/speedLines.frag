#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// speedLines — Linhas de velocidade (MMV/mangá).
// Manga action lines radiating from `center`: a fixed set of angular sectors,
// some randomly empty, scrolling outward over time. Single-pass approximation:
// the lines are drawn over the layer (additive), they do not occlude it and
// there is no per-line tapering beyond the radial envelope.
uniform vec2 u_center;      // uv
uniform int u_lines;        // sector count
uniform float u_length;     // 0..1, fraction of the half-diagonal the lines reach
uniform float u_thickness;  // px
uniform float u_speed;      // outward flow, cycles per second (negative = inward)
uniform vec4 u_lineColor;
uniform float u_amount;     // 0..1

void main() {
    vec2 px = toPx(v_uv - u_center);
    float r = max(length(px), 1e-4);
    float maxR = length(u_resolution) * 0.5;
    float ang = atan(px.y, px.x);
    float sectors = float(max(u_lines, 1));
    float f = fract(ang * sectors / 6.28318530718 + 0.5);
    float arcDist = abs(f - 0.5) * (6.28318530718 / sectors) * r;
    float line = 1.0 - smoothstep(u_thickness * 0.5, u_thickness, arcDist);
    float sectorIdx = floor(ang * sectors / 6.28318530718 + 0.5);
    float keep = step(0.35, hash2(vec2(sectorIdx, 0.0), 0.0));
    float flow = fract(r / max(u_length * maxR, 1.0) - u_time * u_speed * 0.5);
    float env = smoothstep(0.0, 0.15, flow) * (1.0 - smoothstep(0.7, 1.0, flow));
    env *= smoothstep(0.0, 0.05, r / maxR);
    float a = line * keep * env * u_amount;
    vec4 layer = texture(u_texture, v_uv);
    vec3 base = unpremul(layer);
    vec3 add = u_lineColor.rgb * a;
    fragColor = premul(base + add, max(layer.a, a * u_lineColor.a));
}
