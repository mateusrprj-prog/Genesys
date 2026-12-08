#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// lightLeak — Vazamento de luz (MMV / filme analógico).
// Warm light leaking in from the edge `angle` points to, with a slow drift
// when animated and a faint noise breakup so the gradient is not perfectly
// smooth. Additive: it can only brighten, never darken.
uniform vec4 u_leakColor;
uniform float u_intensity;  // 0..2
uniform float u_angle;      // degrees, direction the leak comes from
uniform float u_spread;     // 0..1, how far into the frame it reaches
uniform float u_speed;      // drift cycles per second
uniform float u_animate;    // 0/1

void main() {
    vec2 axis = dirOf(u_angle);
    float along = dot(toPx(v_uv), axis) / length(u_resolution) * 0.5 + 0.5;
    float drift = 0.0;
    if (u_animate > 0.5) drift = sin(u_time * u_speed * 6.28318530718) * 0.05;
    float pos = clamp(along + drift, 0.0, 1.0);
    float fall = pow(pos, mix(4.0, 1.0, clamp(u_spread, 0.0, 1.0)));
    float leak = fall * (0.75 + 0.25 * vnoise(v_uv * 3.0, 4.0));
    vec4 layer = texture(u_texture, v_uv);
    vec3 base = unpremul(layer);
    vec3 c = base + u_leakColor.rgb * leak * u_intensity * 0.6;
    fragColor = premul(c, layer.a);
}
