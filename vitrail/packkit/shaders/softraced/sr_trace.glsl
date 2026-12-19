// Softraced voxel tracer. Mirrors dev.softraced.core.VoxelTracer (verified by PackedTracerMirror in the Java tests).
// All positions are GRID-LOCAL (world position minus srOrigin).
#ifndef SR_TRACE_INCLUDED
#define SR_TRACE_INCLUDED
#include "/softraced/sr_buffers.glsl"

#define SR_KIND_AIR 0u
#define SR_KIND_OPAQUE 1u
#define SR_KIND_TRANSLUCENT 2u
#define SR_KIND_PARTIAL 3u
#define SR_MAX_STEPS 768

bool srInWindow(ivec3 v) { return all(greaterThanEqual(v, ivec3(0))) && all(lessThan(v, SR_WINDOW)); }

// One representable float step preserves exact edge/corner ties without merging distinct crossings.
float srDdaTieEpsilon(float t) {
    float a = abs(t);
    return uintBitsToFloat(floatBitsToUint(a) + 1u) - a;
}

// Keep zero direction components stationary instead of perturbing axis-aligned rays.
float srDdaInfinity() { return uintBitsToFloat(0x7F800000u); }
float srDdaDelta(float d) { return d == 0.0 ? srDdaInfinity() : abs(1.0 / d); }
float srDdaBoundaryT(float origin, float cell, float d, float delta) {
    if (d == 0.0) return srDdaInfinity();
    return (d > 0.0 ? cell + 1.0 - origin : origin - cell) * delta;
}
float srDdaPartialMax(float p, float cell, float d, float tEnter, float delta) {
    if (d == 0.0) return srDdaInfinity();
    return tEnter + (d > 0.0 ? cell + 1.0 - p : p - cell) * delta;
}

int srSlotOf(ivec3 v) {                      // pool slot of the brick containing v, or -1
    ivec3 b = v >> 3;
    return srBrickIndex[(b.z * SR_BRICKS.y + b.y) * SR_BRICKS.x + b.x] - 1;
}

uint srKind(ivec3 v, int slot) {
    ivec3 l = v & 7;
    int bit = (l.z * 8 + l.y) * 8 + l.x;
    uint m = 1u << uint(bit & 31);
    if ((srOccupancy[slot * 48 + (bit >> 5)] & m) != 0u) return SR_KIND_OPAQUE;
    if ((srOccupancy[slot * 48 + 16 + (bit >> 5)] & m) != 0u) return SR_KIND_TRANSLUCENT;
    if ((srOccupancy[slot * 48 + 32 + (bit >> 5)] & m) != 0u) return SR_KIND_PARTIAL;
    return SR_KIND_AIR;
}


bool srShapeBit(uint shape, ivec3 c) {
    if (any(lessThan(c, ivec3(0))) || any(greaterThanEqual(c, ivec3(16)))) return false;
    int bit = (c.z * 16 + c.y) * 16 + c.x;
    return ((srShapes[shape * uint(SR_SHAPE_STRIDE) + 4u + uint(bit >> 5)] >> uint(bit & 31)) & 1u) != 0u;
}

// Sub-voxel (16^3) traversal inside block v for the ray part [tEnter, tExit]. Returns hit distance or -1.
// n: in = normal of the entered block face, out = normal of the hit sub-voxel face. Mirrors VoxelTracer.partialHit.
float srPartialHit(uint shape, vec3 o, vec3 d, ivec3 v, float tEnter, float tExit, inout ivec3 n) {
    vec3 p = clamp((o + d * tEnter - vec3(v)) * 16.0, vec3(0.0), vec3(15.999999));
    ivec3 c = ivec3(floor(p));
    ivec3 stp = ivec3(sign(d));
    vec3 tDelta = vec3(srDdaDelta(d.x), srDdaDelta(d.y), srDdaDelta(d.z)) / 16.0;
    vec3 tMax = vec3(srDdaPartialMax(p.x, float(c.x), d.x, tEnter, tDelta.x),
            srDdaPartialMax(p.y, float(c.y), d.y, tEnter, tDelta.y),
            srDdaPartialMax(p.z, float(c.z), d.z, tEnter, tDelta.z));
    float t = tEnter;
    for (int i = 0; i < 64; i++) {
        if (srShapeBit(shape, c)) return t;
        float nextT = min(min(tMax.x, tMax.y), tMax.z);
        float tieEpsilon = srDdaTieEpsilon(nextT);
        bvec3 crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
        t = nextT;
        n = ivec3(0);
        for (int ax = 0; ax < 3; ax++) {
            if (crossed[ax]) { c[ax] += stp[ax]; tMax[ax] = (float(v[ax]) + (d[ax] > 0.0 ? float(c[ax] + 1) : float(c[ax])) / 16.0 - o[ax]) / d[ax]; n[ax] = -stp[ax]; }
        }
        if (t > tExit || any(lessThan(c, ivec3(0))) || any(greaterThanEqual(c, ivec3(16)))) return -1.0;
    }
    return -1.0;
}

