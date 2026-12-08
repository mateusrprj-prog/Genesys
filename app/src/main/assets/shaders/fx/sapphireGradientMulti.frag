#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// S_GradientMulti (Sapphire) — adapted from the V14 shader (old Genesys engine).
// V14 had 6 fixed colour/position pairs; this port uses the Kinesis STOPS
// parameter (2..8 stops, edited in the gradient editor), which covers the
// same 6-stop default and lets the user add or remove stops. Linear (angle)
// or radial (centre) gradient; generator, so it combines with the layer
// through mode/mix (u_mode/u_mix come from common.glsl).
uniform int u_stopsCount;
uniform float u_stopsOffset[8];
uniform vec4 u_stopsColor[8]; // straight colour
uniform int u_shape;    // 0 linear, 1 radial
uniform float u_angle;  // degrees
uniform vec2 u_center;  // uv
uniform float u_opacity; // 0..1

vec4 gradientAt(float x) {
    vec4 c = u_stopsColor[0];
    if (x <= u_stopsOffset[0]) return c;
    for (int i = 1; i < 8; i++) {
        if (i >= u_stopsCount) break;
        float o0 = u_stopsOffset[i - 1], o1 = u_stopsOffset[i];
        if (x <= o1) return mix(u_stopsColor[i - 1], u_stopsColor[i], o1 > o0 ? (x - o0) / (o1 - o0) : 1.0);
        c = u_stopsColor[i];
    }
    return c;
}

void main() {
    vec4 p = texture(u_texture, v_uv);
    float aspect = u_resolution.x / u_resolution.y;
    float gpos;
    if (u_shape == 0) {
        vec2 dir = dirOf(u_angle);
        gpos = clamp(dot(v_uv - 0.5, dir) + 0.5, 0.0, 1.0);
    } else {
        gpos = clamp(length((v_uv - u_center) * vec2(aspect, 1.0)) * 1.41421356, 0.0, 1.0);
    }
    vec4 g = gradientAt(gpos);
    fragColor = combine(p, vec4(g.rgb, g.a * u_opacity));
}
