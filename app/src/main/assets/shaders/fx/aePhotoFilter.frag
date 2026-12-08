#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Photo Filter (AE) — ADBE Photo Filter, port of the V14 shader (old Genesys engine).
// Colours the layer with the filter colour at the given density; "Preserve
// luminosity" normalises the filter by its own luminance and restores the pixel
// luminance afterwards (the Photoshop/AE method). The AE filter presets
// ("Warming Filter (85)" etc.) are colours: pick the colour, not a preset.
uniform vec4 u_filterColor;
uniform float u_density; // 0..100
uniform float u_preserveLuminosity; // 0/1 (BOOLEAN params arrive as float)

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 col = unpremul(p);
    float flum = dot(u_filterColor.rgb, vec3(0.2126, 0.7152, 0.0722));
    vec3 filtered = col * (u_filterColor.rgb / max(flum, 0.0001));
    if (u_preserveLuminosity > 0.5) {
        float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
        float fl = dot(filtered, vec3(0.2126, 0.7152, 0.0722));
        if (fl > 0.0001) filtered *= lum / fl;
    }
    vec3 outc = mix(col, filtered, u_density / 100.0);
    fragColor = premul(outc, p.a);
}