uint srKindAt(ivec3 v) {
    int slot = srSlotOf(v);
    return slot < 0 ? SR_KIND_AIR : srKind(v, slot);
}

uint srBlockId(ivec3 v) {
    int slot = srSlotOf(v);
    if (slot < 0) return 0u;
    ivec3 l = v & 7;
    int idx = (l.z * 8 + l.y) * 8 + l.x;
    return (srBlockIds[slot * 256 + (idx >> 1)] >> uint((idx & 1) * 16)) & 0xFFFFu;
}

struct SrWaterInterfaceHit { bool hit; bool enteringWater; vec3 position; vec3 normal; float t; };

bool srWaterVoxel(ivec3 v) {
    if (!srInWindow(v)) return false;
    int slot = srSlotOf(v);
    if (slot < 0 || srKind(v, slot) != SR_KIND_TRANSLUCENT) return false;
    return srPalette[srBlockId(v) & 0xFFFu].colorOpacity.a < 0.0;
}


float srFluidHeight(ivec3 v) {
    uint q = (srBlockId(v) >> 12u) & 15u;
    return q == 0u ? 1.0 : float(q) / 15.0;
}

float srFluidCornerHeight(ivec3 v, uint fluidId, int cornerX, int cornerZ) {
    float sum = 0.0;
    float count = 0.0;
    for (int dz = -1; dz <= 0; dz++) for (int dx = -1; dx <= 0; dx++) {
        ivec3 n = v + ivec3(cornerX + dx, 0, cornerZ + dz);
        if (!srWaterVoxel(n) || (srBlockId(n) & 0xFFFu) != fluidId) continue;
        ivec3 above = n + ivec3(0, 1, 0);
        if (srWaterVoxel(above) && (srBlockId(above) & 0xFFFu) == fluidId) return 1.0;
        float h = srFluidHeight(n);
        if (h >= 0.8) return 1.0;
        sum += h;
        count += 1.0;
    }
    return count > 0.0 ? sum / count : srFluidHeight(v);
}

void srFluidSurfaceCorners(ivec3 v, out float h00, out float h10, out float h01, out float h11) {
    uint id = srBlockId(v) & 0xFFFu;
    h00 = srFluidCornerHeight(v, id, 0, 0);
    h10 = srFluidCornerHeight(v, id, 1, 0);
    h01 = srFluidCornerHeight(v, id, 0, 1);
    h11 = srFluidCornerHeight(v, id, 1, 1);
}

float srFluidSurfaceHeight(ivec3 v, vec3 p) {
    float h00, h10, h01, h11;
    srFluidSurfaceCorners(v, h00, h10, h01, h11);
    float u = clamp(p.x - float(v.x), 0.0, 1.0);
    float w = clamp(p.z - float(v.z), 0.0, 1.0);
    return mix(mix(h00, h10, u), mix(h01, h11, u), w);
}

vec3 srFluidSurfaceNormal(ivec3 v, vec3 p) {
    float h00, h10, h01, h11;
    srFluidSurfaceCorners(v, h00, h10, h01, h11);
    float u = clamp(p.x - float(v.x), 0.0, 1.0);
    float w = clamp(p.z - float(v.z), 0.0, 1.0);
    float dhdx = mix(h10 - h00, h11 - h01, w);
    float dhdz = mix(h01 - h00, h11 - h10, u);
    return normalize(vec3(-dhdx, 1.0, -dhdz));
}

