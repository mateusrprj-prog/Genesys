#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Spectral Glow combine — the three blur scales of Compositor.spectralGlow()
// (small, mid, full radius) each get a distinct hue before they are summed:
// the small scale keeps the tint hue, the mid scale rotates +120 deg times the
// dispersion and the full scale -120 deg times the dispersion, so the glow opens
// into a spectrum. Composition mirrors aeGlow.frag: Operation (none / normal /
// add / screen) then Composite (above / behind / none).
uniform sampler2D u_blur1;  // small radius
uniform sampler2D u_blur2;
uniform sampler2D u_blur3;  // full radius
uniform vec3 u_weights;     // normalized by the falloff
uniform float u_intensity;
uniform vec4 u_color;
uniform float u_dispersion; // 0..1, how far the scales spread in hue
uniform int u_operation;    // 0 none, 1 normal, 2 add, 3 screen
uniform int u_composite;    // 0 above, 1 behind, 2 none

// Rotates a colour around the grey axis by `angle` degrees (hue-rotation matrix).
vec3 hueRotate(vec3 c, float angle) {
    float a = radians(angle);
    float cs = cos(a), sn = sin(a);
    // Columns of the row-major hue-rotation matrix, so m * c applies it as written.
    mat3 m = mat3(
        vec3(0.299 + 0.701 * cs + 0.168 * sn, 0.299 - 0.299 * cs - 0.328 * sn, 0.299 - 0.299 * cs + 1.250 * sn),
        vec3(0.587 - 0.587 * cs + 0.330 * sn, 0.587 + 0.413 * cs + 0.164 * sn, 0.587 - 0.587 * cs - 1.050 * sn),
        vec3(0.114 - 0.114 * cs - 0.497 * sn, 0.114 - 0.114 * cs + 0.497 * sn, 0.114 + 0.886 * cs - 0.203 * sn));
    return m * c;
}

void main() {
    vec4 o = texture(u_texture, v_uv);
    vec4 b1 = texture(u_blur1, v_uv);
    vec4 b2 = texture(u_blur2, v_uv);
    vec4 b3 = texture(u_blur3, v_uv);
    float d = u_dispersion * 120.0;
    vec3 l1 = b1.rgb;
    vec3 l2 = hueRotate(unpremul(b2), d) * b2.a;
    vec3 l3 = hueRotate(unpremul(b3), -d) * b3.a;
    vec3 light = (l1 * u_weights.x + l2 * u_weights.y + l3 * u_weights.z) * u_color.rgb * u_color.a * u_intensity;
    float ga = clamp(b1.a * u_weights.x + b2.a * u_weights.y + b3.a * u_weights.z, 0.0, 1.0);
    vec4 g = vec4(light, ga);
    g = clamp(g, 0.0, 1.0);
    g.rgb = min(g.rgb, vec3(g.a));
    vec4 r;
    if (u_operation == 0) {
        r = g;
    } else if (u_operation == 1) {
        r = o + g * (1.0 - o.a);
    } else if (u_operation == 2) {
        float uniao = o.a + g.a - o.a * g.a;
        r = vec4(min(o.rgb + g.rgb, vec3(1.0)), uniao);
    } else {
        r = o + g - o * g;
    }
    if (u_composite == 0) r = o + r * (1.0 - o.a);
    else if (u_composite == 1) r = r + o * (1.0 - r.a);
    r = clamp(r, 0.0, 1.0);
    r.rgb = min(r.rgb, vec3(r.a));
    fragColor = r;
}
