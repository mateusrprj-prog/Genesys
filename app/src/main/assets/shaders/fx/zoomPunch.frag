#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// zoomPunch — Soco de zoom (MMV beat punch).
// Scales the layer around `center` with a sharp attack and exponential decay
// on every beat (`frequency` beats per second). Single-pass: one sample, edges
// clamp (texture CLAMP_TO_EDGE), so a strong punch shows a stretched edge.
uniform float u_amount;     // 0..1, extra zoom at the beat
uniform float u_frequency;  // Hz
uniform float u_phase;      // degrees
uniform vec2 u_center;      // uv

void main() {
    float p = fract(u_time * u_frequency + u_phase / 360.0);
    float punch = pow(1.0 - p, 3.0);
    float scale = 1.0 + u_amount * punch;
    vec2 uv2 = u_center + (v_uv - u_center) / scale;
    fragColor = texture(u_texture, uv2);
}
