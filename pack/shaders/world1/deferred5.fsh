#version 450 compatibility


#define IS_END

layout(location = 0) out vec2 specularData;
layout(location = 1) out vec3 sceneData;

uniform sampler2DShadow shadowtex1;
uniform sampler2D shadowtex0;
uniform sampler2D shadowcolor0;
uniform sampler2D shadowcolor1;

in vec2 screenCoord;

//const vec3 sunIlluminance = vec3(0.2);
//const vec3 skyIlluminance = vec3(0.1);

flat in vec3 blocklightColor;

//flat in vec4 skySHR;
//flat in vec4 skySHG;
//flat in vec4 skySHB;

//in vec3 worldLightVector;
//in vec3 worldSunVector;

#include "/lib/Head/Common.inc"
#include "/lib/Head/Uniforms.inc"

#ifdef SR_IN_USE
	uniform sampler2D sr_dir_a;
	uniform sampler2D sr_dir_b;
	uniform sampler2D sr_gi_a;
	uniform sampler2D sr_gi_b;
	// result of the Softraced passes of THIS frame (parity matches deferred4_e); alpha < 0 = Softraced mod not active
	vec4 SrFetchDirect(ivec2 t) { return (frameCounter & 1) == 0 ? texelFetch(sr_dir_a, t, 0) : texelFetch(sr_dir_b, t, 0); }
	vec4 SrFetchGI(ivec2 t)     { return (frameCounter & 1) == 0 ? texelFetch(sr_gi_a, t, 0)  : texelFetch(sr_gi_b, t, 0); }
#endif
#ifdef PHOTONICS_IN_USE
	#include "/photonics/ph_samplers.glsl"
	#ifndef PHOTONICS_RESTIR_COMBINED_GI
		uniform sampler2D radiosity_indirect;
	#endif
#endif

#ifdef DARK_END
	bool darkEnd = bossBattle == 2 || bossBattle == 3;
#else
	const bool darkEnd = false;
#endif

//----// STRUCTS //-------------------------------------------------------------------------------//

#include "/lib/Head/Mask.inc"
#include "/lib/Head/Material.inc"

//----// FUNCTIONS //-----------------------------------------------------------------------------//

#include "/lib/Head/Functions.inc"

float HenyeyGreensteinPhase(in float cosTheta, in const float g) { // Henyey Greenstein
  	const float gg = sqr(g);
    float phase = 1.0 + gg - 2.0 * g * cosTheta;
    return oneMinus(gg) / (4.0 * PI * phase * (phase * 0.5 + 0.5));
}

#include "/lib/Lighting/SunLighting.glsl"

//#include "/lib/Water/WaterFog.glsl"

#ifdef GI_ENABLED
	vec4 SpatialFilter(in vec3 normal, in float dist, in float NdotV) {
		ivec2 texel = ivec2(gl_FragCoord.xy) / 2;

		float sumWeight = 0.1;
		vec4 light = texelFetch(colortex0, texel, 0) * sumWeight;

		for (uint i = 0u; i < 16u; ++i) {
			ivec2 offset = offset4x4[i];
			ivec2 sampleTexel = texel + offset * 2;
			if (clamp(sampleTexel, ivec2(1), ivec2(screenSize * 0.5) - 1) != sampleTexel) continue;

			vec4 prevData = texelFetch(colortex0, sampleTexel + ivec2(viewWidth * 0.5, 0), 0);

			float weight = exp2(-dotSelf(offset) * 0.1);
			weight *= exp2(-distance(prevData.w, dist) * 4.0 * NdotV); // Dist
			weight *= pow16(max0(dot(prevData.xyz, normal))); // Normal

			light += texelFetch(colortex0, sampleTexel, 0) * weight;
			sumWeight += weight;
		}

		light /= max(1e-6, sumWeight);
		//light.rgb = SRGBtoLinear(light.rgb);

		return light;
	}
#endif

#define coneAngleToSolidAngle(x) (TAU * oneMinus(cos(x)))

float fastAcos(float x) {
    float a = abs(x);
	float r = 1.570796 - 0.175394 * a;
	r *= sqrt(1.0 - a);

	return x < 0.0 ? PI - r : r;
}

