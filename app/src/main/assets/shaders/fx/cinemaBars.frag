#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// cinemaBars — Barras de cinema (letterbox).
// Opaque bars top and bottom, `height` percent of the frame each. The bars use
// `barColor` (including its alpha); the rest of the layer is untouched.
uniform float u_height;     // 0..0.4, fraction of frame height per bar
uniform vec4 u_barColor;

void main() {
    vec4 layer = texture(u_texture, v_uv);
    if (v_uv.y < u_height || v_uv.y > 1.0 - u_height) {
        fragColor = vec4(u_barColor.rgb * u_barColor.a, u_barColor.a);
    } else {
        fragColor = layer;
    }
}
