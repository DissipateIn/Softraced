#define RAY_STAINED_GLASS_TINT

#define END_FOG
#define END_FOG_DENSITY 1.0 // [0.1 0.2 0.3 0.4 0.5 0.6 0.7 0.8 0.9 1.0 1.1 1.2 1.3 1.4 1.5 1.6 1.7 1.8 1.9 2.0 2.1 2.2 2.3 2.4 2.5 2.6 2.7 2.8 2.9 3.0 3.2 3.4 3.6 3.8 4.0 4.5 5.0 6.0 7.0 8.0 9.0 10.0]
#define UW_VOLUMETRIC_LIGHT_STRENGTH 0.1
#define UW_VOLUMETRIC_LIGHT_LENGTH 50.0



#incude "/settings.glsl"

#include "/lib/Lighting/ShadowDistortion.glsl"

vec3 WorldPosToShadowPos(in vec3 worldPos) {
    vec3 shadowClipPos = transMAD(shadowModelView, worldPos);
    shadowClipPos = projMAD(shadowProjection, shadowClipPos);
    shadowClipPos.z *= 0.2;

    return shadowClipPos * 0.5 + 0.5;
}

vec2 DistortShadowSpace(in vec2 shadowClipPos) {
    shadowClipPos = shadowClipPos * 2.0 - 1.0;
    shadowClipPos.xy *= rcp(DistortionFactor(shadowClipPos.xy));

    return shadowClipPos * 0.5 + 0.5;
}

#ifdef DARK_END
    float darkEnd = float(bossBattle == 2 || bossBattle == 3);
#else
    const float darkEnd = 0.0;
#endif

vec3 fogWind = vec3(1.0, 0.3, 0.6) * worldTimeCounter * (0.006 + darkEnd * 0.02);

float EndFogAltitudeMask(in float altitude) {
    float distanceFromClearBand = abs(altitude - 63.0);
    return smoothstep(8.0, 8.0 + 12.0, distanceFromClearBand);
}

float CalculateFogDensity(in vec3 rayPosition) {
    #if END_STYLE == 2
    return 0.0;
    #elif !defined(END_FOG)
    return 0.0;
    #endif

    float radius = length(rayPosition.xz);
    float angle = atan(rayPosition.z, rayPosition.x);
    float time = worldTimeCounter * 0.0008 * 10;
    float swirlWeight = smoothstep(28.0, 80.0, radius);
    swirlWeight *= 1.0 - smoothstep(340.0, 520.0, radius);

    float twist = radius * 0.012 + sin(rayPosition.y * 0.018 - time * 1.3) * 0.35 + time;
    float radialWarp = (sin(angle * 3.0 - radius * 0.018 - time * 1.5) * 22.0 + sin(angle * 7.0 + radius * 0.032 + time) * 7.0) * swirlWeight;
    float verticalWarp = (sin(angle * 2.0 + radius * 0.021 - time * 1.1) * 18.0 + sin(angle * 5.0 - radius * 0.014 + time * 0.8) * 6.0) * swirlWeight;

    vec2 swirlPosition = vec2(cos(angle + twist), sin(angle + twist)) * (radius + radialWarp);
    vec2 warpedPosition = mix(rayPosition.xz, swirlPosition, swirlWeight);
    vec3 noisePosition = vec3(warpedPosition.x, rayPosition.y + verticalWarp, warpedPosition.y);

    noisePosition *= 0.015;
    noisePosition += fogWind;
    float noise = Get3DNoiseSmooth(noisePosition) * 0.5;
    noisePosition += fogWind;
    noise += Get3DNoiseSmooth(noisePosition * 3.6) * 0.25;
    noisePosition += fogWind;
    noise += Get3DNoiseSmooth(noisePosition * 12.0) * 0.125;
    noisePosition += fogWind;
    noise += Get3DNoiseSmooth(noisePosition * 56.0) * 0.0625;

    float falloff = 0.4047211;
    float density = saturate(falloff * noise * 40.0 - 8.0 + darkEnd) * 0.2;
    return density * EndFogAltitudeMask(rayPosition.y) * END_FOG_DENSITY;
}

