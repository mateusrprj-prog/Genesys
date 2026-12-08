#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Fractal Noise (AE) — ADBE Fractal Noise, single-pass approximation of the
// V15 Nova port (which used a 64x65 double-precision grid pass plus a final
// pass, ~24 KB of GLSL with uvec2 double emulation).
//
// What is kept from the AE effect: the 17 fractal types (same order and
// names), the 4 noise types, Transform (rotation, uniform/separate scale,
// offset), Sub Settings (influence, scaling, rotation, offset), Evolution,
// Complexity, Contrast, Brightness, Overflow and Invert, with the same
// octave structure as the Nova port (per-octave rotation + sub-offset, the
// type-specific accumulation: turbulent products, max, domain warps for
// Smeary/Swirly, step noise for Rocky, subscale interpolation, logistic
// growth for Small Bumps/Strings, gradient magnitude for Threads).
//
// What is approximated (honest limits of the single-pass Kinesis path):
// - Noise is float value noise (common.glsl integer hashing), not the
//   double-precision grid of the Nova port, so values are not bit-identical
//   to the AE plugin; the look and the type behaviour match.
// - Complexity is capped at 8 octaves (the AE plugin goes to 20); the
//   Kinesis fbm helper has the same cap.
// - Noise Type "Spline" shares the quintic interpolation with "Soft Linear"
//   (the AE difference lives in the lattice generation the grid pass did).
// - Cycle Evolution / Cycle (in Revolutions) are not implemented: animate
//   the Evolution parameter with keyframes instead (it is animatable).
// - Perspective Offset and Center Subscale are not implemented (they need
//   the 3D camera / the grid pass).
// - Overflow "Allow HDR" is clamped by the 8-bit pipeline at the end, so it
//   behaves like Clip on output.
uniform int u_fractalType;   // 0..16, see tipoOf()
uniform int u_noiseType;     // 0 block, 1 linear, 2 soft linear, 3 spline
uniform float u_invert;      // 0/1 (BOOLEAN params arrive as float)
uniform float u_contrast;    // multiplier, 1 = unchanged
uniform float u_brightness;  // -1..1
uniform int u_overflow;      // 0 clip, 1 soft clamp, 2 wrap back, 3 allow HDR
uniform float u_rotation;    // degrees
uniform int u_scaleMode;     // 0 uniform, 1 separate
uniform float u_scale;       // percent, 100 = base cell of 200 px
uniform float u_scaleWidth;  // percent
uniform float u_scaleHeight; // percent
uniform vec2 u_offset;       // uv
uniform int u_complexity;    // 1..8
uniform float u_subInfluence;// 0..1, amplitude falloff per octave
uniform float u_subScaling;  // frequency multiplier per octave
uniform float u_subRotation; // degrees per octave
uniform vec2 u_subOffset;    // uv per octave
uniform float u_evolution;   // degrees
uniform float u_seed;        // "seed" INTEGER params arrive as float
// u_mode / u_mix come from common.glsl (blendParams: generator combine).

// Choice index -> the Nova port's internal type number.
int tipoOf(int t) {
    if (t == 0) return 1;   // Basic
    if (t == 1) return 3;   // Turbulent Smooth
    if (t == 2) return 4;   // Turbulent Basic
    if (t == 3) return 5;   // Turbulent Sharp
    if (t == 4) return 7;   // Dynamic
    if (t == 5) return 8;   // Dynamic Progressive
    if (t == 6) return 9;   // Dynamic Twist
    if (t == 7) return 11;  // Max
    if (t == 8) return 12;  // Smeary
    if (t == 9) return 13;  // Swirly
    if (t == 10) return 14; // Rocky
    if (t == 11) return 15; // Cloudy
    if (t == 12) return 16; // Terrain
    if (t == 13) return 17; // Subscale
    if (t == 14) return 18; // Small Bumps
    if (t == 15) return 19; // Strings
    return 20;              // Threads
}

