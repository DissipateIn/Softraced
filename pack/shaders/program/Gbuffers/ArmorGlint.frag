out vec3 albedoData;

/* DRAWBUFFERS:6 */

uniform sampler2D tex;

in vec2 texcoord;
in vec3 glintViewPos;
in vec3 glintViewNormal;

#include "/Settings.glsl"

#if SR_MOD_GLINT_LIGHTING != 0
    #include "/softraced/sr_lighting.glsl"

    vec3 srGlintDynamicLight(vec3 pos, vec3 N) {
        vec3 total = vec3(0.0);
        int samples = max(SR_DIRECT_SAMPLES, 1);
        for (int sampleIndex = 0; sampleIndex < samples; sampleIndex++) {
            float pdf;
            int slot = srSampleReceiverLight(pos, N, 1.0, pdf);
            if (slot < 0 || pdf <= 0.0) continue;
            SrLight light = srLights[slot];
            vec3 dir; float dist;
            vec3 irradiance = srLightIrradiance(light, pos, dir, dist);
            vec3 visibility = srLightCastsShadow(slot, light)
                ? srTransmittance(pos + N * 0.02, light.posRadius.xyz)
                : vec3(1.0);
            total += irradiance * max(dot(N, dir), 0.0) * visibility / pdf;
        }
        return total * (SR_LIGHT_SCALE / float(samples));
    }
#endif

void main() {
    vec3 glint = texture(tex, texcoord).rgb;

    #if SR_MOD_GLINT_LIGHTING != 0
        if (srActive()) {
            vec3 worldPos = (gl_ModelViewMatrixInverse * vec4(glintViewPos, 1.0)).xyz;
            vec3 worldNormal = normalize(mat3(gl_ModelViewMatrixInverse) * glintViewNormal);
            vec3 localPos = worldPos - vec3(srOrigin.xyz);
            srSeed(uvec2(gl_FragCoord.xy), srHeader.z);
            vec3 dynamicLight = srGlintDynamicLight(localPos, worldNormal);
            vec3 illumination = clamp(dynamicLight * SR_MOD_GLINT_STRENGTH, vec3(0.0), vec3(3.0));
            glint *= 1.0 + illumination;
        }
    #endif

    albedoData = glint;
}