bool srFluidSurfaceIntersection(ivec3 v, vec3 o, vec3 d, float minT, float maxT, out float hitT) {
    float h00, h10, h01, h11;
    srFluidSurfaceCorners(v, h00, h10, h01, h11);
    float ax = h10 - h00, az = h01 - h00, axz = h11 - h10 - h01 + h00;
    float x0 = o.x - float(v.x), z0 = o.z - float(v.z);
    float a = -axz * d.x * d.z;
    float b = d.y - ax * d.x - az * d.z - axz * (x0 * d.z + z0 * d.x);
    float c = o.y - float(v.y) - h00 - ax * x0 - az * z0 - axz * x0 * z0;
    hitT = maxT;
    if (abs(a) < 1e-8) {
        if (abs(b) < 1e-8) return false;
        float root = -c / b;
        if (root >= minT - 1e-5 && root <= maxT + 1e-5) { hitT = root; return true; }
        return false;
    }
    float disc = b * b - 4.0 * a * c;
    if (disc < 0.0) return false;
    float s = sqrt(max(disc, 0.0));
    float q = -0.5 * (b + (b >= 0.0 ? s : -s));
    float r0 = abs(q) < 1e-12 ? -b / (2.0 * a) : q / a;
    float r1 = abs(q) < 1e-12 ? r0 : c / q;
    bool valid0 = r0 >= minT - 1e-5 && r0 <= maxT + 1e-5;
    bool valid1 = r1 >= minT - 1e-5 && r1 <= maxT + 1e-5;
    if (!valid0 && !valid1) return false;
    hitT = valid0 && valid1 ? min(r0, r1) : (valid0 ? r0 : r1);
    return true;
}

bool srWaterAt(ivec3 v, vec3 p) {
    return srWaterVoxel(v) && p.y < float(v.y) + srFluidSurfaceHeight(v, p);
}

// Finds the first air/water voxel boundary. Solid and non-water translucent
// materials terminate the search; their interfaces are not treated as water.
// Finds the first air/water interface, including the actual top surface inside a voxel.
SrWaterInterfaceHit srTraceWaterInterface(vec3 o, vec3 dir, float maxT) {
    SrWaterInterfaceHit h;
    h.hit = false; h.enteringWater = false; h.position = vec3(0.0); h.normal = vec3(0.0); h.t = maxT;
    vec3 d = normalize(dir);
    ivec3 v = ivec3(floor(o));
    if (!srInWindow(v)) return h;
    uint startKind = srKindAt(v);
    if (startKind == SR_KIND_OPAQUE || startKind == SR_KIND_PARTIAL) return h;
    bool wasWater = srWaterAt(v, o);
    ivec3 stp = ivec3(sign(d));
    vec3 tDelta = vec3(srDdaDelta(d.x), srDdaDelta(d.y), srDdaDelta(d.z));
    vec3 tMax = vec3(srDdaBoundaryT(o.x, float(v.x), d.x, tDelta.x),
            srDdaBoundaryT(o.y, float(v.y), d.y, tDelta.y),
            srDdaBoundaryT(o.z, float(v.z), d.z, tDelta.z));
    float t = 0.0;
    for (int i = 0; i < SR_MAX_STEPS && t < maxT; i++) {
        float nextT = min(min(tMax.x, tMax.y), tMax.z);
        if (nextT > maxT) return h;
        float eps = srDdaTieEpsilon(nextT);
        if (srWaterVoxel(v)) {
            float surfaceT;
            if (srFluidSurfaceIntersection(v, o, d, t, min(nextT - eps, maxT), surfaceT)) {
                vec3 surfacePosition = o + d * surfaceT;
                bool beforeSurface = srWaterAt(v, o + d * (surfaceT - 1e-5));
                bool afterSurface = srWaterAt(v, o + d * (surfaceT + 1e-5));
                if (beforeSurface != afterSurface) {
                    h.hit = true;
                    h.enteringWater = !beforeSurface && afterSurface;
                    h.t = surfaceT;
                    h.position = surfacePosition;
                    h.normal = srFluidSurfaceNormal(v, surfacePosition);
                    if (dot(d, h.normal) > 0.0) h.normal = -h.normal;
                    return h;
                }
            }
        }
        bvec3 crossed = lessThanEqual(tMax, vec3(nextT + eps));
        vec3 n = vec3(0.0);
        if (crossed.x) n.x = -float(stp.x);
        if (crossed.y) n.y = -float(stp.y);
        if (crossed.z) n.z = -float(stp.z);
        t = nextT;
        for (int ax = 0; ax < 3; ax++) {
            if (crossed[ax]) { v[ax] += stp[ax]; float boundary = stp[ax] > 0 ? float(v[ax] + 1) : float(v[ax]); tMax[ax] = (boundary - o[ax]) / d[ax]; }
        }
        if (!srInWindow(v)) return h;
        uint kind = srKindAt(v);
        if (kind == SR_KIND_OPAQUE || kind == SR_KIND_PARTIAL) return h;
        bool isWater = srWaterAt(v, o + d * (t + 1e-5));
        if (isWater != wasWater) {
            h.hit = true;
            h.enteringWater = !wasWater && isWater;
            h.t = t;
            h.position = o + d * t;
            h.normal = normalize(n); // oriented toward the incident medium
            return h;
        }
        wasWater = isWater;
    }
    return h;
}

