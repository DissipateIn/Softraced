// Softraced ReSTIR GI (own implementation of the published idea, Ouyang et al. 2021 / Bitterli et al. 2020):
// Each pixel keeps one indirect-light sample (world-space hit point + outgoing radiance) in a reservoir; samples are reused from last
// frame (temporal) and neighbouring pixels (spatial). Reuse applies a bounded area-to-solid-angle Jacobian (the clamp is an approximation);
// visibility is checked for temporal candidates. Hit normals and M are packed into gres1.w.
//   gres0 (rgba32f): xyz = hit point (world-space), w = W
//   gres1 (rgba32f): xyz = outgoing radiance at the hit, w = packed M and hit normal
#ifndef SR_RESTIR_GI_INCLUDED
#define SR_RESTIR_GI_INCLUDED
#include "/softraced/sr_lighting.glsl"

#ifndef SR_RESTIR_GI_MCAP
	#define SR_RESTIR_GI_MCAP 20.0
#endif

struct SrGiRes { vec3 hit; vec3 Lo; float W; float M; vec3 hitNormal; };

vec2 srGiEncodeNormal(vec3 n) {
	n /= abs(n.x) + abs(n.y) + abs(n.z);
	vec2 oct = n.xy;
	if (n.z < 0.0) oct = (1.0 - abs(oct.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(oct, vec2(0.0)));
	return oct * 0.5 + 0.5;
}

vec3 srGiDecodeNormal(vec2 encoded) {
	vec2 oct = encoded * 2.0 - 1.0;
	vec3 n = vec3(oct, 1.0 - abs(oct.x) - abs(oct.y));
	if (n.z < 0.0) n.xy = (1.0 - abs(n.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
	return normalize(n);
}

bool srGiHistorySurfaceMatches(float historyDepth, float expectedDepth, vec3 historyNormal, vec3 currentNormal) {
	return historyDepth > 0.0
		&& abs(historyDepth - expectedDepth) <= max(0.1, 0.02 * expectedDepth)
		&& dot(historyNormal, currentNormal) >= 0.85;
}

uint srGiPackMeta(float M, vec3 hitNormal) {
	uint m = uint(clamp(round(M), 0.0, 31.0));
	uint sky = dot(hitNormal, hitNormal) < 0.5 ? 1u : 0u;
	vec2 oct = vec2(0.0);
	if (sky == 0u) {
		vec3 n = normalize(hitNormal);
		n /= abs(n.x) + abs(n.y) + abs(n.z);
		oct = n.xy;
		if (n.z < 0.0) oct = (1.0 - abs(oct.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(oct, vec2(0.0)));
	}
	uvec2 q = uvec2(round(clamp(oct * 0.5 + 0.5, 0.0, 1.0) * 511.0));
	return (sky << 23u) | (m << 18u) | (q.x << 9u) | q.y;
}

SrGiRes srGiResLoad(vec4 a, vec4 b) {
	uint meta = uint(round(b.w));
	uint qx = (meta >> 9u) & 511u, qy = meta & 511u;
	vec3 n = vec3(0.0);
	if ((meta & (1u << 23u)) == 0u) {
		vec2 oct = vec2(qx, qy) / 511.0 * 2.0 - 1.0;
		n = vec3(oct, 1.0 - abs(oct.x) - abs(oct.y));
		if (n.z < 0.0) n.xy = (1.0 - abs(n.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
		n = normalize(n);
	}
	return SrGiRes(a.xyz, b.xyz, a.w, float((meta >> 18u) & 31u), n);
}
float srLum(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

// contribution f(y) at (pos, N) = Lo * cos / pi
vec3 srGiContribution(SrGiRes r, vec3 pos, vec3 N) {
	vec3 d = r.hit - vec3(srOrigin.xyz) - pos;
	float d2 = dot(d, d);
	if (d2 < 1e-8) return vec3(0.0);
	float cosv = max(dot(N, d * inversesqrt(d2)), 0.0);
	return r.Lo * (cosv * 0.31830988618);
}
float srGiTarget(SrGiRes r, vec3 pos, vec3 N) { return srLum(srGiContribution(r, pos, N)); }

float srGiJacobian(SrGiRes r, vec3 sourceWorld, vec3 targetWorld) {
	if (dot(r.hitNormal, r.hitNormal) < 0.5) return 1.0;
	vec3 oldV = sourceWorld - r.hit, newV = targetWorld - r.hit;
	float oldD2 = dot(oldV, oldV), newD2 = dot(newV, newV);
	if (oldD2 < 1e-6 || newD2 < 1e-6) return 0.0;
	float oldCos = dot(r.hitNormal, oldV * inversesqrt(oldD2));
	float newCos = dot(r.hitNormal, newV * inversesqrt(newD2));
	if (oldCos <= 1e-4 || newCos <= 1e-4) return 0.0;
	float J = (newCos / newD2) / (oldCos / oldD2);
	return clamp(J, 0.1, 10.0);
}

struct SrGiAcc { SrGiRes y; float wSum; float M; };

void srGiAccAdd(inout SrGiAcc a, SrGiRes cand, float w, float m) {
	a.wSum += w; a.M += m;
	if (w > 0.0 && srRand() * a.wSum < w) a.y = cand;
}
#endif
