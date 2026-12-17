
out vec3 finalData;

uniform vec3 sunPosition;
uniform float rainStrength;

#include "/lib/Head/Common.inc"
#include "/lib/Head/Uniforms.inc"

#include "/lib/Head/Noise.inc"

#define INFO 1		// [0 1]
#define Version 0	// [0 1 2 3]

//#define DEBUG_DRAWBUFFERS

//----------------------------------------------------------------------------//

#define minOf(a, b, c, d, e, f, g, h, i) min(a, min(b, min(c, min(d, min(e, min(f, min(g, min(h, i))))))))
#define maxOf(a, b, c, d, e, f, g, h, i) max(a, max(b, max(c, max(d, max(e, max(f, max(g, max(h, i))))))))

#define SampleColor(texel) texelFetch(colortex3, texel, 0).rgb

vec3 CASFilter(in ivec2 texel) {
    #ifndef CAS_ENABLED
        return SampleColor(texel);
    #endif
    vec3 nw = SampleColor(texel + ivec2(-1, -1));
    vec3 north = SampleColor(texel + ivec2(0, -1));
    vec3 ne = SampleColor(texel + ivec2(1, -1));
    vec3 west = SampleColor(texel + ivec2(-1, 0));
    vec3 center = SampleColor(texel);
    vec3 east = SampleColor(texel + ivec2(1, 0));
    vec3 sw = SampleColor(texel + ivec2(-1, 1));
    vec3 south = SampleColor(texel + ivec2(0, 1));
    vec3 se = SampleColor(texel + ivec2(1, 1));
    vec3 lowerBound = minOf(nw, north, ne, west, center, east, sw, south, se);
    vec3 upperBound = maxOf(nw, north, ne, west, center, east, sw, south, se);
    vec3 safeMaximum = max(upperBound, vec3(1e-6));
    vec3 headroom = max(min(vec3(1.0) - upperBound, lowerBound), vec3(0.0));
    vec3 adaptiveLimit = sqrt(headroom / safeMaximum);
    vec3 filterWeight = adaptiveLimit * mix(-0.125, -0.2, clamp(CAS_STRENGTH, 0.0, 1.0));
    vec3 crossSum = north + west + east + south;
    return (center + crossSum * filterWeight) / (1.0 + 4.0 * filterWeight);
}

//----------------------------------------------------------------------------//

//approximation from SMAA presentation from siggraph 2016
vec3 textureCatmullRomFast(in sampler2D tex, in vec2 position, in const float sharpness) {
	//vec2 screenSize = textureSize(sampler, 0);
	//vec2 screenPixelSize = 1.0 / screenSize;

	//vec2 position = screenSize * coord;
	vec2 centerPosition = floor(position - 0.5) + 0.5;
	vec2 f = position - centerPosition;
	vec2 f2 = f * f;
	vec2 f3 = f * f2;

	vec2 w0 = -sharpness        * f3 + 2.0 * sharpness         * f2 - sharpness * f;
	vec2 w1 = (2.0 - sharpness) * f3 - (3.0 - sharpness)       * f2 + 1.0;
	vec2 w2 = (sharpness - 2.0) * f3 + (3.0 - 2.0 * sharpness) * f2 + sharpness * f;
	vec2 w3 = sharpness         * f3 - sharpness               * f2;

	vec2 w12 = w1 + w2;

	vec2 tc0 = screenPixelSize * (centerPosition - 1.0);
	vec2 tc3 = screenPixelSize * (centerPosition + 2.0);
	vec2 tc12 = screenPixelSize * (centerPosition + w2 / w12);

	float l0 = w12.x * w0.y;
	float l1 = w0.x  * w12.y;
	float l2 = w12.x * w12.y;
	float l3 = w3.x  * w12.y;
	float l4 = w12.x * w3.y;

	vec3 color =  texture(tex, vec2(tc12.x, tc0.y )).rgb * l0
				+ texture(tex, vec2(tc0.x,  tc12.y)).rgb * l1
				+ texture(tex, vec2(tc12.x, tc12.y)).rgb * l2
				+ texture(tex, vec2(tc3.x,  tc12.y)).rgb * l3
				+ texture(tex, vec2(tc12.x, tc3.y )).rgb * l4;

	return color / (l0 + l1 + l2 + l3 + l4);
}

