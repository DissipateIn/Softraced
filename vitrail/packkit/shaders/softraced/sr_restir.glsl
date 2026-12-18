// Softraced ReSTIR DI (reservoir-based direct lighting) - original implementation from the published ReSTIR papers
// (Bitterli et al. 2020). Mirrors test/RestirReference.java, which verifies the estimator is unbiased.
//
// Packkit reservoir layout (rgba32f): x = light slot (-1 = none), y = reserved, z = integer M plus age/64, w = W
// Target function p^ = luminance of the UNSHADOWED contribution; visibility is applied when shading (and zeroes W after the
// initial/temporal stage, as in the paper).
#ifndef SR_RESTIR_INCLUDED
#define SR_RESTIR_INCLUDED
#include "/softraced/sr_lighting.glsl"

#ifndef SR_RESTIR_MCAP
	#define SR_RESTIR_MCAP 12.0
#endif
#ifndef SR_RESTIR_MAX_AGE
	#define SR_RESTIR_MAX_AGE 32
#endif

struct SrReservoir { float y; float wSum; float M; float W; float age; };

SrReservoir srResEmpty() { return SrReservoir(-1.0, 0.0, 0.0, 0.0, 0.0); }

int srAdaptiveCandidateCount(int maxCandidates, float historyM, float historyAge, float maxAge) {
    int baseCount = max(maxCandidates, 1);
    if (historyM < 2.0 || maxAge <= 0.0 || historyAge >= maxAge) return baseCount;
    float maturity = clamp((historyM - 2.0) / 10.0, 0.0, 1.0);
    float freshness = clamp(1.0 - historyAge / maxAge, 0.0, 1.0);
    int reduction = int(floor(maturity * freshness * float(baseCount - 1) + 1e-6));
    return clamp(baseCount - reduction, 1, baseCount);
}
// Age shares the canonical pack's M channel; the fractional 1/64 steps preserve integer sample counts.
SrReservoir srResLoad(vec4 v) {
	float representedM = floor(v.z + 1e-4);
	float age = clamp(floor(fract(v.z) * 64.0 + 0.5), 0.0, 63.0);
	return SrReservoir(v.x, 0.0, representedM, v.w, age);
}
vec4 srResStore(SrReservoir r) {
	return vec4(r.y, 0.0, floor(r.M + 0.5) + clamp(r.age, 0.0, 63.0) / 64.0, r.W);
}

// unshadowed target at (pos, N) for light slot s
float srTarget(int s, vec3 pos, vec3 N, float handheldScale) {
	if (s < 0 || s >= SR_MAX_LIGHTS) return 0.0;
	SrLight l = srLights[s];
	if (l.colorIntensity.a <= 0.0) return 0.0;
	vec3 dir; float dist;
	vec3 e = srLightIrradiance(l, pos, dir, dist);
	float hs = l.flags.x > 0.5 ? handheldScale : 1.0;
	return (e.r + e.g + e.b) * (1.0 / 3.0) * max(dot(N, dir), 0.0) * hs;
}

// stream one sample: returns true if it became the reservoir's pick
bool srResUpdate(inout SrReservoir r, int slot, float w, float mAdd) {
	r.wSum += w; r.M += mAdd;
	if (w > 0.0 && srRand() * r.wSum < w) { r.y = float(slot); return true; }
	return false;
}

// initial candidates: first candidate uses a receiver-aware PDF; remaining candidates retain the scene-wide proposal
// Keep the per-pixel 512-slot scan opt-in until GPU captures establish its cost.
#ifndef SR_RESTIR_RECEIVER_CANDIDATE
    #define SR_RESTIR_RECEIVER_CANDIDATE 0
#endif
SrReservoir srResInitial(vec3 pos, vec3 N, int candidates, float handheldScale) {
    SrReservoir r = srResEmpty();
    int n = min(int(srHeader.y), SR_MAX_LIGHTS);
    if (n <= 0) return r;
    for (int i = 0; i < candidates; i++) {
        float proposalPdf;
        int s;
        #if SR_RESTIR_RECEIVER_CANDIDATE
            if (i == 0) {
                s = srSampleReceiverLight(pos, N, handheldScale, proposalPdf);
                // Degenerate/empty receiver proposal safely falls back to the scene-wide CDF.
                if (s < 0 || proposalPdf <= 0.0) s = srSampleLight(proposalPdf);
            } else {
                s = srSampleLight(proposalPdf);
            }
        #else
            s = srSampleLight(proposalPdf);
        #endif
        if (s < 0 || proposalPdf <= 0.0) continue;
        srResUpdate(r, s, srTarget(s, pos, N, handheldScale) / proposalPdf, 1.0);
    }
    float t = srTarget(int(r.y), pos, N, handheldScale);
    r.W = t > 0.0 ? r.wSum / (max(r.M, 1.0) * t) : 0.0;
    return r;
}

// merge reservoir `o` (built at another pixel / last frame) into `r`, re-evaluating its sample at the current pixel
bool srResMerge(inout SrReservoir r, SrReservoir o, vec3 pos, vec3 N, float handheldScale, float mCap) {
	if (o.y < 0.0 || o.M <= 0.0 || o.age > float(SR_RESTIR_MAX_AGE)) return false;
	float m = min(o.M, mCap);
	float tHat = srTarget(int(o.y), pos, N, handheldScale);
	bool selected = srResUpdate(r, int(o.y), tHat * o.W * m, m);
	if (selected) r.age = o.age;
	return selected;
}

void srResFinish(inout SrReservoir r, vec3 pos, vec3 N, float handheldScale) {
	float t = srTarget(int(r.y), pos, N, handheldScale);
	r.W = (r.y >= 0.0 && t > 0.0) ? r.wSum / (max(r.M, 1.0) * t) : 0.0;
}

// shaded radiance of the reservoir's sample (visibility traced)
vec3 srResShade(SrReservoir r, vec3 pos, vec3 N, float handheldScale, float lightScale) {
	if (r.y < 0.0 || r.W <= 0.0) return vec3(0.0);
	SrLight l = srLights[int(r.y)];
	vec3 dir; float dist;
	vec3 e = srLightIrradiance(l, pos, dir, dist);
	float hs = l.flags.x > 0.5 ? handheldScale : 1.0;
	vec3 vis = srLightCastsShadow(int(r.y), l) ? srTransmittance(pos + N * 0.02, l.posRadius.xyz + (vec3(srRand(), srRand(), srRand()) - 0.5) * min(l.posRadius.w, 1.0)) : vec3(1.0);
	return e * max(dot(N, dir), 0.0) * hs * vis * r.W * lightScale;
}

float srResVisible(SrReservoir r, vec3 pos, vec3 N) {
	if (r.y < 0.0) return 0.0;
	SrLight l = srLights[int(r.y)];
	if (!srLightCastsShadow(int(r.y), l)) return 1.0;
	vec3 v = srTransmittance(pos + N * 0.02, l.posRadius.xyz);
	return dot(v, vec3(1.0)) > 0.0 ? 1.0 : 0.0;
}
#endif
