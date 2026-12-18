
layout(location = 0) out vec3 albedoData;
layout(location = 2) out vec4 colortex3Out;

/* DRAWBUFFERS:673 */

#include "/lib/Head/Common.inc"

#ifdef PARALLAX_SHADOW
	layout(location = 1) out vec4 colortex7Out;
#else
	layout(location = 1) out vec3 colortex7Out;
#endif

uniform sampler2D tex;
#if defined MC_NORMAL_MAP || defined PARALLAX
    uniform sampler2D normals;
#endif
#ifdef MC_SPECULAR_MAP
    uniform sampler2D specular;
#endif

uniform mat4 gbufferModelView;

uniform vec3 cameraPosition;
uniform vec3 worldLightVector;

in vec4 tint;
in vec2 texcoord;
in vec3 minecraftPos;
in vec3 viewPos;

in vec2 lightmap;

flat in mat3 tbnMatrix;

flat in uint materialIDs;
flat in uint temporalReactive;
#if defined IS_OVERWORLD
in float snowCompression;
in float snowCoverage;
#endif

uniform int frameCounter;

#if defined PARALLAX || ANISOTROPIC_FILTER > 0
	in vec2 tileCoord;
	flat in vec2 tileOffset;
	flat in vec2 tileScale;

	vec2 OffsetCoord(in vec2 coord) { return tileOffset + tileScale * fract(coord); }
#endif

float InterleavedGradientNoiseTemporal(in vec2 coord) {
    return fract(52.9829189 * fract(0.06711056 * coord.x + 0.00583715 * coord.y + 0.00623715 * (frameCounter & 63)));
}

#ifdef PARALLAX
	#include "/lib/Surface/Parallax.glsl"
#endif

#if ANISOTROPIC_FILTER > 0
    vec3 AnisotropicFilter(in vec2 baseCoord, in mat2 texGrad) {
        vec2 gradientX = texGrad[0] / max(tileScale, vec2(1e-6));
        vec2 gradientY = texGrad[1] / max(tileScale, vec2(1e-6));
        float footprintX = length(gradientX);
        float footprintY = length(gradientY);
        vec2 majorGradient = footprintX >= footprintY ? gradientX : gradientY;
        float majorFootprint = max(footprintX, footprintY);
        float minorFootprint = max(min(footprintX, footprintY), 1e-8);
        vec2 textureExtent = vec2(textureSize(tex, 0));
        float footprintXTexels = length(gradientX * tileScale * textureExtent);
        float footprintYTexels = length(gradientY * tileScale * textureExtent);
        float sampleLevel = log2(max(min(footprintXTexels, footprintYTexels), 1.0));
        vec2 sampleDirection = majorFootprint > 1e-8 ? normalize(majorGradient) : vec2(0.0);
        float sampleSpan = max(majorFootprint - minorFootprint, 0.0);
        vec3 colorSum = vec3(0.0);
        float validSamples = 0.0;
        for (int tap = 0; tap < ANISOTROPIC_FILTER; ++tap) {
            float position = (float(tap) + 0.5) / float(ANISOTROPIC_FILTER) - 0.5;
            vec2 sampleCoord = OffsetCoord(baseCoord + sampleDirection * (position * sampleSpan));
            vec4 sampleValue = textureLod(tex, sampleCoord, sampleLevel);
            if (sampleValue.a > 1e-3) {
                colorSum += sampleValue.rgb;
                validSamples += 1.0;
            }
        }
        return colorSum / max(validSamples, 1.0);
    }
#endif

//#include "/lib/Surface/ManualTBN.glsl"