// Four-tap-per-axis Catmull-Rom reconstruction with a local anti-ringing clamp.
// Coordinates are mapped using the actual render scale and source texture dimensions;
// the half-texel offset keeps the reconstruction centered on source pixel centers.
float UpscaleCubicWeight(float x) {
    x = abs(x);
    if (x < 1.0) return 1.5 * x * x * x - 2.5 * x * x + 1.0;
    if (x < 2.0) return -0.5 * x * x * x + 2.5 * x * x - 4.0 * x + 2.0;
    return 0.0;
}

float UpscaleLuma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

vec3 UpscaleSpatial(in ivec2 outputTexel) {
    ivec2 sourceSize = textureSize(colortex3, 0);
    vec2 sourcePosition = (vec2(outputTexel) + 0.5) * MC_RENDER_QUALITY - 0.5;
    ivec2 base = ivec2(floor(sourcePosition));
    vec2 fraction = fract(sourcePosition);

    vec3 reconstructed = vec3(0.0);
    float weightSum = 0.0;
    for (int y = -1; y <= 2; ++y) {
        float wy = UpscaleCubicWeight(float(y) - fraction.y);
        for (int x = -1; x <= 2; ++x) {
            float weight = wy * UpscaleCubicWeight(float(x) - fraction.x);
            ivec2 samplePos = clamp(base + ivec2(x, y), ivec2(0), sourceSize - 1);
            reconstructed += texelFetch(colortex3, samplePos, 0).rgb * weight;
            weightSum += weight;
        }
    }
    reconstructed /= max(abs(weightSum), 1e-5);

    // Bound ringing against the four source texels surrounding the reconstruction point.
    ivec2 p00 = clamp(base, ivec2(0), sourceSize - 1);
    ivec2 p10 = clamp(base + ivec2(1, 0), ivec2(0), sourceSize - 1);
    ivec2 p01 = clamp(base + ivec2(0, 1), ivec2(0), sourceSize - 1);
    ivec2 p11 = clamp(base + ivec2(1, 1), ivec2(0), sourceSize - 1);
    vec3 c00 = texelFetch(colortex3, p00, 0).rgb;
    vec3 c10 = texelFetch(colortex3, p10, 0).rgb;
    vec3 c01 = texelFetch(colortex3, p01, 0).rgb;
    vec3 c11 = texelFetch(colortex3, p11, 0).rgb;
    vec3 low = min(min(c00, c10), min(c01, c11));
    vec3 high = max(max(c00, c10), max(c01, c11));
    reconstructed = clamp(reconstructed, low, high);

#if UPSCALE_SHARPNESS > 0.0
    vec3 north = texelFetch(colortex3, clamp(base + ivec2(0, -1), ivec2(0), sourceSize - 1), 0).rgb;
    vec3 south = texelFetch(colortex3, clamp(base + ivec2(0, 1), ivec2(0), sourceSize - 1), 0).rgb;
    vec3 west = texelFetch(colortex3, clamp(base + ivec2(-1, 0), ivec2(0), sourceSize - 1), 0).rgb;
    vec3 east = texelFetch(colortex3, clamp(base + ivec2(1, 0), ivec2(0), sourceSize - 1), 0).rgb;
    vec3 center = texelFetch(colortex3, p00, 0).rgb;
    vec3 detail = center - (north + south + west + east) * 0.25;
    float edgeGradient = max(abs(UpscaleLuma(east) - UpscaleLuma(west)),
                             abs(UpscaleLuma(south) - UpscaleLuma(north)));
    float sharpnessGate = 1.0 - smoothstep(0.08, 0.45, edgeGradient);
    reconstructed += detail * (clamp(UPSCALE_SHARPNESS, 0.0, 1.0) * sharpnessGate);
    reconstructed = clamp(reconstructed, low - vec3(0.015), high + vec3(0.015));
#endif
    return max(reconstructed, vec3(0.0));
}

//----// MAIN //----------------------------------------------------------------------------------//
float fovmultLF = 1.0;

float ClampLensFlare(float x) {
	return clamp(x, 0.0, 1.0);
}

float BaseLens(vec2 tc, vec2 lp, float sz, float d, float hard) {
	vec2 lc = (tc + (lp * d - 0.5)) * vec2(aspectRatio, 1.0);
	float l = clamp(1.0 - length(lc) / (sz * fovmultLF), 0.0, 1.0 / hard) * hard;
	return l * l * l * l;
}

