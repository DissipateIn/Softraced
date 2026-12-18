layout(location = 0) out vec4 albedoData;
layout(location = 1) out vec3 colortex7Out;
layout(location = 2) out vec4 colortex3Out;

/* DRAWBUFFERS:673 */

#include "/lib/Head/Common.inc"

uniform sampler2D tex;
uniform float alphaTestRef;

in vec4 tint;
in vec2 texcoord;
in vec2 lightmap;
in vec3 flatNormal;

void main() {
    vec4 texel = texture(tex, texcoord);
    float alpha = texel.a * tint.a;
    if (alpha < max(alphaTestRef, 0.1)) discard;

    vec3 albedo = texel.rgb * tint.rgb;
    float textureBlueRatio = texel.b / max(max(texel.r, texel.g), 0.025);
    float tintBlueRatio = tint.b / max(max(tint.r, tint.g), 0.025);
    float blueRatio = max(textureBlueRatio, tintBlueRatio);
    float blueStrength = max(texel.b, tint.b);
    float splashMask = smoothstep(1.04, 1.22, blueRatio) * smoothstep(0.015, 0.06, blueStrength);

    float luminance = dot(albedo, vec3(0.2126, 0.7152, 0.0722));
    vec3 waterColor = vec3(luminance * 0.96, luminance * 0.985, luminance);
    albedo = mix(albedo, waterColor, splashMask * 0.95);

    #ifdef WHITE_WORLD
        albedo = vec3(1.0);
        splashMask = 0.0;
    #endif

    float outputAlpha = mix(1.0, alpha * 0.32, splashMask);
    vec3 normalData = gl_FrontFacing ? normalize(flatNormal) : -normalize(flatNormal);

    albedoData = vec4(albedo, outputAlpha);
    // Particles are transient and have no stable previous-frame surface correspondence.
    colortex7Out = vec3(lightmap, 128.1 / 255.0);
    colortex3Out = vec4(EncodeNormal(normalData), PackUnorm2x8(vec2(0.0)), PackUnorm2x8(vec2(0.0)));
}