#if defined IS_OVERWORLD
	uniform sampler2D noisetex;
	uniform sampler2D colortex7;

	uniform mat4 gbufferModelViewInverse;
	uniform float frameTimeCounter;
	uniform float wetnessCustom;

	#include "/lib/Surface/RainEffect.glsl"
	#include "/lib/Snow/SnowSurface.glsl"

    float SnowNoise3D(in vec3 position) {
        vec3 cell = floor(position);
        vec3 blend = fract(position);
        blend = blend * blend * blend * (blend * (blend * 6.0 - 15.0) + 10.0);
        vec2 baseUV = cell.xy + blend.xy;
        vec2 lowerUV = baseUV + cell.z * 97.0;
        vec2 upperUV = baseUV + (cell.z + 1.0) * 97.0;
        float lowerNoise = textureLod(noisetex, (lowerUV + 0.5) * (1.0 / 256.0), 0.0).r;
        float upperNoise = textureLod(noisetex, (upperUV + 0.5) * (1.0 / 256.0), 0.0).r;
        return mix(lowerNoise, upperNoise, blend.z);
    }

    float SnowSurfaceNoise(in vec3 position, in float broadFade, in float mediumFade, in float fineFade) {
        float broad = SnowNoise3D(position * 6.0 + vec3(0.0, 3.1, 1.7));
        float medium = SnowNoise3D(position * 18.0 + vec3(7.3, 2.6, 11.4));
        float fine = SnowNoise3D(position * 54.0 + vec3(4.8, 13.2, 6.1));
        return (broad - 0.5) * 0.65 * broadFade + (medium - 0.5) * 0.25 * mediumFade + (fine - 0.5) * 0.10 * fineFade;
    }
#endif