float OverlapLens(vec2 tc, vec2 lp, float sz, float da, float db) {
	return BaseLens(tc, lp, sz, da, 2.0) * BaseLens(tc, lp, sz, db, 2.0);
}

float PointLens(vec2 tc, vec2 lp, float sz, float d) {
	return BaseLens(tc, lp, sz, d, 1.5) + BaseLens(tc, lp, sz * 4.0, d, 1.0) * 0.5;
}

float RingLensTransform(float l) {
	return pow(1.0 - pow(1.0 - pow(l, 0.25), 10.0), 5.0);
}

float RingLens(vec2 tc, vec2 lp, float sz, float da, float db) {
	float l = ClampLensFlare(RingLensTransform(BaseLens(tc, lp, sz, db, 1.0))
		- RingLensTransform(BaseLens(tc, lp, sz, da, 1.0)));
	return l * sqrt(l);
}

float AnamorphicLens(vec2 tc, vec2 lp, float sz, float d) {
	vec2 lc = abs(tc + (lp * d - 0.5)) * vec2(aspectRatio * 0.07, 2.0);
	float l = ClampLensFlare(1.0 - length(pow(lc / (sz * fovmultLF), vec2(0.85))) * 4.0);
	return l * l * l;
}

vec3 RainbowLens(vec2 tc, vec2 lp, float sz, float d, float rad) {
	vec2 lc = (tc + (lp * d - 0.5)) * vec2(aspectRatio, 1.0);
	float l = ClampLensFlare(1.0 - length(lc) / (sz * fovmultLF));
	return (smoothstep(0.0, rad, l) - smoothstep(rad, rad * 2.0, l)) * vec3(1.0, 0.0, 0.0)
		+ (smoothstep(rad * 0.5, rad * 1.5, l) - smoothstep(rad * 1.5, rad * 2.5, l)) * vec3(0.0, 1.0, 0.0)
		+ (smoothstep(rad, rad * 2.0, l) - smoothstep(rad * 2.0, rad * 3.0, l)) * vec3(0.0, 0.0, 1.0);
}

vec3 GetLensFlare(vec2 tc, vec2 lightPos, float visibility, float strength) {
	vec3 lensFlare = vec3(0.0);
	float falloffBase = length(lightPos * vec2(aspectRatio, 1.0));
	float falloffIn = pow(ClampLensFlare(falloffBase * 10.0), 2.0);
	float falloffOut = ClampLensFlare(falloffBase * 3.0 - 1.5);
	if (falloffOut < 0.999) {
		lensFlare = (
			BaseLens(tc, lightPos, 0.3, -0.45, 1.0) * vec3(2.2, 1.2, 0.1) * 0.07 +
			BaseLens(tc, lightPos, 0.3,  0.10, 1.0) * vec3(2.2, 0.4, 0.1) * 0.03 +
			BaseLens(tc, lightPos, 0.3,  0.30, 1.0) * vec3(2.2, 0.2, 0.1) * 0.04 +
			BaseLens(tc, lightPos, 0.3,  0.50, 1.0) * vec3(2.2, 0.4, 2.5) * 0.05 +
			BaseLens(tc, lightPos, 0.3,  0.70, 1.0) * vec3(1.8, 0.4, 2.5) * 0.06 +
			BaseLens(tc, lightPos, 0.3,  0.95, 1.0) * vec3(0.1, 0.2, 2.5) * 0.10 +
			BaseLens(tc, lightPos, 0.3,  1.15, 1.0) * vec3(0.08, 0.1, 2.8) * 0.12 +
			BaseLens(tc, lightPos, 0.3,  1.35, 1.0) * vec3(0.04, 0.1, 3.4) * 0.14 +
			OverlapLens(tc, lightPos, 0.18, -0.30, -0.41) * vec3(2.5, 1.2, 0.1) * 0.010 +
			OverlapLens(tc, lightPos, 0.16, -0.18, -0.29) * vec3(2.5, 0.5, 0.1) * 0.020 +
			OverlapLens(tc, lightPos, 0.15,  0.06,  0.19) * vec3(2.5, 0.2, 0.1) * 0.015 +
			OverlapLens(tc, lightPos, 0.14,  0.15,  0.28) * vec3(1.8, 0.1, 1.2) * 0.015 +
			OverlapLens(tc, lightPos, 0.16,  0.24,  0.37) * vec3(1.0, 0.1, 2.5) * 0.015 +
			PointLens(tc, lightPos, 0.03, -0.55) * vec3(2.5, 1.6, 0.0) * 0.20 +
			PointLens(tc, lightPos, 0.02, -0.40) * vec3(2.5, 1.0, 0.0) * 0.15 +
			PointLens(tc, lightPos, 0.04,  0.43) * vec3(2.5, 0.6, 0.6) * 0.20 +
			PointLens(tc, lightPos, 0.02,  0.60) * vec3(0.2, 0.6, 2.5) * 0.15 +
			PointLens(tc, lightPos, 0.03,  0.67) * vec3(0.2, 1.6, 2.5) * 0.25 +
			PointLens(tc, lightPos, 0.03,  0.73) * vec3(0.2, 1.9, 2.5) * 0.35 +
			RingLens(tc, lightPos, 0.25, 0.43, 0.45) * vec3(0.10, 0.35, 2.50) * 1.5 +
			RingLens(tc, lightPos, 0.18, 0.98, 0.99) * vec3(0.15, 1.00, 2.55) * 2.5 +
			RingLens(tc, lightPos, 0.10, 1.32, 1.33) * vec3(0.30, 1.55, 2.85) * 1.5
		) * (falloffIn - falloffOut) + (
			AnamorphicLens(tc, lightPos, 1.0, -1.0) * vec3(0.3, 0.7, 1.0) * 0.35 +
			RainbowLens(tc, lightPos, 0.425, -1.0, 0.2) * 0.035 +
			RainbowLens(tc, lightPos, 2.0, 4.0, 0.1) * 0.05
		) * (1.0 - falloffOut);
		lensFlare *= visibility * strength * strength;
	}
	return lensFlare;
}