float srWaterInterfaceReflectance(float cosTheta, bool enteringWater) {
    float cosI = clamp(cosTheta, 0.0, 1.0);
    float n1 = enteringWater ? 1.0 : 1.333;
    float n2 = enteringWater ? 1.333 : 1.0;
    float eta = n1 / n2;
    float sinT2 = eta * eta * max(0.0, 1.0 - cosI * cosI);
    if (sinT2 >= 1.0) return 1.0; // total internal reflection
    float cosT = sqrt(max(0.0, 1.0 - sinT2));
    float rs = (n1 * cosI - n2 * cosT) / (n1 * cosI + n2 * cosT);
    float rp = (n2 * cosI - n1 * cosT) / (n2 * cosI + n1 * cosT);
    return 0.5 * (rs * rs + rp * rp);
}

float srWaterInterfaceTransmission(float cosTheta, bool enteringWater) {
    return 1.0 - srWaterInterfaceReflectance(cosTheta, enteringWater);
}

struct SrHit { bool hit; ivec3 voxel; ivec3 normal; float t; };

// Opaque-only closest hit. Starting inside an opaque voxel is a hit at t = 0 (same as the CPU reference).
SrHit srTrace(vec3 o, vec3 dir, float maxT) {
    SrHit h; h.hit = false; h.voxel = ivec3(0); h.normal = ivec3(0); h.t = maxT;
    vec3 d = dir;
    ivec3 v = ivec3(floor(o));
    ivec3 stp = ivec3(sign(d));
    vec3 tDelta = vec3(srDdaDelta(d.x), srDdaDelta(d.y), srDdaDelta(d.z));
    vec3 tMax = vec3(srDdaBoundaryT(o.x, float(v.x), d.x, tDelta.x),
            srDdaBoundaryT(o.y, float(v.y), d.y, tDelta.y),
            srDdaBoundaryT(o.z, float(v.z), d.z, tDelta.z));
    ivec3 n = ivec3(0);
    float t = 0.0;
    bool wasInside = false;
    for (int i = 0; i < SR_MAX_STEPS && t <= maxT; i++) {
        bool inside = srInWindow(v);
        if (!inside && wasInside) return h;                       // left the window
        wasInside = wasInside || inside;
        bool skipEmptyBrick = true;
        if (inside) {
            int slot = srSlotOf(v);
            if (slot >= 0) {
                skipEmptyBrick = false;
                uint k = srKind(v, slot);
                if (k == SR_KIND_OPAQUE) { h.hit = true; h.voxel = v; h.normal = n; h.t = t; return h; }
                if (k == SR_KIND_PARTIAL) {
                    ivec3 hn = n;
                    float th = srPartialHit(srBlockId(v), o, d, v, t, min(min(tMax.x, tMax.y), tMax.z), hn);
                    if (th >= 0.0 && th <= maxT) { h.hit = true; h.voxel = v; h.normal = hn; h.t = th; return h; }
                }
            }
        }
        ivec3 brick = v >> 3;
        do {                                                       // inside an empty brick: ALU-only stepping, no memory reads
            float nextT = min(min(tMax.x, tMax.y), tMax.z);
            float tieEpsilon = srDdaTieEpsilon(nextT);
            bvec3 crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
            t = nextT;
            n = ivec3(0);
            for (int ax = 0; ax < 3; ax++) {
                if (crossed[ax]) { v[ax] += stp[ax]; tMax[ax] = (d[ax] > 0.0 ? float(v[ax] + 1) - o[ax] : o[ax] - float(v[ax])) * tDelta[ax]; n[ax] = -stp[ax]; }
            }
            i++;
            if (t > maxT) return h;
        } while (skipEmptyBrick && (v >> 3) == brick && i < SR_MAX_STEPS);
    }
    return h;
}

