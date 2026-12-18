// Softraced lighting: importance-sampled direct block light (SIMPLE mode) + 1-bounce path-traced diffuse GI.
// Pack-agnostic: the pack's glue shader supplies sun/sky radiance and handles temporal/spatial filtering.
// (SIMPLE mode = plain importance sampling over all light slots; ReSTIR mode lives in sr_restir.glsl.)
#ifndef SR_LIGHTING_INCLUDED
#define SR_LIGHTING_INCLUDED
#include "/softraced/sr_trace.glsl"

#ifndef SR_LIGHT_UNIT
	#define SR_LIGHT_UNIT 0.01
#endif

// ---- random numbers (PCG hash) ----
uint srRngState;
void srSeed(uvec2 px, uint frame) {
	srRngState = px.x * 1973u + px.y * 9277u + frame * 26699u + 1u;
}
float srRand() {
	srRngState = srRngState * 747796405u + 2891336453u;
	uint w = ((srRngState >> ((srRngState >> 28u) + 4u)) ^ srRngState) * 277803737u;
	return float((w >> 22u) ^ w) * (1.0 / 4294967296.0);
}

vec3 srCosineHemisphere(vec3 N) {
	float u1 = srRand(), u2 = srRand();
	float r = sqrt(u1), phi = 6.28318530718 * u2;
	vec3 up = abs(N.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
	vec3 T = normalize(cross(up, N));
	vec3 B = cross(N, T);
	return normalize(T * (r * cos(phi)) + B * (r * sin(phi)) + N * sqrt(max(1.0 - u1, 0.0)));
}

// ---- lights ----
float srLightRange(float intensity) { return clamp(sqrt(intensity), 4.0, 48.0); }

#ifndef SR_MOD_MAIN_HAND_SHADOW
    #define SR_MOD_MAIN_HAND_SHADOW 1
#endif
#ifndef SR_MOD_OFF_HAND_SHADOW
    #define SR_MOD_OFF_HAND_SHADOW 1
#endif

// Handheld lights occupy stable scene slots 0 (main hand) and 1 (offhand).
// Keep the legacy per-light traced flag, then apply each hand's independent option.
bool srLightCastsShadow(int slot, SrLight l) {
    // Handheld records are intentionally marked untraced by the CPU; their explicit
    // per-hand options override that legacy flag. World lights still use flags.y.
    if (l.flags.x > 0.5) {
        if (slot == 0) return SR_MOD_MAIN_HAND_SHADOW != 0;
        if (slot == 1) return SR_MOD_OFF_HAND_SHADOW != 0;
    }
    return l.flags.y > 0.5;
}

// Unshadowed radiance reaching `pos` from light `l` (without the N.L term). 0 outside the light's range.
vec3 srLightIrradiance(SrLight l, vec3 pos, out vec3 dir, out float dist) {
	vec3 d = l.posRadius.xyz - pos;
	float d2 = dot(d, d);
	dist = sqrt(d2);
	dir = d / max(dist, 1e-4);
	float R = srLightRange(l.colorIntensity.a);
	float x = d2 / (R * R);
	float window = clamp(1.0 - x * x, 0.0, 1.0);
	float r = max(l.posRadius.w, 0.3);
	return l.colorIntensity.rgb * (l.colorIntensity.a * SR_LIGHT_UNIT * window * window / (d2 + r * r));
}


 // Sample the compact scene-wide proposal stored in each light's flags.zw.
 // Fixed-depth binary search avoids a linear scan over up to 512 lights.
int srSampleLight(out float pdf) {
    int n = min(int(srHeader.y), SR_MAX_LIGHTS);
    if (n <= 0) { pdf = 0.0; return -1; }
    // Older uploaders leave flags.zw at zero; retain the unbiased uniform sampler for that layout.
    if (srLights[n - 1].flags.z < 0.999999 || srLights[n - 1].flags.w <= 0.0) {
        int legacySlot = min(int(srRand() * float(n)), n - 1);
        pdf = 1.0 / float(n);
        return legacySlot;
    }
    float u = min(srRand(), 0.99999994);
    int lo = 0, hi = n;
    for (int step = 0; step < 10; step++) {
        if (lo >= hi) break;
        int mid = (lo + hi) >> 1;
        if (srLights[mid].flags.z <= u) lo = mid + 1;
        else hi = mid;
    }
    if (lo >= n) { pdf = 0.0; return -1; }
    pdf = srLights[lo].flags.w;
    return pdf > 0.0 ? lo : -1;
}


// Receiver-aware proposal: one streaming pass computes the proxy sum and samples
// the normalized proxy distribution via weighted reservoir sampling. A separate
// Bernoulli mixture preserves the exact 10% uniform floor without a per-pixel CDF.
float srReceiverLightProxy(int slot, vec3 pos, vec3 N, float handheldScale) {
    SrLight l = srLights[slot];
    if (l.colorIntensity.a <= 0.0) return 0.0;
    vec3 dir; float dist;
    vec3 e = srLightIrradiance(l, pos, dir, dist);
    float hs = l.flags.x > 0.5 ? handheldScale : 1.0;
    vec3 contribution = e * max(dot(N, dir), 0.0) * hs;
    float target = dot(contribution, vec3(0.2126, 0.7152, 0.0722));
    if (isnan(target) || isinf(target) || !(target > 0.0)) target = 0.0;
    target = min(target, 1.0e20);
    // Deliberately compressed proxy, matching ReceiverProposalReference.
    return sqrt(target) + 0.0001;
}

int srSampleReceiverLight(vec3 pos, vec3 N, float handheldScale, out float pdf) {
    const float uniformFloor = 0.10;
    int n = min(int(srHeader.y), SR_MAX_LIGHTS);
    int activeCount = 0;
    int uniformPick = -1;
    int proxyPick = -1;
    float uniformPickProxy = 0.0;
    float selectedProxy = 0.0;
    float proxySum = 0.0;

    for (int i = 0; i < n; i++) {
        if (srLights[i].colorIntensity.a <= 0.0) continue;
        activeCount++;
        float proxy = srReceiverLightProxy(i, pos, N, handheldScale);
        proxySum += proxy;

        // Reservoir sampling gives a uniform pick over active slots, including gaps.
        if (srRand() * float(activeCount) < 1.0) {
            uniformPick = i;
            uniformPickProxy = proxy;
        }
        // Weighted reservoir sampling selects proxy_i / sum(proxy) in one pass.
        if (srRand() * proxySum < proxy) {
            proxyPick = i;
            selectedProxy = proxy;
        }
    }

    if (activeCount <= 0 || !(proxySum > 0.0)) {
        pdf = 0.0;
        return -1;
    }

    int selected;
    float selectedWeight;
    if (srRand() < uniformFloor) {
        selected = uniformPick;
        selectedWeight = uniformPickProxy;
    } else {
        selected = proxyPick;
        selectedWeight = selectedProxy;
    }
    if (selected < 0) {
        pdf = 0.0;
        return -1;
    }
    pdf = uniformFloor / float(activeCount)
        + (1.0 - uniformFloor) * selectedWeight / proxySum;
    return pdf > 0.0 ? selected : -1;
}

// Direct light at a surface: pick `samples` lights proportional to their unshadowed contribution, trace shadow rays.
// handheldScale scales lights flagged handheld (0 disables them).
#ifndef SR_SIMPLE_MAX
	#define SR_SIMPLE_MAX 128
#endif
vec3 srDirect(vec3 pos, vec3 N, int samples, float lightScale, float handheldScale) {
	int n = min(int(srHeader.y), SR_SIMPLE_MAX);        // SIMPLE mode loops over every slot, so it is capped; use ReSTIR for hundreds of lights
	float total = 0.0;
	for (int i = 0; i < n; i++) {
		vec3 dir; float dist;
		SrLight l = srLights[i];
		float hs = l.flags.x > 0.5 ? handheldScale : 1.0;
		vec3 e = srLightIrradiance(l, pos, dir, dist);
		total += (e.r + e.g + e.b) * max(dot(N, dir), 0.0) * hs;
	}
	if (total <= 1e-9) return vec3(0.0);

	vec3 result = vec3(0.0);
	for (int s = 0; s < samples; s++) {
		float target = srRand() * total, acc = 0.0;
		int pick = -1; float pickW = 0.0;
		for (int i = 0; i < n; i++) {
			vec3 dir; float dist;
			SrLight l = srLights[i];
			float hs = l.flags.x > 0.5 ? handheldScale : 1.0;
			vec3 e = srLightIrradiance(l, pos, dir, dist);
			float wi = (e.r + e.g + e.b) * max(dot(N, dir), 0.0) * hs;
			acc += wi;
			if (wi > 0.0) { pick = i; pickW = wi; }
			if (acc >= target && wi > 0.0) break;
		}
		if (pick < 0) continue;
		SrLight l = srLights[pick];
		vec3 dir; float dist;
		vec3 e = srLightIrradiance(l, pos, dir, dist);
		float hs = l.flags.x > 0.5 ? handheldScale : 1.0;
		// jitter the target inside the emitter radius for soft shadows
		vec3 jitter = (vec3(srRand(), srRand(), srRand()) - 0.5) * min(l.posRadius.w, 1.0);
		vec3 vis = srLightCastsShadow(pick, l) ? srTransmittance(pos + N * 0.02, l.posRadius.xyz + jitter) : vec3(1.0);
		// pdf = pickW / total  ->  contribution / pdf = e * ndl * hs * total / pickW
		result += e * max(dot(N, dir), 0.0) * hs * vis * (total / pickW) / float(samples);
	}
	return result * lightScale;
}

// ---- GI ----
struct SrSky { vec3 sunDir; vec3 sunRadiance; vec3 skyRadiance; };

vec3 srSkyAt(vec3 dir, SrSky sky) { return sky.skyRadiance * (0.35 + 0.65 * clamp(dir.y * 0.5 + 0.5, 0.0, 1.0)); }

// Outgoing radiance of a diffuse voxel face hit by a GI ray.
vec3 srShadeHit(SrHit h, vec3 hitPos, SrSky sky, float lightScale) {
	uint id = srBlockId(h.voxel) & 0xFFFu;
	if (srKindAt(h.voxel) == SR_KIND_PARTIAL) id = srShapes[id * uint(SR_SHAPE_STRIDE)] & 0xFFFu;   // PARTIAL voxels store a shape id; its palette id is in the shape table
	SrPalEntry p = srPalette[id];
	vec3 N = vec3(h.normal);
	uint cid = id;
	int face = h.normal.x > 0 ? 0 : (h.normal.x < 0 ? 1 : (h.normal.y > 0 ? 2 : (h.normal.y < 0 ? 3 : (h.normal.z > 0 ? 4 : 5))));
	vec3 albedo = srFaces[cid * 6u + uint(face)].rgb;
	// material word (emission.w): floor = metalness*255, fract = roughness (older mods store plain roughness < 1 -> metalness 0)
	float srMetal = floor(p.emission.w + 0.0001) / 255.0;
	albedo *= 1.0 - 0.8 * srMetal;                                 // metals have little diffuse; they mostly reflect (handled by the pack's own reflections)
	vec3 P = hitPos + N * 0.02;
	vec3 rad = p.emission.rgb;
	float sunNdl = max(dot(N, sky.sunDir), 0.0);
	if (sunNdl > 0.0) rad += albedo * sky.sunRadiance * sunNdl * srTransmittance(P, P + sky.sunDir * 96.0);
	rad += albedo * srSkyAt(N, sky) * 0.5;                          // cheap skylight term (no sky visibility test)
	// blocklight GI: resampled importance sampling (RIS) over ALL lights in the scene, one shadow ray for the chosen one
	#ifdef SR_BLOCKLIGHT_GI
	int n = int(srHeader.y);
	if (n > 0) {
		#ifndef SR_BLOCKLIGHT_GI_SAMPLES
		#define SR_BLOCKLIGHT_GI_SAMPLES 4
		#endif
		int cand = min(SR_BLOCKLIGHT_GI_SAMPLES, n);
		float sumP = 0.0, selP = 0.0; int sel = -1;
		for (int c = 0; c < cand; c++) {
			float proposalPdf;
			int i = srSampleLight(proposalPdf);
			if (i < 0 || proposalPdf <= 0.0) continue;
			vec3 d; float ds;
			vec3 ec = srLightIrradiance(srLights[i], P, d, ds) * max(dot(N, d), 0.0);
			float pc = (ec.r + ec.g + ec.b) / proposalPdf;
			if (pc <= 0.0) continue;
			sumP += pc;
			if (srRand() * sumP < pc) { sel = i; selP = pc; }
		}
		if (sel >= 0) {
			vec3 dir; float dist;
			SrLight l = srLights[sel];
			vec3 e = srLightIrradiance(l, P, dir, dist) * max(dot(N, dir), 0.0);
			// RIS estimate: f(sel) * sum(pHat) / (candidateCount * pHat(sel)); pHat = target / proposalPdf.
			float w = sumP / (float(cand) * selP);
			vec3 blockVis = srLightCastsShadow(sel, l) ? srTransmittance(P, l.posRadius.xyz) : vec3(1.0);
            rad += albedo * e * blockVis * w * lightScale;
		}
	}
	#endif
	return rad;
}

// One-bounce water reflection estimator for a cosine-sampled receiver direction.
// Kept separate from ReSTIR reservoir payloads: the reflected direction is receiver-dependent.
#ifndef SR_WATER_REFLECTION_GI
    #define SR_WATER_REFLECTION_GI 1
#endif
// Trace a refracted water path with bounded interface crossings. At every
// interface, split energy using exact Fresnel; the transmitted branch follows
// Snell's law while the reflected branch is traced once to opaque geometry/sky.
vec3 srWaterRefractedPathRadiance(vec3 pos, vec3 dir, vec3 Ng, SrSky sky, float maxDist, float lightScale) {
    vec3 current = pos + Ng * 0.02;
    vec3 rayDir = normalize(dir);
    vec3 throughput = vec3(1.0);
    vec3 radiance = vec3(0.0);
    float remaining = maxDist;

    for (int interfaceIndex = 0; interfaceIndex < 4; interfaceIndex++) {
        SrWaterInterfaceHit waterHit = srTraceWaterInterface(current, rayDir, remaining);
        if (!waterHit.hit) {
            SrHit finalHit = srTrace(current, rayDir, remaining);
            vec3 endPos = finalHit.hit ? current + rayDir * finalHit.t : current + rayDir * remaining;
            vec3 pathT = srTransmittance(current, endPos);
            vec3 finalRadiance = finalHit.hit
                ? srShadeHit(finalHit, endPos, sky, lightScale)
                : srSkyAt(rayDir, sky);
            return radiance + throughput * pathT * finalRadiance;
        }

        // This endpoint remains on the incident side of the interface; the
        // interface's Fresnel split is applied explicitly below.
        vec3 incidentEnd = waterHit.position + waterHit.normal * 0.01;
        vec3 segmentT = srTransmittance(current, incidentEnd);
        float cosTheta = clamp(-dot(rayDir, waterHit.normal), 0.0, 1.0);
        float F = srWaterInterfaceReflectance(cosTheta, waterHit.enteringWater);

        float reflectedMaxDist = max(0.0, remaining - waterHit.t);
        if (F > 0.0 && reflectedMaxDist > 1e-4) {
            vec3 reflectedDir = normalize(reflect(rayDir, waterHit.normal));
            vec3 reflectedOrigin = waterHit.position + waterHit.normal * 0.02;
            SrHit reflectedHit = srTrace(reflectedOrigin, reflectedDir, reflectedMaxDist);
            vec3 reflectedEnd = reflectedHit.hit
                ? reflectedOrigin + reflectedDir * reflectedHit.t
                : reflectedOrigin + reflectedDir * reflectedMaxDist;
            vec3 reflectedT = srTransmittance(reflectedOrigin, reflectedEnd);
            vec3 reflectedL = reflectedHit.hit
                ? srShadeHit(reflectedHit, reflectedEnd, sky, lightScale)
                : srSkyAt(reflectedDir, sky);
            radiance += throughput * segmentT * F * reflectedT * reflectedL;
        }

        float T = 1.0 - F;
        if (T <= 1e-6) return radiance; // total internal reflection: no transmitted branch
        float eta = waterHit.enteringWater ? (1.0 / 1.333) : 1.333;
        vec3 transmittedDir = refract(rayDir, waterHit.normal, eta);
        if (dot(transmittedDir, transmittedDir) < 1e-10) return radiance;

        throughput *= segmentT * T;
        remaining -= waterHit.t + 0.02;
        if (remaining <= 1e-4) return radiance;
        rayDir = normalize(transmittedDir);
        current = waterHit.position + rayDir * 0.02;
    }

    // Hard interface cap prevents pathological fluid boundaries from consuming
    // unbounded shader work. Preserve a bounded residual contribution.
    SrHit cappedHit = srTrace(current, rayDir, remaining);
    vec3 cappedEnd = cappedHit.hit ? current + rayDir * cappedHit.t : current + rayDir * remaining;
    vec3 cappedT = srTransmittance(current, cappedEnd);
    vec3 cappedL = cappedHit.hit
        ? srShadeHit(cappedHit, cappedEnd, sky, lightScale)
        : srSkyAt(rayDir, sky);
    return radiance + throughput * cappedT * cappedL;
}

vec3 srWaterReflectionAlongRay(vec3 pos, vec3 dir, vec3 Ng, SrSky sky, float maxDist, float lightScale) {
#if SR_WATER_REFLECTION_GI
    vec3 o = pos + Ng * 0.02;
    SrWaterInterfaceHit waterHit = srTraceWaterInterface(o, dir, maxDist);
    if (!waterHit.hit) return vec3(0.0);
    float cosTheta = clamp(abs(dot(normalize(dir), waterHit.normal)), 0.0, 1.0);
    float F = srWaterInterfaceReflectance(cosTheta, waterHit.enteringWater);
    if (F <= 0.0) return vec3(0.0);

    // Stop just on the incident side so the interface's reflected fraction is
    // not incorrectly attenuated as though it had entered the water.
    vec3 incidentEnd = waterHit.position + waterHit.normal * 0.01;
    vec3 incidentThroughput = srTransmittance(o, incidentEnd);
    float reflectedMaxDist = max(0.0, maxDist - waterHit.t);
    if (reflectedMaxDist <= 1e-4) return vec3(0.0);
    vec3 reflectedDir = normalize(reflect(normalize(dir), waterHit.normal));
    vec3 reflectedOrigin = waterHit.position + waterHit.normal * 0.02;
    SrHit reflectedHit = srTrace(reflectedOrigin, reflectedDir, reflectedMaxDist);
    vec3 reflectedEnd = reflectedHit.hit
        ? reflectedOrigin + reflectedDir * reflectedHit.t
        : reflectedOrigin + reflectedDir * reflectedMaxDist;
    vec3 reflectedThroughput = srTransmittance(reflectedOrigin, reflectedEnd);
    vec3 reflectedRadiance = reflectedHit.hit
        ? srShadeHit(reflectedHit, reflectedEnd, sky, lightScale)
        : srSkyAt(reflectedDir, sky);
    return F * incidentThroughput * reflectedThroughput * reflectedRadiance;
#else
    return vec3(0.0);
#endif
}

// Sample the geometric hemisphere with a known cosine PDF. Mirroring directions
// from a shading-normal hemisphere folds probability mass across the horizon and
// invalidates the assumed pi / cos proposal weight.
vec3 srGIDir(vec3 N, vec3 Ng) {
	return srCosineHemisphere(Ng);
}

// GI sample for ReSTIR GI: one cosine-weighted path segment, returns the hit point and the outgoing radiance there.
// N = (normal-mapped) shading normal for the cosine weighting, Ng = geometric normal for the ray origin / horizon clamp.
// A sky miss returns a far-away hit point (1e4 blocks) and the sky radiance.
void srGISampleN(vec3 pos, vec3 N, vec3 Ng, SrSky sky, float maxDist, float lightScale, out vec3 hitPos, out vec3 Lo, out vec3 hitNormal) {
	vec3 dir = srGIDir(N, Ng);
	vec3 o = pos + Ng * 0.02;
	SrWaterInterfaceHit waterHit = srTraceWaterInterface(o, dir, maxDist);
	SrHit h = srTrace(o, dir, maxDist);
	if (waterHit.hit && (!h.hit || waterHit.t < h.t)) {
		hitPos = waterHit.position;
		hitNormal = waterHit.normal;
		Lo = srWaterReflectionAlongRay(o, dir, Ng, sky, maxDist, lightScale);
		return;
	}
	if (!h.hit) {
		hitPos = pos + dir * 1.0e4;
		Lo = srSkyAt(dir, sky);
		// Visibility and translucent throughput are evaluated at the destination
		// after reservoir selection, not baked into a source-receiver reservoir.
		hitNormal = vec3(0.0);
		return;
	}
	hitPos = pos + dir * h.t;
	hitNormal = vec3(h.normal);
	// Store source-side outgoing radiance; receiver visibility is applied after reservoir selection.
	Lo = srShadeHit(h, o + dir * h.t, sky, lightScale);
}
void srGISample(vec3 pos, vec3 N, SrSky sky, float maxDist, float lightScale, out vec3 hitPos, out vec3 Lo) {
	vec3 hitNormal;
	srGISampleN(pos, N, N, sky, maxDist, lightScale, hitPos, Lo, hitNormal);
}

// One cosine-weighted path segment: returns incoming radiance estimate at (pos, N).
vec3 srGIN(vec3 pos, vec3 N, vec3 Ng, SrSky sky, float maxDist, float lightScale) {
	vec3 dir = srGIDir(N, Ng);
	vec3 o = pos + Ng * 0.02;
	return srWaterRefractedPathRadiance(pos, dir, Ng, sky, maxDist, lightScale);
}
vec3 srGI(vec3 pos, vec3 N, SrSky sky, float maxDist, float lightScale) { return srGIN(pos, N, N, sky, maxDist, lightScale); }
#endif
