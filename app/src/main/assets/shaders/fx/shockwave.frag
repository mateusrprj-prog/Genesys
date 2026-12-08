#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// shockwave — Onda de choque (MMV impact ring).
// A ring expanding from `center` once per cycle, pushing pixels outward as it
// passes and fading out by the end of the cycle. Single-pass approximation:
// one displacement sample, the ring is a gaussian bump (no refraction model),
// edges clamp.
uniform vec2 u_center;      // uv
uniform float u_speed;      // cycles per second
uniform float u_amplitude;  // px of displacement
uniform float u_ringWidth;  // px
uniform float u_phase;      // degrees

void main() {
    vec2 d = toPx(v_uv - u_center);
    float r = max(length(d), 1e-4);
    float maxR = length(u_resolution) * 0.5;
    float cycle = fract(u_time * u_speed + u_phase / 360.0);
    float ringR = cycle * maxR;
    float dist = (r - ringR) / max(u_ringWidth, 1.0);
    float disp = exp(-dist * dist) * u_amplitude * (1.0 - cycle);
    vec2 uv2 = v_uv - toUv(d / r * disp);
    fragColor = texture(u_texture, uv2);
}