vec3 LensFlare(vec2 tc) {
	vec4 sunClip = gbufferProjection * vec4(sunPosition, 1.0);
	if (sunClip.w <= 1e-4) return vec3(0.0);
	fovmultLF = gbufferProjection[1][1] / 1.37373871;
	vec2 lightPos = sunClip.xy / sunClip.w * 0.5;
	vec2 sunUV = lightPos + 0.5;
	float sunDepth = texture(depthtex0, clamp(sunUV, screenPixelSize, 1.0 - screenPixelSize)).r;
	float visibility = smoothstep(0.992, 0.9998, sunDepth) * smoothstep(-0.10, 0.08, worldSunVector.y);
	return GetLensFlare(tc, lightPos, visibility, LENS_FLARE_STRENGTH);
}

vec3 ApplyChromaticAberration(vec2 uv, vec3 color) {
	vec2 coord = uv - 0.5;
	float dist = length(coord);
	float fovMask = mix(dist * 2.3, 1.0, 0.5);
	float amount = CHROMATIC_ABERRATION_STRENGTH * fovMask;
	vec2 offset = coord * amount;
	color.r = texture(colortex3, uv + offset).r;
	color.g = texture(colortex3, uv).g;
	color.b = texture(colortex3, uv - offset).b;
	return color;
}

#if SELECTION_STYLE == 2 || SELECTION_STYLE == 3
vec3 SelectionRainbowColor(float hue) {
	vec3 rainbow = 0.5 + 0.5 * cos(6.2831853 * (hue + vec3(0.0, 0.3333333, 0.6666667)));
	return clamp((rainbow - 0.5) * 1.25 + 0.5, 0.0, 1.0);
}

vec4 SelectionSample(vec2 fragCoord, vec2 offset) {
	ivec2 coord = clamp(ivec2((fragCoord + offset) * MC_RENDER_QUALITY), ivec2(0), ivec2(screenSize) - 1);
	vec3 data = texelFetch(colortex7, coord, 0).xyz * 255.0 + 0.5;
	if (int(data.z) != 253) return vec4(0.0);
	#if SELECTION_STYLE == 2
		float hue = fract(frameTimeCounter * RAINBOW_SELECT_OUTLINE_SPEED);
		vec3 p = abs(fract(hue + vec3(0.0, 0.6666667, 0.3333333)) * 6.0 - 3.0);
		return vec4(clamp(p - 1.0, 0.0, 1.0), 1.0);
	#else
		float hue = (floor(data.x) * 256.0 + floor(data.y)) / 65535.0;
		return vec4(SelectionRainbowColor(hue), 1.0);
	#endif
}

