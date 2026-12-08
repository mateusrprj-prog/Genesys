#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// waveWarp — Onda (AE Wave Warp, single-pass).
// Displaces the layer along the perpendicular of `angle` with a sine, triangle
// or square wave travelling along `angle`. Approximation: one displacement
// sample, no motion blur, edges clamp (texture CLAMP_TO_EDGE).
uniform int u_waveType;     // 0 sine, 1 triangle, 2 square
uniform float u_angle;      // degrees, wave travel direction
uniform float u_wavelength; // px
uniform float u_amplitude;  // px
uniform float u_speed;      // cycles per second (negative = backwards)
uniform float u_phase;      // degrees

void main() {
    vec2 axis = dirOf(u_angle);
    vec2 perp = vec2(-axis.y, axis.x);
    float coord = dot(toPx(v_uv), axis);
    float ph = coord * 6.28318530718 / max(u_wavelength, 1.0)
        + u_time * u_speed * 6.28318530718 + radians(u_phase);
    float s = sin(ph);
    float w = s;
    if (u_waveType == 1) w = asin(clamp(s, -1.0, 1.0)) * 0.63661977236;
    else if (u_waveType == 2) w = sign(s);
    vec2 off = perp * w * u_amplitude;
    fragColor = texture(u_texture, v_uv - toUv(off));
}
