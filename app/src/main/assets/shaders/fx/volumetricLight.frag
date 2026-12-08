#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Volumetric Light — fake light shaft: samples the layer along the ray from the
// light position to each pixel (u_samples steps: 16 in the preview while playing,
// 48 on export), weighting each step by the brightness found there, by decay and
// by animated fbm dust. HONEST LIMIT: there is no occlusion buffer, so the shaft
// is NOT blocked by objects in front of the light — bright pixels anywhere along
// the ray feed the beam.
uniform vec2 u_position;   // uv of the light (POINT param, converted by setEffectUniforms)
uniform float u_intensity; // 0..5
uniform float u_density;   // 0..1
uniform float u_decay;     // 0..1, per-step keep factor (higher = longer beam)
uniform vec4 u_color;

void main() {
    vec4 o = texture(u_texture, v_uv);
    if (u_intensity <= 0.0 || u_density <= 0.0) { fragColor = o; return; }
    int n = max(u_samples, 1);
    vec2 dir = v_uv - u_position;
    float dist = length(dir * u_resolution);
    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    float att = 1.0;
    for (int i = 0; i < 48; i++) {
        if (i >= n) break;
        float t = (float(i) + 0.5) / float(n);
        vec2 uv = u_position + dir * t;
        vec4 s = texture(u_texture, uv);
        vec3 c = unpremul(s);
        float bright = luma(c);
        // Dust breaks the beam up; it drifts slowly with layer time.
        float dust = 0.55 + 0.45 * fbm(toPx(uv) * 0.012 + vec2(u_time * 6.0, u_time * 3.0), 3, 1.0);
        acc += c * bright * att * dust;
        wsum += att;
        att *= u_decay;
    }
    vec3 shaft = acc / max(wsum, 0.0001) * u_color.rgb * u_intensity * u_density;
    // Fade the shaft with distance from the light so it reads as a beam, not a wash.
    shaft *= exp(-dist * 0.0012);
    fragColor = vec4(clamp(unpremul(o) + shaft, 0.0, 1.0) * o.a, o.a);
}
