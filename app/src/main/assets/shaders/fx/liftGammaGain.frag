#version 300 es
precision highp float;
precision highp int;
//#include fx/common.glsl
// Lift, Gamma & Gain — lift (black offset), gamma and gain, master + per RGB channel.
// Genuinely new vs aeLumetri: Lumetri has no lift and no per-channel gain.
// Effective per-channel values: lift_c = lift + liftC, gamma_c = gamma * gammaC,
// gain_c = gain * gainC. Identity at lift 0, gamma 1, gain 1 (master and channels).
// Order matches the classic corrector: out = gain * pow(max(col + lift, 0), 1 / gamma).
uniform float u_lift;
uniform float u_liftR;
uniform float u_liftG;
uniform float u_liftB;
uniform float u_gamma;
uniform float u_gammaR;
uniform float u_gammaG;
uniform float u_gammaB;
uniform float u_gain;
uniform float u_gainR;
uniform float u_gainG;
uniform float u_gainB;

void main() {
    vec4 p = texture(u_texture, v_uv);
    vec3 col = unpremul(p);
    vec3 lift = vec3(u_lift + u_liftR, u_lift + u_liftG, u_lift + u_liftB);
    vec3 gamma = vec3(u_gamma * u_gammaR, u_gamma * u_gammaG, u_gamma * u_gammaB);
    vec3 gain = vec3(u_gain * u_gainR, u_gain * u_gainG, u_gain * u_gainB);
    col = max(col + lift, 0.0);
    col = pow(col, vec3(1.0) / max(gamma, vec3(0.01)));
    col *= gain;
    fragColor = premul(col, p.a);
}
