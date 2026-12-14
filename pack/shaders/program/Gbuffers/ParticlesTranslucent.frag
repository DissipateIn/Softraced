layout(location = 0) out vec4 sceneColor;
layout(location = 1) out vec4 colortex7Out;

/* DRAWBUFFERS:47 */

#include "/lib/Head/Common.inc"
#include "/lib/Head/Uniforms.inc"

uniform sampler2D tex;
uniform float alphaTestRef;

in vec4 tint;
in vec2 texcoord;
in vec2 particleLightmap;

void main() {
    vec4 texel = texture(tex, texcoord);
    vec3 albedo = texel.rgb * tint.rgb;
    float textureBlueRatio = texel.b / max(max(texel.r, texel.g), 0.025);
    float tintBlueRatio = tint.b / max(max(tint.r, tint.g), 0.025);
    float blueRatio = max(textureBlueRatio, tintBlueRatio);
    float blueStrength = max(texel.b, tint.b);
    float splashMask = smoothstep(1.04, 1.22, blueRatio) * smoothstep(0.015, 0.06, blueStrength);

    float alpha = min(texel.a * tint.a * 1.65, 1.0);
    if (alpha < alphaTestRef) discard;

    float luminance = dot(albedo, vec3(0.2126, 0.7152, 0.0722));
    vec3 waterColor = vec3(luminance * 0.96, luminance * 0.985, luminance);
    albedo = mix(albedo, waterColor, splashMask * 0.95);
    alpha *= mix(1.0, 0.32, splashMask);

    sceneColor = vec4(albedo, alpha);
    colortex7Out = vec4(particleLightmap, 254.1 / 255.0, 1.0);
}
