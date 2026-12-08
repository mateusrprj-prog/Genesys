#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// sliceGlitch — Fatias glitch (MMV digital glitch).
// Horizontal bands (`sliceHeight` tall) shift sideways by a hashed amount;
// the bands change every 1/`speed` seconds. Each shifted band also splits
// red/blue by `rgbSplit`. Single-pass approximation: the shift is a hard
// cut (no smear between bands) and the RGB split reuses the same alpha for
// all three channels.
uniform float u_sliceHeight; // px
uniform float u_amount;      // 0..1
uniform float u_speed;       // band changes per second
uniform float u_rgbSplit;    // px
uniform float u_seed;

void main() {
    float row = floor(toPx(v_uv).y / max(u_sliceHeight, 1.0));
    float t = floor(u_time * u_speed);
    float h1 = hash2(vec2(row, t), u_seed);
    float h2 = hash2(vec2(row, t + 17.0), u_seed);
    float shift = 0.0;
    if (h2 > 0.5) shift = (h1 - 0.5) * u_amount * 120.0;
    vec2 uv2 = v_uv + vec2(shift / u_resolution.x, 0.0);
    vec2 sp = vec2(u_rgbSplit / u_resolution.x, 0.0);
    float r = texture(u_texture, uv2 + sp).r;
    float g = texture(u_texture, uv2).g;
    float b = texture(u_texture, uv2 - sp).b;
    float a = texture(u_texture, uv2).a;
    fragColor = vec4(vec3(r, g, b), a);
}
