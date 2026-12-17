#version 450 compatibility

#include "/Settings.glsl"

out vec3 albedoData;

/* DRAWBUFFERS:6 */

uniform sampler2D tex;

in vec2 texcoord;
in vec3 glintViewPos;
in vec3 glintViewNormal;

#if SR_MOD_GLINT_LIGHTING != 0
    #include "/softraced/sr_lighting.glsl"
#endif

void main() {
    vec3 glint = texture(tex, texcoord).rgb;

    #if SR_MOD_GLINT_LIGHTING != 0
        if (srActive()) {
            vec3 worldPos = (gl_ModelViewMatrixInverse * vec4(glintViewPos, 1.0)).xyz;
            vec3 worldNormal = normalize(mat3(gl_ModelViewMatrixInverse) * glintViewNormal);
            vec3 localPos = worldPos - vec3(srOrigin.xyz);
            srSeed(uvec2(gl_FragCoord.xy), srHeader.z);
            vec3 dynamicLight = srDirect(localPos, worldNormal, max(SR_DIRECT_SAMPLES, 1), SR_LIGHT_SCALE, 1.0);
            float illumination = clamp(dot(dynamicLight, vec3(0.2126, 0.7152, 0.0722)) * 4.0, 0.0, 3.0);
            glint *= 1.0 + illumination;
        }
    #endif

    albedoData = glint;
}
