#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Curves (AE) — ADBE CurvesCustom, port of the V14 shader (old Genesys engine).
// One piecewise-linear curve per channel (RGB master + R + G + B), each with two
// movable points; fixed ends at (0,0) and (1,1). Master is applied first, like AE.
uniform float u_rgbP1x;
uniform float u_rgbP1y;
uniform float u_rgbP2x;
uniform float u_rgbP2y;
uniform float u_rP1x;
uniform float u_rP1y;
uniform float u_rP2x;
uniform float u_rP2y;
uniform float u_gP1x;
uniform float u_gP1y;
uniform float u_gP2x;
uniform float u_gP2y;
uniform float u_bP1x;
uniform float u_bP1y;
uniform float u_bP2x;
uniform float u_bP2y;

float aeCurve(float x, float x1, float y1, float x2, float y2) {
    float ax = min(x1, x2);
    float ay = (x1 <= x2) ? y1 : y2;
    float bx = max(x1, x2);
    float by = (x1 <= x2) ? y2 : y1;
    ax = clamp(ax, 0.0, 1.0);
    bx = clamp(bx, 0.0, 1.0);
    if (bx - ax < 0.0001) return clamp(x, 0.0, 1.0);
    if (x <= ax) return mix(0.0, ay, clamp(x / max(ax, 0.0001), 0.0, 1.0));
    if (x >= bx) return mix(by, 1.0, clamp((x - bx) / max(1.0 - bx, 0.0001), 0.0, 1.0));
    return mix(ay, by, (x - ax) / (bx - ax));
}

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 col = unpremul(p);
    col.r = aeCurve(col.r, u_rgbP1x, u_rgbP1y, u_rgbP2x, u_rgbP2y);
    col.g = aeCurve(col.g, u_rgbP1x, u_rgbP1y, u_rgbP2x, u_rgbP2y);
    col.b = aeCurve(col.b, u_rgbP1x, u_rgbP1y, u_rgbP2x, u_rgbP2y);
    col.r = aeCurve(col.r, u_rP1x, u_rP1y, u_rP2x, u_rP2y);
    col.g = aeCurve(col.g, u_gP1x, u_gP1y, u_gP2x, u_gP2y);
    col.b = aeCurve(col.b, u_bP1x, u_bP1y, u_bP2x, u_bP2y);
    fragColor = premul(col, p.a);
}
