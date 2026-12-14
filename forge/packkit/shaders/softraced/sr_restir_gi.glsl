// Softraced ReSTIR GI (own implementation of the published idea, Ouyang et al. 2021 / Bitterli et al. 2020):
// each pixel keeps ONE indirect-light sample (hit point + outgoing radiance there) in a reservoir; samples are reused from last frame
// (temporal) and from neighbours of the reprojected pixel (spatial). Simplifications: no Jacobian term (slightly biased), visibility of
// reused samples validated with one ray for temporal reuse only.
//   gres0 (rgba32f): xyz = hit point (grid-local), w = W (unbiased contribution weight)
//   gres1 (rgba32f): xyz = outgoing radiance at the hit, w = M (sample count)
#ifndef SR_RESTIR_GI_INCLUDED
#define SR_RESTIR_GI_INCLUDED
#include "/softraced/sr_lighting.glsl"

#ifndef SR_RESTIR_GI_MCAP
	#define SR_RESTIR_GI_MCAP 20.0
#endif

struct SrGiRes { vec3 hit; vec3 Lo; float W; float M; };

SrGiRes srGiResLoad(vec4 a, vec4 b) { return SrGiRes(a.xyz, b.xyz, a.w, b.w); }
float srLum(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

// contribution f(y) at (pos, N) = Lo * cos / pi
vec3 srGiContribution(SrGiRes r, vec3 pos, vec3 N) {
	vec3 d = r.hit - pos;
	float cosv = max(dot(N, normalize(d)), 0.0);
	return r.Lo * (cosv * 0.31830988618);
}
float srGiTarget(SrGiRes r, vec3 pos, vec3 N) { return srLum(srGiContribution(r, pos, N)); }

struct SrGiAcc { SrGiRes y; float wSum; float M; };

void srGiAccAdd(inout SrGiAcc a, SrGiRes cand, float w, float m) {
	a.wSum += w; a.M += m;
	if (w > 0.0 && srRand() * a.wSum < w) a.y = cand;
}
#endif
