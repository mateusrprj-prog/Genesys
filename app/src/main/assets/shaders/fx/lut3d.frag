#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// LUT 3D — applies a built-in .cube table (HALD layout: texture (N*N) x N,
// texel (r + g*N, b)). Manual trilinear: lerp between the two neighbouring
// B slices, then bilinear inside each slice. The LUT is looked up on the
// unpremultiplied colour and mixed back by u_amount; alpha is preserved.
uniform sampler2D u_lut;
uniform int u_lutSize;      // N (17 or 32), set by Compositor.lut3d
uniform float u_amount;     // 0..1
uniform vec3 u_domainMin;   // .cube DOMAIN_MIN (0 by default)
uniform vec3 u_domainMax;   // .cube DOMAIN_MAX (1 by default)

vec3 sampleLut(vec3 idx) {
    float n = float(u_lutSize);
    vec2 uv = vec2(idx.x + idx.y * n + 0.5, idx.z + 0.5) / vec2(n * n, n);
    return texture(u_lut, uv).rgb;
}

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 col = unpremul(p);
    vec3 q = clamp((col - u_domainMin) / max(u_domainMax - u_domainMin, vec3(0.0001)), 0.0, 1.0);
    float n = float(u_lutSize);
    vec3 scaled = q * (n - 1.0);
    vec3 lo = floor(scaled);
    vec3 hi = min(lo + 1.0, n - 1.0);
    vec3 t = fract(scaled);
    // 8 corners, trilinear: x fastest, then y, then z.
    vec3 c000 = sampleLut(vec3(lo.x, lo.y, lo.z));
    vec3 c100 = sampleLut(vec3(hi.x, lo.y, lo.z));
    vec3 c010 = sampleLut(vec3(lo.x, hi.y, lo.z));
    vec3 c110 = sampleLut(vec3(hi.x, hi.y, lo.z));
    vec3 c001 = sampleLut(vec3(lo.x, lo.y, hi.z));
    vec3 c101 = sampleLut(vec3(hi.x, lo.y, hi.z));
    vec3 c011 = sampleLut(vec3(lo.x, hi.y, hi.z));
    vec3 c111 = sampleLut(vec3(hi.x, hi.y, hi.z));
    vec3 lut = mix(mix(mix(c000, c100, t.x), mix(c010, c110, t.x), t.y),
                   mix(mix(c001, c101, t.x), mix(c011, c111, t.x), t.y), t.z);
    fragColor = premul(mix(col, lut, u_amount), p.a);
}