vec3 RenderSun(in vec3 worldDir, in vec3 sunVector) {
	//const float sunRadius = 1392082.56;
	//const float sunDist = 149.6e6;

	//const float sunAngularRadius = sunRadius / sunDist * 0.5;
	const float sunAngularRadius = TAU / 360.0;

	//const vec3 sunIlluminance = vec3(1.0, 0.973, 0.961) * 126.6e3;
	const vec3 sunIlluminance = vec3(1.0, 0.973, 0.961) * 0.2;
	const vec3 sunLuminance = sunIlluminance / coneAngleToSolidAngle(sunAngularRadius);

    float cosTheta = dot(worldDir, sunVector);
    float centerToEdge = saturate(fastAcos(cosTheta) / sunAngularRadius);
    float cosSunRadius = cos(sunAngularRadius);
    if (cosTheta < cosSunRadius) return vec3(0.0);

	const vec3 alpha = vec3(0.429, 0.522, 0.614); // for AP1 primaries

    vec3 factor = pow(vec3(1.0 - centerToEdge * centerToEdge), alpha * 0.5);
    vec3 finalLuminance = sunLuminance * factor;

	float visibility = curve(saturate(worldDir.y));

    return finalLuminance * visibility;
}

vec3 RenderStars(in vec3 worldDir) {
	const float scale = 288.0;
	const float coverage = 0.02;
	const float maxLuminance = 5.0;
	const int minTemperature = 4000;
	const int maxTemperature = 8000;

	float visibility = oneMinus(exp2(-max0(worldDir.y) * 2.0));

	float cosine = worldSunVector.z;
	vec3 axis = cross(worldSunVector, vec3(0, 0, 1));
	float cosecantSquared = rcp(dotSelf(axis));
	worldDir = cosine * worldDir + cross(axis, worldDir) + (cosecantSquared - cosecantSquared * cosine) * dot(axis, worldDir) * axis;

	vec3  p = worldDir * scale;
	ivec3 i = ivec3(floor(p));
	vec3  f = p - i;
	float r = dotSelf(f - 0.5);

	vec3 i3 = fract(i * vec3(443.897, 441.423, 437.195));
	i3 += dot(i3, i3.yzx + 19.19);
	vec2 hash = fract((i3.xx + i3.yz) * i3.zy);
	hash.y = 2.0 * hash.y - 4.0 * hash.y * hash.y + 3.0 * hash.y * hash.y * hash.y;

	float cov = smoothstep(oneMinus(coverage), 1.0, hash.x);
	return visibility * maxLuminance * smoothstep(0.25, 0.0, r) * cov * cov * Blackbody(mix(minTemperature, maxTemperature, hash.y));
}

float EndStarHash(vec3 p) {
	return fract(sin(dot(p, vec3(127.1, 311.7, 74.7))) * 43758.5453123);
}

vec3 RenderEndStarLayer(vec3 worldDir, float scale, float density, float minSize, float maxSize, float brightness) {
	vec3 p = worldDir * scale;
	vec3 cell = floor(p);
	vec3 localPos = fract(p);
	vec3 random = vec3(
		EndStarHash(cell + vec3(17.1, 3.7, 11.9)),
		EndStarHash(cell + vec3(5.3, 29.1, 7.7)),
		EndStarHash(cell + vec3(13.7, 19.3, 23.5))
	);
	vec3 starPos = 0.12 + random * 0.76;
	float dist = length(localPos - starPos);
	float sizeRandom = EndStarHash(cell + vec3(31.7, 47.3, 9.1));
	float starRadius = mix(minSize, maxSize, pow(sizeRandom, 2.2));
	float edge = max(fwidth(dist) * 1.15, 0.000035);
	float star = 1.0 - smoothstep(starRadius - edge, starRadius + edge, dist);
	float core = 1.0 - smoothstep(starRadius * 0.12, starRadius * 0.38, dist);
	float coverage = step(1.0 - density, EndStarHash(cell + vec3(53.1, 37.9, 41.3)));
	float colorIndex = EndStarHash(cell + vec3(71.7, 61.3, 43.9));
	vec3 starColor = mix(vec3(0.68, 0.82, 1.0), vec3(0.78, 0.68, 1.0), smoothstep(0.18, 0.42, colorIndex));
	starColor = mix(starColor, vec3(1.0, 0.86, 0.68), smoothstep(0.48, 0.72, colorIndex));
	starColor = mix(starColor, vec3(0.78, 1.0, 0.94), smoothstep(0.82, 0.98, colorIndex));
	float sizeBrightness = mix(0.55, 1.8, pow(sizeRandom, 1.5));
	return starColor * coverage * sizeBrightness * (star * brightness + core * brightness * 0.18);
}

vec3 RenderEndStars(vec3 worldDir) {
	return RenderEndStarLayer(worldDir, 300.0, 0.012, 0.012, 0.025, 1.1);
}

