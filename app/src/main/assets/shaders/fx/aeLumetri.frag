#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Lumetri Color (AE) — ADBE Lumetri, port of the V14 shader (old Genesys engine).
// Single-pass colour pipeline: Basic Correction (exposure, contrast, highlights,
// shadows, whites, blacks, temperature, tint, saturation, vibrance) + vignette.
// The temperature/tint gains and the highlight/shadow weights are calibrations:
// Lumetri uses Adobe's internal LUTs, which have no public formula (see V14 notes).
uniform float u_exposure;    // EV, -5..5
uniform float u_contrast;    // -100..100
uniform float u_highlights;  // -100..100
uniform float u_shadows;     // -100..100
uniform float u_whites;      // -100..100
uniform float u_blacks;      // -100..100
uniform float u_temperature; // -100..100
uniform float u_tint;        // -100..100
uniform float u_saturation;  // 0..200 (100 = unchanged)
uniform float u_vibrance;    // -100..100
uniform float u_vignetteAmount;   // -100..100
uniform float u_vignetteMidpoint; // 0..100
uniform float u_vignetteRoundness;// -100..100
uniform float u_vignetteFeather;  // 0..100

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 col = unpremul(p);
    col *= pow(2.0, u_exposure);
    col = (col - 0.5) * (1.0 + u_contrast / 100.0) + 0.5;
    float lum = dot(clamp(col, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
    float hl = smoothstep(0.5, 1.0, lum);
    float sh = 1.0 - smoothstep(0.0, 0.5, lum);
    float wh = smoothstep(0.6, 1.0, lum);
    float bl = 1.0 - smoothstep(0.0, 0.4, lum);
    col *= 1.0 + (u_highlights / 100.0) * hl * 0.75;
    col *= 1.0 + (u_shadows / 100.0) * sh * 0.75;
    col *= 1.0 + (u_whites / 100.0) * wh;
    col *= 1.0 + (u_blacks / 100.0) * bl;
    col = max(col, 0.0);
    float t = u_temperature / 100.0;
    col.r *= 1.0 + 0.12 * t;
    col.g *= 1.0 + 0.02 * t;
    col.b *= 1.0 - 0.10 * t;
    float tn = u_tint / 100.0;
    col.r *= 1.0 + 0.04 * tn;
    col.g *= 1.0 - 0.08 * tn;
    col.b *= 1.0 + 0.04 * tn;
    lum = dot(clamp(col, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
    col = mix(vec3(lum), col, u_saturation / 100.0);
    float mx = max(col.r, max(col.g, col.b));
    float mn = min(col.r, min(col.g, col.b));
    float sat = (mx > 1e-4) ? (mx - mn) / mx : 0.0;
    col = mix(vec3(lum), col, 1.0 + clamp(u_vibrance / 100.0, -1.0, 1.0) * (1.0 - sat));
    float aspect = u_resolution.x / u_resolution.y;
    vec2 q = (v_uv - 0.5) * vec2(aspect, 1.0);
    float rr = length(q);
    float mid = 0.2 + 0.6 * (u_vignetteMidpoint / 100.0);
    float feather = 0.05 + 0.5 * (u_vignetteFeather / 100.0);
    float rf = 1.0 - (u_vignetteRoundness / 100.0) * 0.5;
    float vig = smoothstep(mid, mid + feather, rr * rf);
    col *= 1.0 - (u_vignetteAmount / 100.0) * vig;
    fragColor = premul(col, p.a);
}
