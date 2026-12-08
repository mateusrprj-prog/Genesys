#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Anamorphic Flare — horizontal streak through the highlights: 25 taps along the
// row, each thresholded like BCC Glint, weighted by exp(-|dx|) so the streak
// fades with distance from its source. Tinted (blue by default) and added.
uniform float u_intensity; // 0..4
uniform float u_threshold; // 0..1
uniform vec4 u_color;
uniform float u_length;    // px (already scaled to output pixels)

void main() {
    vec4 o = texture(u_texture, v_uv);
    if (u_intensity <= 0.0 || u_length <= 0.0) { fragColor = o; return; }
    vec2 texel = 1.0 / u_resolution;
    float stepPx = u_length / 12.0;
    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    for (int i = -12; i <= 12; i++) {
        float f = float(i) / 12.0;
        float w = exp(-abs(f) * 3.0);
        vec4 s = texture(u_texture, v_uv + vec2(float(i) * stepPx * texel.x, 0.0));
        float m = smoothstep(u_threshold, u_threshold + 0.08, luma(unpremul(s)));
        acc += s.rgb * m * w;
        wsum += w;
    }
    vec3 flare = acc / max(wsum, 0.0001) * u_color.rgb * u_intensity;
    fragColor = vec4(clamp(unpremul(o) + flare, 0.0, 1.0) * o.a, o.a);
}