// Value noise in 0..1 with selectable interpolation (0 block, 1 smoothstep,
// 2/3 quintic smootherstep).
float vnoiseQ(vec2 p, float seed, int interp) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    float a = hash2(i, seed);
    float b = hash2(i + vec2(1.0, 0.0), seed);
    float c = hash2(i + vec2(0.0, 1.0), seed);
    float d = hash2(i + vec2(1.0, 1.0), seed);
    if (interp == 0) return (f.x < 0.5) ? ((f.y < 0.5) ? a : c) : ((f.y < 0.5) ? b : d);
    vec2 u = f * f * (3.0 - 2.0 * f);
    if (interp >= 2) u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

// Noise in -1..1.
float anoise(vec2 p) { return vnoiseQ(p, u_seed, u_noiseType) * 2.0 - 1.0; }

// Noise value + finite-difference gradient (for the Dynamic / Threads types).
vec3 anoiseGrad(vec2 p) {
    float e = 0.35;
    float v0 = anoise(p);
    return vec3(v0, anoise(p + vec2(e, 0.0)) - v0, anoise(p + vec2(0.0, e)) - v0);
}

float suave(float f) {
    float t = clamp(f, 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

// Rocky's step: smoothstep(-0.15, 0.15).
float degrau(float n) { return suave((n + 0.15) / 0.3); }

void main() {
    vec4 p = texture(u_texture, v_uv);
    int TIPO = tipoOf(clamp(u_fractalType, 0, 16));
    float SUBINF = u_subInfluence;
    float R = u_subScaling;

    // Domain: composition pixels -> noise cells. Base cell is 200 px at
    // scale 100%; scaleWidth/scaleHeight apply per axis when separate.
    float cell = 200.0 * 100.0 / max(u_scale, 1.0);
    float cellX = cell, cellY = cell;
    if (u_scaleMode == 1) {
        cellX = 200.0 * 100.0 / max(u_scaleWidth, 1.0);
        cellY = 200.0 * 100.0 / max(u_scaleHeight, 1.0);
    }
    vec2 cellSize = vec2(cellX, cellY);
    vec2 d = toPx(v_uv) + (u_offset - 0.5) * u_resolution;
    d = rotate2(d, u_rotation);
    d += dirOf(u_evolution) * 1.7 * cellSize; // evolution shifts the domain
    d /= cellSize;
    float freq = 1.0;

    float acc = 0.0, aux = 1.0, amp2 = SUBINF, peso = 1.0, wsub = 1.0;
    float A = 0.0, B = 0.0;
    vec2 pq = d; // Smeary's tracked second point
    if (TIPO == 3 || TIPO == 4 || TIPO == 5 || TIPO == 12 || TIPO == 13) acc = 1.0;
    if (TIPO == 13) { // Swirly: pre-warp the domain with noise
        d.x += anoise(vec2(d.x + 91.0, d.y));
        d.y += anoise(vec2(d.y + 37.0, d.x));
    }
    if (TIPO == 14) peso = pow(1.0 - abs(anoise(d)), 7.0) * 0.16 + 0.95;
    if (TIPO == 15 || TIPO == 16) acc = vnoiseQ(d, u_seed, 3); // spline noise, 0..1
    if (TIPO == 17) { float b = vnoiseQ(d, u_seed, 3); wsub = b * 4.0 * b + 1.0; }
    if (TIPO == 18) { acc = anoise(d + vec2(191.0, 137.0)) * 0.5 + 0.5; amp2 = SUBINF + SUBINF; }
    if (TIPO == 19) acc = abs(anoise(d + vec2(191.0, 137.0)));
    float isub = floor(wsub), fsub = wsub - isub;

    float amp = 1.0, ampR = 1.0;
    for (int k = 1; k <= 8; k++) {
        if (k > u_complexity) break;
        // Deterministic per-octave offset (replaces the grid pass's oitava(k)).
        vec2 ok = vec2(hash2(vec2(float(k), 1.0), u_seed), hash2(vec2(float(k), 2.0), u_seed)) * 13.7;
        vec2 q = d * freq + ok;
        float pu = 0.0, pv = 0.0;
        if (TIPO == 1) {
            acc += anoise(q) * amp;
        } else if (TIPO == 3 || TIPO == 4 || TIPO == 5) {
            float n = anoise(q);
            float f = TIPO == 3 ? n * n : (TIPO == 4 ? suave(abs(n)) : 2.0 - 2.0 / (abs(n) + 1.0));
            acc *= 1.0 - f * amp;
        } else if (TIPO == 7 || TIPO == 8 || TIPO == 9) {
            vec3 g = anoiseGrad(q);
            acc += g.x * amp;
            if (TIPO == 8) { float A2 = g.y + B; B = g.z - A; A = A2; pu = A; pv = B; }
            else if (TIPO == 9) { pu = -g.z * 1.5; pv = g.y * 1.5; }
            else { pu = g.y; pv = g.z; }
        } else if (TIPO == 11) {
            acc = max(acc, abs(anoise(q)) * amp);
        } else if (TIPO == 12) {
            float a2 = anoise(vec2(pq.y, -pq.x));
            float b2 = anoise(vec2(pq.x, pq.y));
            float n = anoise(q + vec2(b2, a2));
            float f = (2.0 - 2.0 / (abs(n) + 1.0)) * amp;
            acc *= 1.0 - f;
            pq += acc * amp * SUBINF;
        } else if (TIPO == 13 || TIPO == 15 || TIPO == 16) {
            acc *= 1.0 - abs(anoise(q)) * amp;
        } else if (TIPO == 14) {
            aux += ampR;
            acc += (degrau(anoise(q)) - 0.5) * ampR;
            ampR = ampR * peso * SUBINF;
        } else if (TIPO == 17) {
            float b2 = anoise((isub + 1.0) * q);
            float a2 = anoise(isub * q);
            acc += (a2 * (1.0 - fsub) + b2 * fsub) * amp;
        } else if (TIPO == 18) {
            acc += (0.5 - abs(anoise(q))) * (1.0 - acc) * acc * amp2;
            amp2 *= SUBINF;
        } else if (TIPO == 19) {
            acc += abs(anoise(q)) * acc * amp2;
            amp2 *= SUBINF;
        } else if (TIPO == 20) {
            vec3 g = anoiseGrad(q);
            acc += max(abs(g.z), abs(g.y)) * amp2;
            amp2 *= SUBINF;
        }
        amp *= SUBINF;
        // Next octave: rotate the domain (sub-rotation), translate by the
        // dynamic offset and the sub-offset, raise the frequency.
        d = rotate2(d, u_subRotation) + vec2(pu, pv) + (u_subOffset - 0.5) * u_resolution / cellSize;
        freq *= R;
    }
    if (TIPO == 14) acc /= aux;

    float v;
    if (TIPO == 1 || TIPO == 7 || TIPO == 8 || TIPO == 9 || TIPO == 14 || TIPO == 17) v = acc * u_contrast * 0.5 + 0.5;
    else if (TIPO == 3 || TIPO == 4 || TIPO == 5 || TIPO == 13 || TIPO == 15) v = (1.0 - acc) * u_contrast;
    else if (TIPO == 12) v = 1.0 - acc * u_contrast;
    else if (TIPO == 18 || TIPO == 19) v = 1.0 - acc * u_contrast;
    else v = acc * u_contrast; // Max, Terrain, Threads
    v += u_brightness;
    if (u_invert > 0.5) v = 1.0 - v;
    if (u_overflow == 0) v = clamp(v, 0.0, 1.0);
    else if (u_overflow == 1) { float dd = v - 0.5; v = 0.5 + dd / (1.0 + abs(dd)); }
    else if (u_overflow == 2) v = fract(v);
    // overflow 3 (Allow HDR) leaves v unclamped; premul() clamps at the end.
    fragColor = combine(p, vec4(vec3(v), 1.0));
}
