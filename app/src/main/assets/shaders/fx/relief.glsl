// Shared relief helpers for CC Glass / CC Plastic (single-pass relief from the
// layer itself). Included with `//#include fx/relief.glsl`; ShaderLibrary.kt
// and tools/check_shaders.py expand includes recursively.
// `property` selects the height source: 0 red, 1 green, 2 blue, 3 alpha,
// 4 luminance, 5 lightness (the same order as the AE plugins).

// Height of one pixel from the chosen property (0..1).
float reliefHeight(vec4 px, int property) {
    vec3 c = unpremul(px);
    if (property == 0) return c.r;
    if (property == 1) return c.g;
    if (property == 2) return c.b;
    if (property == 3) return px.a;
    if (property == 4) return luma(c);
    return (max(c.r, max(c.g, c.b)) + min(c.r, min(c.g, c.b))) * 0.5;
}

// 3x3 box-blurred height (.x) and Sobel gradient (.y = d/dx, .z = d/dy, in
// height units per tap step) around `uv`. `stepUv` is one tap step in uv.
// Each tap height is clipped to [cutMin, cutMax] first, so the gradient is
// the gradient of the clipped field (CC Plastic's Cut Min/Max).
vec3 reliefSampleC(vec2 uv, vec2 stepUv, int property, float cutMin, float cutMax) {
    float span = max(cutMax - cutMin, 0.001);
    float h00 = clamp((reliefHeight(texture(u_texture, uv + vec2(-stepUv.x, -stepUv.y)), property) - cutMin) / span, 0.0, 1.0);
    float h10 = clamp((reliefHeight(texture(u_texture, uv + vec2(0.0, -stepUv.y)), property) - cutMin) / span, 0.0, 1.0);
    float h20 = clamp((reliefHeight(texture(u_texture, uv + vec2(stepUv.x, -stepUv.y)), property) - cutMin) / span, 0.0, 1.0);
    float h01 = clamp((reliefHeight(texture(u_texture, uv + vec2(-stepUv.x, 0.0)), property) - cutMin) / span, 0.0, 1.0);
    float h11 = clamp((reliefHeight(texture(u_texture, uv), property) - cutMin) / span, 0.0, 1.0);
    float h21 = clamp((reliefHeight(texture(u_texture, uv + vec2(stepUv.x, 0.0)), property) - cutMin) / span, 0.0, 1.0);
    float h02 = clamp((reliefHeight(texture(u_texture, uv + vec2(-stepUv.x, stepUv.y)), property) - cutMin) / span, 0.0, 1.0);
    float h12 = clamp((reliefHeight(texture(u_texture, uv + vec2(0.0, stepUv.y)), property) - cutMin) / span, 0.0, 1.0);
    float h22 = clamp((reliefHeight(texture(u_texture, uv + vec2(stepUv.x, stepUv.y)), property) - cutMin) / span, 0.0, 1.0);
    float hb = (h00 + h10 + h20 + h01 + h11 + h21 + h02 + h12 + h22) / 9.0;
    float gx = (h20 + 2.0 * h21 + h22) - (h00 + 2.0 * h01 + h02);
    float gy = (h02 + 2.0 * h12 + h22) - (h00 + 2.0 * h10 + h20);
    return vec3(hb, gx, gy);
}

// Unclipped version (cutMin 0, cutMax 1 = identity).
vec3 reliefSample(vec2 uv, vec2 stepUv, int property) {
    return reliefSampleC(uv, stepUv, property, 0.0, 1.0);
}

// Surface normal from the Sobel gradient. `heightK` scales the relief;
// `stepPx` is the tap step in pixels (the Sobel sum spans 8 steps).
vec3 reliefNormal(vec3 r, float heightK, float stepPx) {
    float s = heightK / (8.0 * max(stepPx, 1.0));
    return normalize(vec3(-r.y * s, -r.z * s, 1.0));
}

// Light direction (from the surface towards the light).
// Distant light: `lightDirection` is the screen angle (clockwise) and
// `lightHeight` the elevation (-100 = from below, 0 = grazing, 100 = overhead).
// Point light: the light sits at `lightPosition` (uv), `lightHeight` px above
// the plane; `lightDirection` is ignored.
vec3 reliefLightDir(float lightDirection, float lightHeight, vec2 lightPosition, int lightType, vec2 uv) {
    if (lightType == 1) {
        vec2 d = (lightPosition - uv) * u_resolution;
        return normalize(vec3(d, max(lightHeight, 1.0)));
    }
    vec2 dir = dirOf(lightDirection);
    float h = clamp(lightHeight / 100.0, -1.0, 1.0);
    float horiz = sqrt(max(0.0, 1.0 - h * h));
    return normalize(vec3(dir * horiz, h));
}
