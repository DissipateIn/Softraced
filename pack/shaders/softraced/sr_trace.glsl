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
    vec3 tDelta = abs(1.0 / d) / 16.0;
    vec3 tMax = tEnter + mix(p - vec3(c), vec3(c) + 1.0 - p, greaterThan(d, vec3(0.0))) * tDelta;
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

struct SrHit { bool hit; ivec3 voxel; ivec3 normal; float t; };

// Opaque-only closest hit. Starting inside an opaque voxel is a hit at t = 0 (same as the CPU reference).
SrHit srTrace(vec3 o, vec3 dir, float maxT) {
    SrHit h; h.hit = false; h.voxel = ivec3(0); h.normal = ivec3(0); h.t = maxT;
    vec3 d = mix(dir, vec3(1e-7), lessThan(abs(dir), vec3(1e-7)));
    ivec3 v = ivec3(floor(o));
    ivec3 stp = ivec3(sign(d));
    vec3 tDelta = abs(1.0 / d);
    vec3 tMax = mix(o - vec3(v), vec3(v) + 1.0 - o, greaterThan(d, vec3(0.0))) * tDelta;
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
    d = mix(d, vec3(1e-7), lessThan(abs(d), vec3(1e-7)));
    ivec3 v = ivec3(floor(a)), vEnd = ivec3(floor(b));
    ivec3 v0 = v;
    ivec3 stp = ivec3(sign(d));
    vec3 tDelta = abs(1.0 / d);
    vec3 tMax = mix(a - vec3(v), vec3(v) + 1.0 - a, greaterThan(d, vec3(0.0))) * tDelta;
    vec3 tint = vec3(1.0);
    float t = 0.0;
    ivec3 nn = ivec3(0);
    bool wasInside = false;
    bool translucentSeen = false;
    for (int i = 0; i < SR_MAX_STEPS && t <= len; i++) {
        bool inside = srInWindow(v);
        if (!inside && wasInside) break;
        wasInside = wasInside || inside;
        float nextT = min(min(tMax.x, tMax.y), tMax.z);
        float tieEpsilon = srDdaTieEpsilon(nextT);
        bvec3 crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
        if (inside && v != v0 && v != vEnd) {
            int slot = srSlotOf(v);
            if (slot < 0) {
                // An unallocated 8^3 brick contains no occupied voxels; DDA-skip it
                // while preserving simultaneous edge/corner crossings.
                ivec3 emptyBrick = v >> 3;
                do {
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
                    float emptyCrossingCount = float(crossed.x) + float(crossed.y) + float(crossed.z);
                    if (emptyCrossingCount > 0.0) {
                        float emptyCosineNumerator = (crossed.x ? abs(d.x) : 0.0)
                                + (crossed.y ? abs(d.y) : 0.0) + (crossed.z ? abs(d.z) : 0.0);
                        entryCosTheta = min(1.0, emptyCosineNumerator * inversesqrt(emptyCrossingCount));
                    }
                } while (all(equal(v >> 3, emptyBrick)) && i < SR_MAX_STEPS);
                continue;
            }
            uint k = srKind(v, slot);
            if (k == SR_KIND_OPAQUE) return vec3(0.0);
            if (k == SR_KIND_PARTIAL) {
                float th = srPartialHit(srBlockId(v), a, d, v, t, nextT, nn);
                if (th >= 0.0 && th <= len) return vec3(0.0);
            }
            if (k == SR_KIND_TRANSLUCENT) {
                #if SR_TRANSPARENCY_MODE == 0
                    return vec3(0.0);
                #elif SR_TRANSPARENCY_MODE == 1
                    if (!translucentSeen) {
                        SrPalEntry p = srPalette[srBlockId(v) & 0xFFFu];
                        tint *= mix(vec3(1.0), p.colorOpacity.rgb, p.colorOpacity.a);
                        translucentSeen = true;
                    }
                #else
                    SrPalEntry p = srPalette[srBlockId(v) & 0xFFFu];
                    tint *= mix(vec3(1.0), p.colorOpacity.rgb, p.colorOpacity.a);
                #endif
            }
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