// 0 = opaque; 1 = first translucent boundary only; 2 = tint every translucent voxel.
// Mode 1 is a low-cost approximation: the current grid stores one material entry per block.
#ifndef SR_TRANSPARENCY_MODE
    #define SR_TRANSPARENCY_MODE 2
#endif

// Light transmittance from a to b. The voxels holding a and b are ignored.
vec3 srTransmittance(vec3 a, vec3 b) {
    vec3 dv = b - a;
    float len = length(dv);
    if (len < 1e-5) return vec3(1.0);
    vec3 d = dv / len;
    ivec3 v = ivec3(floor(a)), vEnd = ivec3(floor(b));
    ivec3 v0 = v;
    ivec3 stp = ivec3(sign(d));
    vec3 tDelta = vec3(srDdaDelta(d.x), srDdaDelta(d.y), srDdaDelta(d.z));
    vec3 tMax = vec3(srDdaBoundaryT(a.x, float(v.x), d.x, tDelta.x),
            srDdaBoundaryT(a.y, float(v.y), d.y, tDelta.y),
            srDdaBoundaryT(a.z, float(v.z), d.z, tDelta.z));
    vec3 tint = vec3(1.0);
    float t = 0.0;
    ivec3 nn = ivec3(0);
    bool wasInside = false;
    bool translucentSeen = false;
    // Track the medium at the ray origin, not at the first water voxel visited.
    // Otherwise a ray entering water horizontally is mistaken for a ray already
    // inside water and the side-entry Fresnel transmission is skipped.
    bool insideWater = srWaterAt(v0, a + d * 1e-5);
    float entryCosTheta = 1.0;
    for (int i = 0; i < SR_MAX_STEPS && t <= len; i++) {
        bool inside = srInWindow(v);
        if (!inside && wasInside) break;
        wasInside = wasInside || inside;
        float nextT = min(min(tMax.x, tMax.y), tMax.z);
        float tieEpsilon = srDdaTieEpsilon(nextT);
        bvec3 crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
        if (inside) {
            int slot = srSlotOf(v);
            if (slot < 0) {
                // An unallocated 8^3 brick contains no occupied voxels; DDA-skip it
                // while preserving simultaneous edge/corner crossings.
                ivec3 emptyBrick = v >> 3;
                do {
                    float emptyCrossingCount = float(crossed.x) + float(crossed.y) + float(crossed.z);
                    if (emptyCrossingCount > 0.0) {
                        float emptyCosineNumerator = (crossed.x ? abs(d.x) : 0.0)
                                + (crossed.y ? abs(d.y) : 0.0) + (crossed.z ? abs(d.z) : 0.0);
                        entryCosTheta = min(1.0, emptyCosineNumerator * inversesqrt(emptyCrossingCount));
                    }
                    t = nextT;
                    nn = ivec3(0);
                    for (int ax = 0; ax < 3; ax++) {
                        if (crossed[ax]) { v[ax] += stp[ax]; tMax[ax] = (d[ax] > 0.0 ? float(v[ax] + 1) - a[ax] : a[ax] - float(v[ax])) * tDelta[ax]; nn[ax] = -stp[ax]; }
                    }
                    i++;
                    if (t > len) return tint;
                    nextT = min(min(tMax.x, tMax.y), tMax.z);
                    tieEpsilon = srDdaTieEpsilon(nextT);
                    crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
                } while (all(equal(v >> 3, emptyBrick)) && i < SR_MAX_STEPS);
                continue;
            }
            bool endpointVoxel = v == v0 || v == vEnd;
            uint k = srKind(v, slot);
            // Preserve endpoint exclusion for opaque/partial blockers. Water is
            // attenuating media, so its in-voxel segment must still be integrated.
            if (k == SR_KIND_OPAQUE && !endpointVoxel) return vec3(0.0);
            if (k == SR_KIND_PARTIAL && !endpointVoxel) {
                float th = srPartialHit(srBlockId(v), a, d, v, t, nextT, nn);
                if (th >= 0.0 && th <= len) return vec3(0.0);
            }
            if (k == SR_KIND_TRANSLUCENT && !endpointVoxel) {
                SrPalEntry p = srPalette[srBlockId(v) & 0xFFFu];
                if (p.colorOpacity.a >= 0.0) {
                    #if SR_TRANSPARENCY_MODE == 0
                        return vec3(0.0);
                    #elif SR_TRANSPARENCY_MODE == 1
                        if (!translucentSeen) {
                            tint *= mix(vec3(1.0), p.colorOpacity.rgb, p.colorOpacity.a);
                            translucentSeen = true;
                        }
                    #else
                        tint *= mix(vec3(1.0), p.colorOpacity.rgb, p.colorOpacity.a);
                    #endif
                }
            }
        }

        bool waterVoxel = false;
        SrPalEntry waterPalette = srPalette[0];
        if (inside) {
            int waterSlot = srSlotOf(v);
            if (waterSlot >= 0 && srKind(v, waterSlot) == SR_KIND_TRANSLUCENT) {
                waterPalette = srPalette[srBlockId(v) & 0xFFFu];
                waterVoxel = waterPalette.colorOpacity.a < 0.0;
            }
        }
        float segmentEnd = min(len, nextT);
        float surfaceT = segmentEnd;
        bool hasFluidSurface = waterVoxel
                && srFluidSurfaceIntersection(v, a, d, t, segmentEnd, surfaceT);
        vec3 startPosition = a + d * (t + 1e-5);
        vec3 endPosition = a + d * (segmentEnd - 1e-5);
        bool waterStart = waterVoxel && srWaterAt(v, startPosition);
        bool waterEnd = waterVoxel && srWaterAt(v, endPosition);
        vec3 fluidInterfaceNormal = vec3(0.0, 1.0, 0.0);
        float fluidInterfaceCosine = entryCosTheta;
        if (hasFluidSurface) {
            vec3 surfacePosition = a + d * surfaceT;
            fluidInterfaceNormal = srFluidSurfaceNormal(v, surfacePosition);
            if (dot(d, fluidInterfaceNormal) > 0.0) fluidInterfaceNormal = -fluidInterfaceNormal;
            fluidInterfaceCosine = abs(dot(d, fluidInterfaceNormal));
        }
        if (waterStart != insideWater) {
            float interfaceCosTheta = (all(equal(v, v0)) && hasFluidSurface)
                    ? fluidInterfaceCosine : entryCosTheta;
            tint *= srWaterInterfaceTransmission(interfaceCosTheta, !insideWater);
            insideWater = waterStart;
        }
        if (waterStart || waterEnd) {
            #if SR_TRANSPARENCY_MODE == 0
                return vec3(0.0);
            #else
                float segmentStart = t;
                float absorptionEnd = segmentEnd;
                if (!waterStart && waterEnd && hasFluidSurface) segmentStart = max(segmentStart, surfaceT);
                if (waterStart && !waterEnd && hasFluidSurface) absorptionEnd = min(absorptionEnd, surfaceT);
                float segmentLength = max(0.0, absorptionEnd - segmentStart);
                tint *= exp(-max(waterPalette.colorOpacity.rgb, vec3(0.0)) * segmentLength);
            #endif
        }
        if (waterStart != waterEnd) {
            tint *= srWaterInterfaceTransmission(hasFluidSurface ? fluidInterfaceCosine : entryCosTheta, !waterStart);
            insideWater = waterEnd;
        }
        float crossingCount = float(crossed.x) + float(crossed.y) + float(crossed.z);
        if (crossingCount > 0.0) {
            float cosineNumerator = (crossed.x ? abs(d.x) : 0.0)
                    + (crossed.y ? abs(d.y) : 0.0) + (crossed.z ? abs(d.z) : 0.0);
            entryCosTheta = min(1.0, cosineNumerator * inversesqrt(crossingCount));
        }
        t = nextT;
        nn = ivec3(0);
        for (int ax = 0; ax < 3; ax++) {
            if (crossed[ax]) { v[ax] += stp[ax]; tMax[ax] = (d[ax] > 0.0 ? float(v[ax] + 1) - a[ax] : a[ax] - float(v[ax])) * tDelta[ax]; nn[ax] = -stp[ax]; }
        }
    }
    return tint;
}
#endif