vec2 EndTesseractVertex(int index, float t) {
	vec4 p = vec4(
		(index & 1) == 0 ? -1.0 : 1.0,
		(index & 2) == 0 ? -1.0 : 1.0,
		(index & 4) == 0 ? -1.0 : 1.0,
		(index & 8) == 0 ? -1.0 : 1.0
	);

	float a = t * 0.31;
	float b = t * 0.23 + 0.7;
	float c = t * 0.19 + 1.4;
	float d = t * 0.13 + 2.1;

	float x = p.x * cos(a) - p.w * sin(a);
	float w = p.x * sin(a) + p.w * cos(a);
	p.x = x;
	p.w = w;

	float y = p.y * cos(b) - p.z * sin(b);
	float z = p.y * sin(b) + p.z * cos(b);
	p.y = y;
	p.z = z;

	x = p.x * cos(c) - p.z * sin(c);
	z = p.x * sin(c) + p.z * cos(c);
	p.x = x;
	p.z = z;

	y = p.y * cos(d) - p.w * sin(d);
	w = p.y * sin(d) + p.w * cos(d);
	p.y = y;
	p.w = w;

	vec3 projected = p.xyz / (3.4 - p.w);
	return projected.xy * (5.2 / (3.2 - projected.z));
}

float EndSegmentDistance(vec2 p, vec2 a, vec2 b) {
	vec2 ab = b - a;
	float h = clamp(dot(p - a, ab) / max(dot(ab, ab), 1e-6), 0.0, 1.0);
	return length(p - (a + ab * h));
}

vec3 RenderEndSpace(vec3 worldDir) {
	float t = frameTimeCounter * 0.025;
	vec3 color = vec3(0.0);
	color += RenderEndStars(worldDir);

	vec3 centerDir = normalize(vec3(0.1, 0.25, 1.0));
	vec3 rightDir = normalize(cross(vec3(0.0, 1.0, 0.0), centerDir));
	vec3 upDir = normalize(cross(centerDir, rightDir));
	float forward = dot(worldDir, centerDir);

	if (forward > 0.05) {
		vec2 skyCoord = vec2(dot(worldDir, rightDir), dot(worldDir, upDir)) / forward;
		if (dot(skyCoord, skyCoord) < 24.0) {
			vec2 vertices[16];
			for (int i = 0; i < 16; ++i) vertices[i] = EndTesseractVertex(i, t);

			vec3 tesseract = vec3(0.0);
			for (int i = 0; i < 16; ++i) {
				for (int axis = 0; axis < 4; ++axis) {
					if ((i & (1 << axis)) == 0) {
						int j = i | (1 << axis);
						float dist = EndSegmentDistance(skyCoord, vertices[i], vertices[j]);
						float hue = fract(float(i) * 0.071 + float(axis) * 0.23 + t * 0.075);
						vec3 edgeColor = 0.5 + 0.5 * cos(6.2831853 * (hue + vec3(0.0, 0.3333, 0.6667)));
						float pulse = 0.9 + 0.1 * sin(t * 2.0 + float(i) * 0.7 + float(axis));
						float outerGlow = exp(-dist * 15.0) * 0.3;
						float middleGlow = exp(-dist * 55.0) * 1.1;
						float core = exp(-dist * 230.0) * 7.0;
						float whiteCore = exp(-dist * 520.0) * 2.2;
						tesseract += edgeColor * (outerGlow + middleGlow + core) * pulse;
						tesseract += vec3(0.78, 0.9, 1.0) * whiteCore;
					}
				}
				float vertexDistance = length(skyCoord - vertices[i]);
				float vertexGlow = exp(-vertexDistance * 24.0) * 1.1;
				float vertexCore = exp(-vertexDistance * 100.0) * 4.5;
				float vertexHue = fract(float(i) * 0.071 + t * 0.012);
				vec3 vertexColor = 0.5 + 0.5 * cos(6.2831853 * (vertexHue + vec3(0.0, 0.3333, 0.6667)));
				tesseract += vertexColor * (vertexGlow + vertexCore);
			}
			color += tesseract * smoothstep(0.05, 0.2, forward);
		}
	}

	return color;
}