const int shadowMapResolution = 2048; 
const float realShadowMapRes = shadowMapResolution * MC_SHADOW_QUALITY;

vec4 CalculateVolumetricFog(in vec3 worldPos, in vec3 worldDir, in float dither) {
#if END_STYLE == 2
    return vec4(0.0, 0.0, 0.0, 1.0);
#else
    float rayLength = min(1e3, length(worldPos));

    uint steps = uint(12.0 + rayLength * 0.1);
         steps = min(steps, 26u);

    float rSteps = 1.0 / float(steps);

    float stepLength = rayLength * rSteps,
          transmittance = 1.0,
          LdotV = dot(worldLightVector, worldDir),
          LdotV01 = LdotV * 0.5 + 0.5,
          skylightSample = 0.0;

    float airDensity = RayleighPhase(LdotV) * 0.4 * exp2(-worldDir.y * 2.0) / far;

    vec3 rayStep = worldDir * stepLength,
         rayPosition = rayStep * dither + gbufferModelViewInverse[3].xyz + cameraPosition;

    vec3 shadowStart = WorldPosToShadowPos(gbufferModelViewInverse[3].xyz),
         shadowEnd = WorldPosToShadowPos(rayStep + gbufferModelViewInverse[3].xyz);

    vec3 shadowStep = shadowEnd - shadowStart,
         shadowPosition = shadowStep * dither + shadowStart;
    vec3 sunlightSample = vec3(0.0);

    float phases1 = (HenyeyGreensteinPhase(LdotV, 0.5)         + HenyeyGreensteinPhase(LdotV, -0.3))         * 0.5,
          phases2 = (HenyeyGreensteinPhase(LdotV * 0.5, 0.5)   + HenyeyGreensteinPhase(LdotV * 0.5, -0.3))   * 0.25,
          phases3 = (HenyeyGreensteinPhase(LdotV * 0.25, 0.5)  + HenyeyGreensteinPhase(LdotV * 0.25, -0.3))  * 0.125,
          phases4 = (HenyeyGreensteinPhase(LdotV * 0.125, 0.5) + HenyeyGreensteinPhase(LdotV * 0.125, -0.3)) * 0.0625;

    uint i = 0u;
    while (++i < steps) {
        rayPosition += rayStep, shadowPosition += shadowStep;

        vec2 shadowProjPos = DistortShadowSpace(shadowPosition.xy);
        if (saturate(shadowProjPos) != shadowProjPos) continue;
        ivec2 shadowTexel = ivec2(shadowProjPos * realShadowMapRes);
    
        float fogDensity = airDensity * EndFogAltitudeMask(rayPosition.y);
        float density = CalculateFogDensity(rayPosition);
        fogDensity += density;

        if (fogDensity < 1e-5) continue;
        fogDensity *= stepLength;

        vec3 shadow = texelFetch(shadowtex1, shadowTexel, 0).xxx;
        shadow = step(shadowPosition.z, shadow);
        #ifdef RAY_STAINED_GLASS_TINT
            float translucentShadow = step(shadowPosition.z, texelFetch(shadowtex0, shadowTexel, 0).x);
            if (shadow.x != translucentShadow) {
                vec3 shadowColorSample = pow4(texelFetch(shadowcolor0, shadowTexel, 0).rgb);
                shadow = shadowColorSample * (shadow - translucentShadow) + vec3(translucentShadow);
            }
        #endif

        if (density > 1e-5) {
            float stepLength = 5.0, sunlightOD = 0.0;
            vec3 checkPos = rayPosition;
            for (uint i = 0u; i < 4u; ++i, checkPos += worldLightVector * stepLength) {
                float density = CalculateFogDensity(checkPos);
                if (density < 1e-5) continue;
                sunlightOD += density * stepLength;
                stepLength *= 1.5;
            }

            float scatteringSun = oneMinus(expf(-sunlightOD * 3.0)) * oneMinus(LdotV01) + LdotV01;
            scatteringSun *= expf(-sunlightOD * 4.0) * phases1
                        + expf(-sunlightOD * 2.0)   * phases2
                        + expf(-sunlightOD * 1.0)   * phases3
                        + expf(-sunlightOD * 0.5)   * phases4;

            shadow *= scatteringSun * 4.0;
        }

        float stepTransmittance = expf(-fogDensity);

        float powder = rcp(fogDensity * 0.3 + 0.15) * fogDensity;
        powder = powder * oneMinus(LdotV01) + LdotV01;
        float fogSample = powder * transmittance * oneMinus(stepTransmittance);
        sunlightSample += shadow * fogSample;
        skylightSample += fogSample;

        transmittance *= stepTransmittance;

        if (transmittance < 1e-3) break;
    }

    vec3 fogSunColor = mix(vec3(0.99, 0.88, 0.27), vec3(0.04, 0.02, 0.05), darkEnd * 0.96) * sunlightSample;
    vec3 fogSkyColor = mix(vec3(0.99, 0.95, 0.6), vec3(0.04, 0.03, 0.06), darkEnd * 0.96) * 0.04 * skylightSample;

    vec3 fogColor = fogSunColor * 9.0 + fogSkyColor;

    return vec4(fogColor, transmittance);
#endif
}

