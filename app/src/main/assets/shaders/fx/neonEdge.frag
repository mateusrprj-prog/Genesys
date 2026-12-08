#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// neonEdge — Borda neon (MMV glowing outline).
// Sobel edges drawn in `edgeColor` with a wider, weaker halo (`glow`). Unlike
// `outline` (plain edges), this is the glowing-contour look used on characters
// and titles in MMVs. Single-pass approximation: 3x3 Sobel plus one wider tap
// for the halo, no true blur.
uniform vec4 u_edgeColor;
uniform float u_threshold;  // 0..1, edge strength gate
uniform float u_thickness;  // px, Sobel sample radius
uniform float u_intensity;  // 0..4
uniform float u_glow;       // 0..1, halo strength

float lumaAt(vec2 uv) { return luma(unpremul(texture(u_texture, uv))); }

float sobel(vec2 px) {
    float tl = lumaAt(v_uv + vec2(-px.x, -px.y));
    float tm = lumaAt(v_uv + vec2(0.0, -px.y));
    float tr = lumaAt(v_uv + vec2(px.x, -px.y));
    float ml = lumaAt(v_uv + vec2(-px.x, 0.0));
    float mr = lumaAt(v_uv + vec2(px.x, 0.0));
    float bl = lumaAt(v_uv + vec2(-px.x, px.y));
    float bm = lumaAt(v_uv + vec2(0.0, px.y));
    float br = lumaAt(v_uv + vec2(px.x, px.y));
    float gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
    float gy = -tl - 2.0 * tm - tr + bl + 2.0 * bm + br;
    return length(vec2(gx, gy));
}

void main() {
    vec2 px = vec2(u_thickness, u_thickness) / u_resolution;
    float edge = sobel(px);
    float mask = smoothstep(u_threshold, u_threshold + 0.1, edge);
    float halo = smoothstep(u_threshold, u_threshold + 0.1, sobel(px * 2.0)) * 0.5;
    vec4 layer = texture(u_texture, v_uv);
    vec3 base = unpremul(layer);
    vec3 c = base * (1.0 - mask * 0.6)
        + u_edgeColor.rgb * mask * u_intensity
        + u_edgeColor.rgb * halo * u_glow;
    fragColor = premul(c, layer.a);
}
