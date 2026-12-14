#version 450 compatibility

#define IS_OVERWORLD


layout(location = 0) out vec4 fogData;
layout(location = 1) out vec3 sceneData;


uniform sampler2D shadowtex0;
uniform sampler2D shadowtex1;
uniform sampler2D shadowcolor0;
uniform sampler2D shadowcolor1;

flat in vec3 directIlluminance;
flat in vec3 skyIlluminance;

#include "/lib/Head/Common.inc"
#include "/lib/Head/Uniforms.inc"
#include "/lib/Atmosphere/Atmosphere.glsl"

//----// STRUCTS //-------------------------------------------------------------------------------//

#include "/lib/Head/Mask.inc"

//----// FUNCTIONS //-----------------------------------------------------------------------------//

#include "/lib/Head/Functions.inc"

#include "/lib/Atmosphere/VolumetricFog.glsl"

#include "/lib/Water/WaterFog.glsl"

//----// MAIN //----------------------------------------------------------------------------------//
void main() {
	ivec2 texel = ivec2(gl_FragCoord.xy);
	vec2 screenCoord = gl_FragCoord.xy * screenPixelSize;

	vec3 gbuffer7 = texelFetch(colortex7, texel, 0).rgb;
	int materialIDT = int(gbuffer7.z * 255.0);
	TranslucentMask materialMaskT = CalculateMasksT(materialIDT);

	sceneData = texelFetch(colortex4, texel, 0).rgb;
	if ((materialMaskT.water || materialMaskT.ice) && isEyeInWater == 0) {
		float depthWater = GetDepth(texel);
		float depthSoild = GetDepthSoild(texel);
		vec3 viewPos = ScreenToViewSpace(vec3(screenCoord, depthWater));
		vec3 viewPosSoild = ScreenToViewSpace(vec3(screenCoord, depthSoild));

		#if defined DISTANT_HORIZONS
			if (depthWater >= 1.0) viewPos = ScreenToViewSpaceDH(vec3(screenCoord, GetDepthDH(texel)));
			if (depthSoild >= 1.0) viewPosSoild = ScreenToViewSpaceDH(vec3(screenCoord, GetDepthSoildDH(texel)));
		#endif
		vec3 worldDir = mat3(gbufferModelViewInverse) * normalize(viewPos);
		float LdotV = dot(worldLightVector, worldDir);
		float skyLightmap = cube(gbuffer7.g);
		float waterThickness = distance(viewPos, viewPosSoild);
		if (!(waterThickness >= 0.0)) waterThickness = 0.0;
		WaterFog(sceneData, materialMaskT, skyLightmap, LdotV, min(waterThickness, 256.0));
	}

	if (any(greaterThanEqual(screenCoord, vec2(0.5)))) return;

	texel *= 2;
	screenCoord *= 2.0;
	float depth = GetDepth(texel);

	vec3 viewPos = ScreenToViewSpaceRaw(vec3(screenCoord, depth));

	#if defined DISTANT_HORIZONS
		if (depth >= 1.0) viewPos = ScreenToViewSpaceRawDH(vec3(screenCoord, GetDepthDH(texel)));
	#endif

	#if defined VOXY
		vec2 gbufferNormal = texelFetch(colortex3, texel, 0).xy;
		bool emptyVoxyPixel = GetDepth(texel) >= 1.0 && GetDepthDH(texel) < 1.0 && all(equal(gbufferNormal, vec2(0.0)));
		if (emptyVoxyPixel) viewPos = ScreenToViewSpaceRaw(vec3(screenCoord, 0.5));
	#endif

	vec3 worldPos = mat3(gbufferModelViewInverse) * viewPos;
	vec3 worldDir = normalize(worldPos);
	// worldPos += gbufferModelViewInverse[3].xyz;

	fogData = vec4(0.0, 0.0, 0.0, 1.0);
	float dither = R1(frameCounter, texelFetch(noisetex, texel & 255, 0).a);

	#if defined VOLUMETRIC_FOG || defined VOLUMETRIC_LIGHT
		if (isEyeInWater == 0) fogData = CalculateVolumetricFog(worldPos, worldDir, dither);
	#endif

	#ifdef UW_VOLUMETRIC_LIGHT
		if (isEyeInWater == 1) fogData.rgb = UnderwaterVolumetricLight(worldPos, worldDir, dither);
	#endif
}

/* DRAWBUFFERS:14 */
