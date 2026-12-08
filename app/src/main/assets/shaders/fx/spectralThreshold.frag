#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Spectral threshold — like fx/threshold.frag, but with a soft edge (u_softness)
// instead of the fixed 0.2 ramp, and a Based On switch: colour channels (luma)
// or the alpha channel. DO NOT edit threshold.frag for this: deepGlow shares it.
// Used only by Compositor.spectralGlow().
uniform float u_threshold; // 0..1
uniform float u_softness;  // 0..1, width of the threshold ramp
uniform int u_basedOn;     // 0 alpha, 1 colour

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 c = unpremul(p);
    float v = (u_basedOn == 0) ? p.a : luma(c);
    float lo = u_threshold;
    float hi = min(u_threshold + max(u_softness, 0.001), 1.0001);
    float k = smoothstep(lo, hi, v);
    fragColor = p * k;
}