vec3 UnderwaterVolumetricLight(in vec3 worldPos, in vec3 worldDir, in float dither) {
    float rayLength = min(24.0, length(worldPos));

    uint steps = uint(12.0 + 0.5 * rayLength);
         steps = min(steps, 22u);

    float rSteps = 1.0 / float(steps);

    float stepLength = rayLength * rSteps;

    vec3 shadowStart = WorldPosToShadowPos(gbufferModelViewInverse[3].xyz),
         shadowEnd = WorldPosToShadowPos(worldDir * stepLength + gbufferModelViewInverse[3].xyz);

    vec3 shadowStep = shadowEnd - shadowStart,
         shadowPosition = shadowStep * dither + shadowStart;

    const vec3 coeff = waterAbsorption + 0.02;
    vec3 stepTransmittance = expf(-coeff * stepLength);
    vec3 transmittance = vec3(1.0);

    vec3 scattering = vec3(0.0);

    uint i = 0u;
    while (++i < steps) {
        shadowPosition += shadowStep;

        vec2 shadowProjPos = DistortShadowSpace(shadowPosition.xy);
        if (saturate(shadowProjPos) != shadowProjPos) continue;
        ivec2 shadowTexel = ivec2(shadowProjPos * realShadowMapRes);
    
        float translucentShadow = step(shadowPosition.z, texelFetch(shadowtex0, shadowTexel, 0).x);
        vec3 sampleShadow = vec3(1.0);

        if (translucentShadow < 1.0) {
            sampleShadow = step(shadowPosition.z, texelFetch(shadowtex1, shadowTexel, 0).xxx);

            if (sampleShadow.x != translucentShadow) {
                float waterDepth = abs(texelFetch(shadowcolor1, shadowTexel, 0).w * 512.0 - 128.0 - shadowPosition.y - eyeAltitude);
                if (waterDepth > 0.1) {
                    sampleShadow = sqr(cube(texelFetch(shadowcolor0, shadowTexel, 0).rgb));
                } else {
                    vec3 shadowColorSample = pow4(texelFetch(shadowcolor0, shadowTexel, 0).rgb);
                    sampleShadow = shadowColorSample * (sampleShadow - translucentShadow) + vec3(translucentShadow);
                }

                sampleShadow *= expf(-coeff * 0.4 * max(waterDepth, 8.0));
            }
        }

        scattering += sampleShadow * transmittance * oneMinus(stepTransmittance);

        transmittance *= stepTransmittance;
    }

    vec3 lightVector = refract(worldLightVector, vec3(0.0, -1.0, 0.0), 1.0 / WATER_REFRACT_IOR);
    float LdotV = dot(lightVector, worldDir);
    float phase = HenyeyGreensteinPhase(LdotV, 0.8) + HenyeyGreensteinPhase(LdotV, 0.6);

    vec3 fogColor = 8.0 / coeff
    ;
    fogColor *= scattering * phase * UW_VOLUMETRIC_LIGHT_STRENGTH;

    return fogColor;
}