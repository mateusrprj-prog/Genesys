#version 300 es
// Puppet / mesh warp: draws a subdivided grid whose vertices are already displaced on the CPU
// (see PuppetDeform). Same varyings and uniforms as quad.vert, so the layer's masks, wipes,
// opacity and (for video) alpha packing behave exactly like the rigid quad path.
layout(location = 0) in vec2 a_pos; // layer-local pixels, deformed
layout(location = 2) in vec2 a_uv;  // texture coordinate (0..1 across the layer)

uniform mat4 u_mvp;        // layer-local pixels -> clip space
uniform mat4 u_texMatrix;  // applied to the texture coordinate (video transform, rotation)
uniform float u_flipY;     // 1 for textures stored bottom-up (framebuffers, video)
uniform float u_alphaPacked; // video with colour in the left half and alpha in the right half

out vec2 v_uv;
out vec2 v_local;
out vec2 v_uvAlpha;

void main() {
    v_local = a_pos;
    vec2 uv = vec2(a_uv.x, mix(a_uv.y, 1.0 - a_uv.y, u_flipY));
    if (u_alphaPacked > 0.5) {
        v_uv = (u_texMatrix * vec4(uv.x * 0.5, uv.y, 0.0, 1.0)).xy;
        v_uvAlpha = (u_texMatrix * vec4(uv.x * 0.5 + 0.5, uv.y, 0.0, 1.0)).xy;
    } else {
        v_uv = (u_texMatrix * vec4(uv, 0.0, 1.0)).xy;
        v_uvAlpha = v_uv;
    }
    gl_Position = u_mvp * vec4(a_pos, 0.0, 1.0);
}
