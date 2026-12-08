#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
//#include fx/relief.glsl
// CC Plastic (AE) — single-pass approximation of the V15 Nova port (which
// used 4 passes: a 512x2 kernel, two smoothing passes, final). Here the height
// field is the layer's own pixels (Property: alpha by default), smoothed with
// one 3x3 box blur, and shaded with a distant/point light (ambient + diffuse
// + specular), a relief shadow and dust speckle.
// Differences from the AE plugin (documented): the bump map is always the
// layer itself (the plugin can take another layer); the height smoothing is a
// 3x3 box instead of the plugin's wide blur; the shadow is a one-sample relief
// shadow instead of the plugin's shadow pass.
uniform int u_property;       // 0 red, 1 green, 2 blue, 3 alpha, 4 luminance, 5 lightness
uniform float u_softness;     // px
uniform float u_height;       // -100..100
uniform float u_cutMin;       // 0..100
uniform float u_cutMax;       // 0..100
uniform float u_lightIntensity; // multiplier, 1 = unchanged
uniform vec4 u_lightColor;
uniform int u_lightType;      // 0 distant, 1 point
uniform float u_lightHeight;  // -100..100
uniform vec2 u_lightPosition; // uv
uniform float u_lightDirection; // degrees
uniform vec4 u_ambientLightColor;
uniform float u_ambient;      // multiplier
uniform float u_diffuse;      // 0..1
uniform float u_dustAmount;   // 0..1
uniform float u_specular;     // 0..1
uniform float u_roughness;    // 0.001..0.5
uniform float u_metal;        // 0..1

void main() {
    vec4 o = texture(u_texture, v_uv);
    float stepPx = 1.0 + u_softness * 0.25;
    vec2 stepUv = vec2(stepPx) / u_resolution;
    // Gradient of the height field clipped to [cutMin, cutMax] (the plugin's
    // Cut Min/Max); defaults 0/100 leave the field unchanged.
    vec3 r = reliefSampleC(v_uv, stepUv, u_property, u_cutMin / 100.0, u_cutMax / 100.0);
    vec3 n = reliefNormal(r, u_height * 0.04, stepPx);
    vec3 L = reliefLightDir(u_lightDirection, u_lightHeight, u_lightPosition, u_lightType, v_uv);
    float diff = max(dot(n, L), 0.0);
    vec3 V = vec3(0.0, 0.0, 1.0);
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(n, H), 0.0), clamp(1.0 / max(u_roughness, 0.001), 1.0, 500.0));
    // One-sample relief shadow: the height 6 px towards the light, if higher
    // than here, casts a shadow on this pixel.
    vec2 lxy = L.xy;
    if (dot(lxy, lxy) < 0.000001) lxy = vec2(1.0, 0.0);
    vec2 shUv = v_uv - normalize(lxy) * (6.0 / u_resolution);
    float shH = reliefHeight(texture(u_texture, shUv), u_property);
    float shadow = 1.0 - 0.5 * smoothstep(0.0, 0.2, shH - r.x);
    vec3 base = unpremul(o);
    vec3 specCol = mix(u_lightColor.rgb, base, u_metal);
    vec3 col = base * (u_ambient * u_ambientLightColor.rgb + u_diffuse * diff * u_lightIntensity * u_lightColor.rgb) * shadow
        + specCol * spec * u_specular * u_lightIntensity;
    float dust = hash2(floor(toPx(v_uv) / 2.0), 13.7) - 0.5;
    col += dust * u_dustAmount * 0.5;
    fragColor = premul(col, o.a);
}
