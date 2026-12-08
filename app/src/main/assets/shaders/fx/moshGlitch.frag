#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// moshGlitch — Datamosh (MMV block glitch).
// The frame is cut into blocks; some blocks are displaced by a hashed vector
// that changes every 1/`speed` seconds, with a half-strength second sample
// for a smeared look. Single-pass approximation of datamoshing: there is no
// real motion-vector propagation, the displacement is pseudo-random per block.
uniform float u_blockSize;  // px
uniform float u_amount;     // 0..1
uniform float u_speed;      // block changes per second
uniform float u_seed;

void main() {
    vec2 block = floor(toPx(v_uv) / max(u_blockSize, 1.0));
    float t = floor(u_time * u_speed);
    float h = hash2(block, t + u_seed);
    vec2 disp = vec2(0.0);
    if (h > 0.55) {
        float hx = hash2(block + vec2(13.7, 0.0), t + u_seed);
        float hy = hash2(block + vec2(0.0, 91.7), t + u_seed);
        disp = (vec2(hx, hy) - 0.5) * u_amount * u_blockSize * 2.0;
    }
    vec2 uv2 = v_uv + toUv(disp);
    vec4 c1 = texture(u_texture, uv2);
    vec4 c2 = texture(u_texture, v_uv + toUv(disp * 0.5));
    fragColor = mix(c1, c2, 0.3);
}