void main() {
	//vec2 parallaxCoord = texcoord;
    //mat3 tbnMatrix = manualTBN(viewPos.xyz, texcoord);
	vec3 normalData;
	vec4 albedo = tint;

	float dither = InterleavedGradientNoiseTemporal(gl_FragCoord.xy);

	vec2 texGradX = dFdx(texcoord);
	vec2 texGradY = dFdy(texcoord);
	mat2 texGrad = mat2(texGradX, texGradY);
	#ifdef PARALLAX
		#define ReadTexture(tex) textureGrad(tex, parallaxCoord, texGradX, texGradY)

		vec2 parallaxCoord = texcoord;

		#ifdef SMOOTH_PARALLAX
			float sampleHeight = BilinearHeightSample(texcoord);
		#else
			float sampleHeight = ReadTexture(normals).a;
		#endif

		vec3 offsetCoord;
		if (sampleHeight < 0.999) {
			vec3 tangentViewVector = normalize(viewPos.xyz) * tbnMatrix;

			offsetCoord = CalculateParallax(tangentViewVector, texGrad, dither);
			parallaxCoord = OffsetCoord(offsetCoord.xy);
		}

		#ifdef MC_NORMAL_MAP
			normalData = ReadTexture(normals).rgb;
			DecodeNormalTex(normalData);
		#else
			normalData = vec3(0.0, 0.0, 1.0);
		#endif

		if (sampleHeight < 0.999) {
			#ifdef PARALLAX_SHADOW
				if (offsetCoord.z < 0.9999) {
					vec3 viewLightVector = mat3(gbufferModelView) * worldLightVector;
					if (dot(tbnMatrix[2], viewLightVector) > 1e-3) {
						colortex7Out.w = CalculateParallaxShadow(viewLightVector * tbnMatrix, offsetCoord, texGrad, dither);
					}
					#ifdef PARALLAX_BASED_NORMAL
						// else {
							vec2 shift = 1e-2 * tileScale;
							float rD = textureGrad(normals, OffsetCoord(offsetCoord.xy + vec2(shift.x, 0.0)), texGradX, texGradY).a;
							float lD = textureGrad(normals, OffsetCoord(offsetCoord.xy - vec2(shift.x, 0.0)), texGradX, texGradY).a;
							float uD = textureGrad(normals, OffsetCoord(offsetCoord.xy + vec2(0.0, shift.y)), texGradX, texGradY).a;
							float dD = textureGrad(normals, OffsetCoord(offsetCoord.xy - vec2(0.0, shift.y)), texGradX, texGradY).a;
							normalData = vec3((lD - rD), (dD - uD), step(abs(lD - rD) + abs(dD - uD), 1e-3));
						// }
					#endif
				}
			#endif
		}

		#if ANISOTROPIC_FILTER > 0
			if (materialIDs != 15u) {
				albedo.rgb *= AnisotropicFilter((parallaxCoord - tileOffset) / tileScale // Don't use tileCoord or offsetCoord.xy
				, texGrad);
				albedo.a *= ReadTexture(tex).a;
			} else
		#endif
	#else
		#define ReadTexture(tex) texture(tex, texcoord)

		#ifdef MC_NORMAL_MAP
			normalData = ReadTexture(normals).rgb;
        	DecodeNormalTex(normalData);
		#else
			normalData = vec3(0.0, 0.0, 1.0);
		#endif

		#if ANISOTROPIC_FILTER > 0
			if (materialIDs != 15u) {
				albedo.rgb *= AnisotropicFilter(tileCoord, texGrad);
				albedo.a *= ReadTexture(tex).a;
			} else
		#endif
	#endif
	{ albedo *= ReadTexture(tex); }

	if (albedo.a < 0.1) { discard; return; }

	#ifdef WHITE_WORLD
		albedo.rgb = vec3(1.0);
	#endif

	#ifdef MC_SPECULAR_MAP
		vec4 specularData = ReadTexture(specular);
	#else
		vec4 specularData = vec4(0.0);
	#endif

	#if defined IS_OVERWORLD
		if (wetnessCustom > 1e-2) {
    		float noise = GetRainWetness(minecraftPos.xz - minecraftPos.y);
			noise *= remap(0.5, 0.9, (mat3(gbufferModelViewInverse) * tbnMatrix[2]).y);
			noise *= saturate(lightmap.y * 10.0 - 9.0);
			//noise *= wetnessCustom;
    		float wetFact = smoothstep(0.54, 0.62, noise);

			#ifdef RAIN_SPLASH_EFFECT
				normalData = mix(normalData.xyz, vec3(GetRainNormal(minecraftPos), 1.0), wetFact * 0.5);
			#else
				normalData = mix(normalData.xyz, vec3(0.0, 0.0, 1.0), wetFact);
			#endif

    		wetFact = sqr(remap(0.35, 0.57, noise));

			#ifdef FORCE_WET_EFFECT
				specularData.r = mix(specularData.r, 1.0, wetFact);
				specularData.g = max(specularData.g, 0.04 * wetFact);
				specularData.rg += (dither - 0.5) * rcp(255.0);
			#endif

			vec3 wetAlbedo = ColorSaturation(albedo.rgb, 0.75) * 0.85;
			#ifdef POROSITY
				float porosity = specularData.b > 64.5 / 255.0 ? 0.0 : remap(specularData.b, 0.0, 64.0 / 255.0) * 0.7;
				wetAlbedo *= oneMinus(porosity) / oneMinus(porosity * wetAlbedo);
			#endif
			albedo.rgb = mix(albedo.rgb, wetAlbedo, sqr(remap(0.3, 0.56, noise)));
		}
	#endif

	#if TEXTURE_FORMAT == 0 && defined MC_SPECULAR_MAP
		#if SUBSERFACE_SCATTERING_MODE == 1
			if (materialIDs == 6u) specularData.b = max(0.45, specularData.b);
			if (materialIDs == 7u || materialIDs == 10u || materialIDs == 11u || materialIDs == 12u || materialIDs == 13u) specularData.b = max(0.7, specularData.b);
		#elif SUBSERFACE_SCATTERING_MODE == 0
			if (materialIDs == 6u) specularData.b = 0.45;
			if (materialIDs == 7u || materialIDs == 10u || materialIDs == 11u || materialIDs == 12u || materialIDs == 13u) specularData.b = 0.7;
		#endif
	#elif SUBSERFACE_SCATTERING_MODE < 2
		specularData.a = 0.0;
		if (materialIDs == 6u) specularData.a = 0.45;
		if (materialIDs == 7u || materialIDs == 10u || materialIDs == 11u || materialIDs == 12u || materialIDs == 13u) specularData.a = 0.7;
	#endif

	normalData = normalize(tbnMatrix * normalData);
	if (any(isnan(normalData)) || any(isinf(normalData))) normalData = tbnMatrix[2];

#if defined SNOW_PHYSICS && defined IS_OVERWORLD
	if (snowCoverage > 0.001) {
		vec3 geometricNormal = normalize(cross(dFdx(viewPos), dFdy(viewPos)));
		if (dot(geometricNormal, tbnMatrix[2]) < 0.0) geometricNormal = -geometricNormal;
		normalData = normalize(mix(normalData, geometricNormal, snowCoverage * 0.94));
        #ifdef SNOW_SURFACE_NOISE
            vec3 noisePosition = minecraftPos;
            const float noiseEpsilon = 0.0125;
            vec3 noiseFootprint = fwidth(noisePosition);
            float maxNoiseFootprint = max(noiseFootprint.x, max(noiseFootprint.y, noiseFootprint.z));
            float broadFade = 1.0 - smoothstep(0.3, 0.7, maxNoiseFootprint * 6.0);
            float mediumFade = 1.0 - smoothstep(0.3, 0.7, maxNoiseFootprint * 18.0);
            float fineFade = 1.0 - smoothstep(0.3, 0.7, maxNoiseFootprint * 54.0);
            float noiseCenter = SnowSurfaceNoise(noisePosition, broadFade, mediumFade, fineFade);
            vec3 noiseGradient = vec3(
                SnowSurfaceNoise(noisePosition + vec3(noiseEpsilon, 0.0, 0.0), broadFade, mediumFade, fineFade) - SnowSurfaceNoise(noisePosition - vec3(noiseEpsilon, 0.0, 0.0), broadFade, mediumFade, fineFade),
                SnowSurfaceNoise(noisePosition + vec3(0.0, noiseEpsilon, 0.0), broadFade, mediumFade, fineFade) - SnowSurfaceNoise(noisePosition - vec3(0.0, noiseEpsilon, 0.0), broadFade, mediumFade, fineFade),
                SnowSurfaceNoise(noisePosition + vec3(0.0, 0.0, noiseEpsilon), broadFade, mediumFade, fineFade) - SnowSurfaceNoise(noisePosition - vec3(0.0, 0.0, noiseEpsilon), broadFade, mediumFade, fineFade)
            ) / (2.0 * noiseEpsilon);
            vec3 noiseGradientView = mat3(gbufferModelView) * noiseGradient;
            noiseGradientView -= geometricNormal * dot(noiseGradientView, geometricNormal);
            vec3 snowNoiseNormal = normalize(geometricNormal - noiseGradientView * (0.035 * SNOW_SURFACE_NOISE_INTENSITY));
            normalData = normalize(mix(normalData, snowNoiseNormal, snowCoverage));
            albedo.rgb *= 1.0 + noiseCenter * 0.025 * SNOW_SURFACE_NOISE_INTENSITY * snowCoverage;
        #endif
        #if TEXTURE_FORMAT == 0
            specularData.r = mix(specularData.r, 0.0, saturate(snowCoverage * 0.9));
        #else
            specularData.r = mix(specularData.r, 1.0, saturate(snowCoverage * 0.9));
        #endif
        specularData.g = mix(specularData.g, 0.0, saturate(snowCoverage * 0.9));
		vec3 snowTint = vec3(0.84, 0.89, 0.96);
		albedo.rgb = mix(albedo.rgb, snowTint, snowCoverage * 0.92);
		albedo.rgb *= 1.0 - snowCompression * 0.20 * snowCoverage;
	}
#endif

	albedoData = albedo.rgb;

	colortex7Out.xy = lightmap + (dither - 0.5) * rcp(255.0);
	// Reserve bit 7 of the material code for surfaces without valid previous-frame geometry.
	colortex7Out.z = (float(materialIDs + (temporalReactive != 0u ? 128u : 0u)) + 0.1) * rcp(255.0);

	colortex3Out.xy = EncodeNormal(normalData);
	colortex3Out.z = PackUnorm2x8(specularData.rg);
	colortex3Out.w = PackUnorm2x8(specularData.ba);
}
