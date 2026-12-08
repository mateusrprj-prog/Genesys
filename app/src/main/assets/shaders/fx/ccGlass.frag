#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
//#include fx/relief.glsl
// CC Glass (AE) — single-pass approximation of the V15 Nova port (which used
// 4 passes: height buffer, two smoothing passes, final). Here the height field
// is the layer's own pixels (Property: alpha by default), smoothed with one
// 3x3 box blur, and the layer refracts itself through the relief normal.
// Differences from the AE plugin (documented): the bump map is always the
// layer itself — the plugin can take another layer as the bump map, but a
// Kinesis generic pass has a single texture input; the height smoothing is a
// 3x3 box instead of the plugin's wide separable blur, so `softness` acts on
// the Sobel step rather than on a true blur radius.
uniform int u_property;       // 0 red, 1 green, 2 blue, 3 alpha, 4 luminance, 5 lightness
uniform float u_softness;     // px
uniform float u_height;       // -100..100
uniform float u_displacement; // px
uniform float u_lightIntensity; // multiplier, 1 = unchanged
uniform vec4 u_lightColor;
uniform int u_lightType;      // 0 distant, 1 point
uniform float u_lightHeight;  // -100..100
uniform vec2 u_lightPosition; // uv
uniform float u_lightDirection; // degrees
uniform float u_ambient;      // multiplier
uniform float u_diffuse;      // 0..1
uniform float u_specular;     // 0..1
uniform float u_roughness;    // 0.001..0.5
uniform float u_metal;        // 0..1

void main() {
    vec4 o = texture(u_texture, v_uv);
    float stepPx = 1.0 + u_softness * 0.25;
    vec2 stepUv = vec2(stepPx) / u_resolution;
    vec3 r = reliefSample(v_uv, stepUv, u_property);
    vec3 n = reliefNormal(r, u_height * 0.04, stepPx);
    // Refract the layer through the relief; fall back to the pixel itself
    // where the refracted sample is transparent (outside the layer).
    vec2 refrUv = v_uv + n.xy * (u_displacement / u_resolution);
    vec4 refr = texture(u_texture, refrUv);
    vec3 base = refr.a > 0.01 ? unpremul(refr) : unpremul(o);
    vec3 L = reliefLightDir(u_lightDirection, u_lightHeight, u_lightPosition, u_lightType, v_uv);
    float diff = max(dot(n, L), 0.0);
    vec3 V = vec3(0.0, 0.0, 1.0);
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(n, H), 0.0), clamp(1.0 / max(u_roughness, 0.001), 1.0, 500.0));
    vec3 specCol = mix(u_lightColor.rgb, base, u_metal);
    vec3 col = base * (u_ambient + u_diffuse * diff * u_lightIntensity)
        + specCol * spec * u_specular * u_lightIntensity;
    fragColor = premul(col, o.a);
}
