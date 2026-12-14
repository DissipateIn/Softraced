#include "/lib/Head/Common.inc"

layout(location = 0) out vec3 albedoData;
layout(location = 1) out vec3 colortex7Out;
layout(location = 2) out vec4 colortex3Out;

/* DRAWBUFFERS:673 */

uniform sampler2D tex;
uniform float alphaTestRef;

in vec3 flatNormal;
in vec4 tint;
in vec2 texcoord;
in vec2 lightmap;

void main() {
    vec4 texel = texture(tex, texcoord);
    vec4 albedo = texel * tint;

    if (albedo.a < max(alphaTestRef, 0.1)) discard;

    #ifdef WHITE_WORLD
        albedo.rgb = vec3(1.0);
    #endif

    albedoData = albedo.rgb;
    colortex7Out = vec3(lightmap, 0.1 / 255.0);
    colortex3Out = vec4(EncodeNormal(normalize(flatNormal)), PackUnorm2x8(vec2(0.0)), PackUnorm2x8(vec2(0.0)));
}