//----// MAIN //----------------------------------------------------------------------------------//
void main() {
	ivec2 texel = ivec2(gl_FragCoord.xy);

	//float skyLightmapT = texelFetch(colortex2, texel, 0).g;
	//GetSkylightFalloff(skyLightmapT);

	//vec3 normal = GetNormals(texel);
	//TranslucentMask materialMaskT = CalculateMasksT(materialIDT);

	float depth = GetDepthFix(texel);
	//depth += 0.38 * step(depth, 0.56);
	//float depthT = GetDepthFix(texel);

	//if (materialMask.particle || materialMask.particleGlowing) depth = depthT;

	vec3 viewPos  = ScreenToViewSpace(vec3(screenCoord, depth));

	#if defined DISTANT_HORIZONS
		if (depth >= 1.0) {
			depth = GetDepthDH(texel);
			viewPos = ScreenToViewSpaceDH(vec3(screenCoord, depth));
		}
	#endif

	vec3 worldPos = mat3(gbufferModelViewInverse) * viewPos;
	vec3 worldDir = normalize(worldPos);
	// worldPos += gbufferModelViewInverse[3].xyz;

	vec4 gbuffer7 = texelFetch(colortex7, texel, 0);

	int materialID = int(gbuffer7.z * 255.0);

	if (depth >= 1.0 && materialID != 36) {
		#if END_STYLE == 2
			sceneData = RenderEndSpace(worldDir);
		#else
			sceneData = mix(vec3(0.396, 0.352, 0.108), vec3(0.04, 0.02, 0.05), float(darkEnd) * 0.9) * exp2(-max0(worldDir.y) * 1.5);

			if (!darkEnd) {
				vec3 sunDisc = RenderSun(worldDir, worldSunVector);
				sunDisc *= vec3(0.99, 0.93, 0.65);
				sceneData += sunDisc + RenderStars(worldDir);
			}
		#endif

		specularData = vec2(1.0, 0.0);
	} else {
		vec3 albedoRaw = texelFetch(colortex6, texel, 0).rgb;
		vec3 albedo = SRGBtoLinear(albedoRaw);

		if (materialID == 254 || materialID == 35) {
			sceneData = albedo;
			specularData = vec2(1.0, 0.0);
		} else if (materialID == 36) {
			sceneData = albedo * 1.5 + vec3(0.08);
			specularData = vec2(1.0, 0.0);
		} else {
			sceneData = vec3(0.0);
			vec4 gbuffer3 = texelFetch(colortex3, texel, 0);

		//int materialIDT = int(texelFetch(colortex1, texel, 0).b * 255.0);

		//MaterialMask materialMask = CalculateMasks(materialID);
		bool isGrass = materialID == 6 || materialID == 27 || materialID == 28 || materialID == 33;

		vec2 mcLightmap = gbuffer7.rg;
		//mcLightmap.g = cube(mcLightmap.g);

		vec3 normal = DecodeNormal(gbuffer3.xy);
		vec3 worldNormal = mat3(gbufferModelViewInverse) * normal;

		vec4 specTex = vec4(UnpackUnorm2x8(gbuffer3.z), UnpackUnorm2x8(gbuffer3.w));
		Material material = GetMaterialData(specTex);
		specTex.x = sqr(1.0 - specTex.x);
		specularData = specTex.xy;

		float rawNdotL = dot(worldNormal, worldLightVector);

		// Grass points up
		if (isGrass) worldNormal = vec3(0.0, 1.0, 0.0);

		float opaqueDepth = -viewPos.z;
		//float waterDepth = ScreenToViewSpaceDepth(depthT);
		float LdotV = dot(worldLightVector, -worldDir);

		//vec3 halfWay = normalize(worldLightVector - worldDir);
		float NdotV = saturate(dot(worldNormal, -worldDir));
		float NdotL = max0(dot(worldNormal, worldLightVector));
		float halfwayNorm = inversesqrt(2.0 * LdotV + 2.0);
		float NdotH = (NdotL + NdotV) * halfwayNorm;
		float LdotH = LdotV * halfwayNorm + halfwayNorm;

		//sunlight
		vec3 waterTint = isEyeInWater == 1 ? vec3(0.6, 0.9, 1.2) / max(3.0, opaqueDepth * 0.1 * WATER_FOG_DENSITY) : vec3(1.0);	
		vec3 sunlightMult = darkEnd ? vec3(0.04, 0.03, 0.06) : (END_STYLE == 2 ? vec3(3.0, 2.5, 2.75) : vec3(3.0, 2.7, 2.0));
		sunlightMult *= waterTint;
		vec3 diffuse = vec3(1.0);

		#ifdef TAA_ENABLED
			float dither = BlueNoiseTemporal();
		#else
			float dither = InterleavedGradientNoise(gl_FragCoord.xy);
		#endif

		//float sssDepth;
		worldPos += gbufferModelViewInverse[3].xyz;

		float distortFactor;
		vec3 normalOffset = worldNormal * (dotSelf(worldPos) * 4e-5 + 2e-2) * (2.0 - saturate(NdotL));

		vec3 shadowProjPos = WorldPosToShadowProjPosBias(worldPos + normalOffset, distortFactor);	

		float distanceFade = saturate(pow16(rcp(shadowDistance * shadowDistance) * dotSelf(worldPos)));

		vec2 blockerSearch = BlockerSearch(shadowProjPos, dither);


		#if TEXTURE_FORMAT == 0 && defined MC_SPECULAR_MAP
			float hasSSScattering = step(64.5 / 255.0, specTex.b);
			float sssAmount = oneMinus(distanceFade) * remap(64.0 / 255.0, 1.0, specTex.b * hasSSScattering) * SUBSERFACE_SCATTERING_STRENTGH;
		#else
			float sssAmount = oneMinus(distanceFade) * remap(64.0 / 255.0, 1.0, specTex.a) * SUBSERFACE_SCATTERING_STRENTGH;
		#endif
		if (sssAmount > 1e-4) {
			vec3 subsurfaceScattering = CalculateSubsurfaceScattering(albedo, sssAmount, blockerSearch.y, LdotV);
			sunlightMult *= 1.0 - sssAmount * 0.5;
			sceneData += subsurfaceScattering * sunlightMult;
		}

		vec3 shadow = vec3(0.0);
		vec3 specular = vec3(0.0);
		if (NdotL > 1e-3) {
			float penumbraScale = max(blockerSearch.x / distortFactor, 2.0 / realShadowMapRes);
			shadow = PercentageCloserFilter(shadowProjPos, dither, penumbraScale);

			if (maxOf(shadow) > 1e-6) {
				#ifdef SCREEN_SPACE_SHADOWS
					shadow *= ScreenSpaceShadow(viewPos, vec3(screenCoord, depth), dither, sssAmount);
				#endif
				diffuse *= DiffuseHammon(LdotV, NdotV, NdotL, NdotH, material.roughness, albedo);

				#ifdef PARALLAX_SHADOW
					shadow *= oneMinus(gbuffer7.a);
				#endif

				specular = SpecularBRDF(LdotH, NdotV, rawNdotL, NdotH, sqr(material.roughness), material.f0) * mix(vec3(1.0), albedo, material.isMetal);
				specular *= SPECULAR_HIGHLIGHT_BRIGHTNESS;

				// if (isEyeInWater == 0) shadow *= sign(mcLightmap.g);
				shadow *= sunlightMult;
			}
		}

		#if END_STYLE == 2
			vec3 tesseractLightDir = normalize(vec3(0.1, 0.23, 1.0));
			float tesseractFacing = max0(dot(worldNormal, tesseractLightDir));
			vec3 tesseractLightColor = vec3(1.0, 0.76, 0.87);
			float tesseractLightLuma = dot(tesseractLightColor, vec3(0.2126, 0.7152, 0.0722));
			vec3 tesseractLightChroma = tesseractLightColor - vec3(tesseractLightLuma);
			sceneData += tesseractLightChroma * (0.025 + tesseractFacing * 0.085);
		#endif

		// Basic light
		sceneData += (END_STYLE == 2 ? 0.015 : BASIC_BRIGHTNESS_END) + nightVision;
		if (darkEnd) sceneData *= vec3(0.2, 0.15, 0.3);

		// GI AO
		#ifdef GI_ENABLED
			vec4 indirectData = SpatialFilter(normal, opaqueDepth, NdotV);
			float ao = indirectData.a;
		#elif defined SSAO_ENABLED
			float ao = texelFetch(colortex0, texel / 2, 0).a;
		#else
			float ao = 1.0;
		#endif

		#if defined GI_ENABLED
			if (distanceFade > 1e-3) indirectData.rgb = indirectData.rgb * oneMinus(distanceFade) + 0.04 * oneMinus(saturate(NdotL * 1e2)) * distanceFade;
			//if (isEyeInWater == 0) indirectData.rgb *= saturate(mcLightmap.g * 5.0);
			sceneData += indirectData.rgb * GI_BRIGHTNESS * sunlightMult * 0.25;
		#else
			float bounce = CalculateFakeBouncedLight(worldNormal);
			//if (isEyeInWater == 0) bounce *= saturate(mcLightmap.g * 2.0);
			sceneData += bounce * sunlightMult;
		#endif

		sceneData *= ao;

		// Block light
		#include "/lib/Lighting/BlockLighting.glsl"

		sceneData += shadow * diffuse;
		sceneData *= albedo;

		//material.isMetal *= 0.8;
		sceneData *= oneMinus(material.isMetal * 0.8);
			sceneData += shadow * specular;
		}
	}

	sceneData = clamp16F(sceneData * 2.0);
}

/* DRAWBUFFERS:04 */
