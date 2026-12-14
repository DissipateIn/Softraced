// ----------------------------------------------------------------------------
// Photonics <-> Derivative interface
//
// This file is #included by Photonics' own injected passes, so it must be
// self-contained (it must not depend on Derivative's /lib/Head headers).
// It tells Photonics how to read Derivative's G-buffer:
//   colortex6 : raw (sRGB) albedo
//   colortex3 : xy = octahedral-encoded view-space normal
//   colortex7 : xy = lightmap, z = material ID / 255
//   colortex5 : sky capture (texel (255, 1) = sky illuminance)
// ----------------------------------------------------------------------------

#include "/Settings.glsl"

uniform sampler2D colortex3;
uniform sampler2D colortex5;
uniform sampler2D colortex6;
uniform sampler2D colortex7;
uniform sampler2D depthtex1;

uniform vec3 cameraPosition;
uniform vec3 worldLightVector;

uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferModelViewInverse;

uniform vec2 screenSize;
uniform vec2 taaOffset;

// Photonics expects the direction *towards* the sun/moon
#define sun_direction worldLightVector

vec3 indirect_light_color = vec3(0.0);

// --- local helpers (prefixed so they cannot clash with Photonics' code) -----

vec3 ph_decode_normal(vec2 encoded) {
    vec2 p = encoded * 2.0 - 1.0;
    vec3 n = vec3(p, 1.0 - abs(p.x) - abs(p.y));
    if (n.z <= 0.0) {
        vec2 orientation = mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
        n.xy = (1.0 - abs(n.yx)) * orientation;
    }
    return normalize(n);
}

vec3 ph_srgb_to_linear(vec3 c) {
    vec3 low = c / 12.92;
    vec3 high = pow(max((c + 0.055) / 1.055, vec3(0.0)), vec3(2.4));
    return mix(low, high, greaterThan(c, vec3(0.04045)));
}

// Derivative stores the hand at depth < 0.56; undo the offset like GetDepthFix
float ph_load_depth(ivec2 texel) {
    float depth = texelFetch(depthtex1, texel, 0).x;
    return depth + 0.38 * step(depth, 0.56);
}

vec3 ph_screen_to_view(vec3 screen_pos) {
    vec3 ndc = screen_pos * 2.0 - 1.0;
#ifdef TAA_ENABLED
    ndc.xy -= taaOffset;
#endif
    vec4 view = gbufferProjectionInverse * vec4(ndc, 1.0);
    return view.xyz / view.w;
}

// --- API used by Photonics --------------------------------------------------

vec3 load_world_position() {
    ivec2 texel = ivec2(gl_FragCoord.xy);
    vec2 uv = (vec2(texel) + 0.5) / screenSize;
    vec3 view_pos = ph_screen_to_view(vec3(uv, ph_load_depth(texel)));
    vec3 scene_pos = mat3(gbufferModelViewInverse) * view_pos + gbufferModelViewInverse[3].xyz;
    return scene_pos + cameraPosition;
}

void load_fragment_variables(
    out vec3 albedo,
    out vec3 world_pos,
    out vec3 world_normal,
    out vec3 world_normal_mapped
) {
    ivec2 texel = ivec2(gl_FragCoord.xy);

    albedo = ph_srgb_to_linear(texelFetch(colortex6, texel, 0).rgb);

    // Derivative only stores one (already normal-mapped) normal, in view space
    vec3 view_normal = ph_decode_normal(texelFetch(colortex3, texel, 0).xy);
    world_normal = normalize(mat3(gbufferModelViewInverse) * view_normal);
    world_normal_mapped = world_normal;

    // Sky illuminance, same texel Derivative's own deferred passes read
    indirect_light_color = texelFetch(colortex5, ivec2(skyCaptureRes.x, 1), 0).rgb;

    // Photonics expects the position nudged off the surface
    world_pos = load_world_position() - 0.01 * world_normal;
}

vec2 get_taa_jitter() {
#ifdef TAA_ENABLED
    return taaOffset;
#else
    return vec2(0.0);
#endif
}

bool is_in_world() {
    return texelFetch(depthtex1, ivec2(gl_FragCoord.xy), 0).x <= 0.99999;
}
