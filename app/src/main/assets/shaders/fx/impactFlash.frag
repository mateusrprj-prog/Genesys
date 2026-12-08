#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// impactFlash — Flash de impacto (MMV beat flash).
// Pushes the layer towards `flashColor`, gated by luminance: at the default
// threshold the flash covers almost the whole frame (a beat hit); raising the
// threshold restricts it to the highlights. Keyframe `intensity` for the hit:
// 0..1 mixes towards the colour, above 1 adds extra light on top.
uniform vec4 u_flashColor;
uniform float u_intensity;  // 0..4
uniform float u_threshold;  // 0..1, luminance gate
uniform float u_softness;   // 0..1, gate feather

void main() {
    vec4 layer = texture(u_texture, v_uv);
    vec3 base = unpremul(layer);
    float l = luma(base);
    float gate = smoothstep(u_threshold, u_threshold + max(u_softness, 0.001), l);
    float t = clamp(u_intensity * gate, 0.0, 1.0);
    vec3 c = mix(base, u_flashColor.rgb, t);
    if (u_intensity > 1.0) c += u_flashColor.rgb * (u_intensity - 1.0) * gate * 0.25;
    fragColor = premul(c, layer.a);
}