vec3 SelectionRainbowGlow(vec3 scene, vec2 fragCoord) {
	vec4 core = vec4(0.0);
	float coreWeight = 0.0;

	for (int y = -2; y <= 2; ++y) {
		for (int x = -2; x <= 2; ++x) {
			vec2 offset = vec2(x, y);
			float weight = exp(-dot(offset, offset) * 0.2066);
			core += SelectionSample(fragCoord, offset) * weight;
			coreWeight += weight;
		}
	}

	vec3 coreColor = core.rgb / max(core.a, 1e-4);
	float coverage = smoothstep(0.12, 0.55, core.a / coreWeight);
	vec3 result = mix(scene, coreColor, coverage);

	#ifdef SELECTION_GLOW
		vec4 glow = core * 0.0;
		float glowWeight = 0.0;
		const int ringCount[3] = int[3](8, 12, 16);
		const float ringRadius[3] = float[3](2.6, 5.2, 8.4);

		for (int ring = 0; ring < 3; ++ring) {
			float radius = ringRadius[ring];
			float weight = exp(-radius * radius * 0.045);
			float angleStep = 6.2831853 / float(ringCount[ring]);
			for (int i = 0; i < ringCount[ring]; ++i) {
				float angle = (float(i) + 0.37 * float(ring)) * angleStep;
				glow += SelectionSample(fragCoord, vec2(cos(angle), sin(angle)) * radius) * weight;
				glowWeight += weight;
			}
		}

		glow += core * (1.0 / coreWeight) * 2.0;
		glowWeight += 2.0;

		vec3 glowColor = glow.rgb / max(glow.a, 1e-4);
		float glowAmount = 1.0 - exp(-glow.a / glowWeight * 5.5);
		glowAmount *= 0.55;
		result += glowColor * glowAmount * (1.0 - coverage);
	#endif

	return result;
}
#endif

void main() {
    ivec2 texel = ivec2(gl_FragCoord.xy);

	#ifdef DEBUG_DRAWBUFFERS
		finalData = texelFetch(colortex4, texel, 0).rgb;
		return;
	#endif

	if (abs(MC_RENDER_QUALITY - 1.0) < 1e-2) {
    	finalData = CASFilter(texel);
	} else {
#if UPSCALE_FILTER == 0
		finalData = textureCatmullRomFast(colortex3, texel * MC_RENDER_QUALITY, 0.6);
#else
		finalData = UpscaleSpatial(texel);
#endif
	}
	#ifdef CHROMATIC_ABERRATION_ENABLED
		finalData = ApplyChromaticAberration(gl_FragCoord.xy * screenPixelSize, finalData);
	#endif

	#if defined IS_OVERWORLD
		#ifdef LENS_FLARE_ENABLED
			if (rainStrength < 0.3) finalData = mix(finalData, vec3(1.0), LensFlare(gl_FragCoord.xy * screenPixelSize));
		#endif
	#endif
	#if SELECTION_STYLE == 2 || SELECTION_STYLE == 3
		finalData = SelectionRainbowGlow(finalData, gl_FragCoord.xy);
		finalData += (bayer16(gl_FragCoord.xy) - 0.5) * rcp(255.0);
		return;
	#endif
	ivec2 outlineTexel = clamp(ivec2(gl_FragCoord.xy * MC_RENDER_QUALITY), ivec2(0), ivec2(screenSize) - 1);
	if (int(texelFetch(colortex7, outlineTexel, 0).z * 255.0 + 0.5) == 253) {
		#if SELECTION_STYLE == 2
			float hue = fract(frameTimeCounter * RAINBOW_SELECT_OUTLINE_SPEED);
			vec3 p = abs(fract(hue + vec3(0.0, 0.6666667, 0.3333333)) * 6.0 - 3.0);
			finalData = clamp(p - 1.0, 0.0, 1.0);
		#elif SELECTION_STYLE == 1
			finalData = vec3(0.0);
		#else
			finalData = vec3(1.0);
		#endif
	} else {
		finalData += (bayer16(gl_FragCoord.xy) - 0.5) * rcp(255.0);
	}
}
