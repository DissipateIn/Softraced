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
        float tieEpsilon = 1e-6 * max(1.0, abs(nextT));
        bvec3 crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
        t = nextT;
        n = ivec3(0);
        for (int ax = 0; ax < 3; ax++) {
            if (crossed[ax]) { tMax[ax] += tDelta[ax]; c[ax] += stp[ax]; n[ax] = -stp[ax]; }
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

// Exact ray length inside the block-local fluid prism [0,1] x [0,height] x [0,1].
float srFluidDistance(vec3 o, vec3 d, ivec3 v, float tEnter, float tExit, float height) {
    if (tExit <= tEnter) return 0.0;
    if (abs(d.y) < 1e-7)
        return o.y + d.y * tEnter - float(v.y) < height - 1e-6 ? tExit - tEnter : 0.0;
    float a = (float(v.y) - o.y) / d.y;
    float b = (float(v.y) + height - o.y) / d.y;
    return max(0.0, min(tExit, max(a, b)) - max(tEnter, min(a, b)));
}

// Finds the first interface of a flat, state-height fluid prism inside the current voxel.
bool srFluidSurfaceHit(uint id, vec3 o, vec3 d, ivec3 v, float tEnter, float tExit,
                       ivec3 entryNormal, out float hitT, out ivec3 hitNormal) {
    float height = clamp(srPalette[id].colorOpacity.a - 2.0, 0.0, 1.0);
    vec3 local = o + d * tEnter - vec3(v);
    float epsilon = 1e-5 * max(1.0, abs(tEnter));
    if (all(equal(entryNormal, ivec3(0))) && local.y >= 0.0 && local.y < height) {
        vec3 ad = abs(d);
        int axis = ad.x >= ad.y && ad.x >= ad.z ? 0 : (ad.y >= ad.z ? 1 : 2);
        hitT = tEnter; hitNormal = ivec3(0);
        hitNormal[axis] = d[axis] > 0.0 ? -1 : 1;
        return true;
    }
    if ((entryNormal.x != 0 || entryNormal.z != 0) && local.y >= 0.0 && local.y < height) {
        hitT = tEnter; hitNormal = entryNormal; return true;
    }
    if (entryNormal.y < 0 && height > 0.0) {
        hitT = tEnter; hitNormal = entryNormal; return true;
    }
    if (d.y < -1e-7 && height > 0.0) {
        float surfaceT = (float(v.y) + height - o.y) / d.y;
        if (surfaceT >= tEnter - epsilon && surfaceT <= tExit + epsilon) {
            hitT = max(tEnter, surfaceT); hitNormal = ivec3(0, 1, 0); return true;
        }
    }
    return false;
}

struct SrHit { bool hit; bool fluid; ivec3 voxel; ivec3 normal; float t; };

// Closest opaque, partial, or water-interface hit. Starting inside a solid voxel is a hit at t = 0.
SrHit srTrace(vec3 o, vec3 dir, float maxT) {
    SrHit h; h.hit = false; h.fluid = false; h.voxel = ivec3(0); h.normal = ivec3(0); h.t = maxT;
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
                if (k == SR_KIND_TRANSLUCENT) {
                    uint id = srBlockId(v) & 0xFFFu;
                    if (srPalette[id].colorOpacity.a > 1.5) {
                        float fluidHitT;
                        ivec3 fluidHitNormal;
                        float voxelExit = min(min(tMax.x, tMax.y), tMax.z);
                        if (srFluidSurfaceHit(id, o, d, v, t, voxelExit, n, fluidHitT, fluidHitNormal)) {
                            h.hit = true; h.fluid = true; h.voxel = v;
                            h.normal = fluidHitNormal; h.t = fluidHitT;
                            return h;
                        }
                    }
                }
                if (k == SR_KIND_PARTIAL) {
                    ivec3 hn = n;
                    float th = srPartialHit(srBlockId(v), o, d, v, t, min(min(tMax.x, tMax.y), tMax.z), hn);
                    if (th >= 0.0 && th <= maxT) { h.hit = true; h.voxel = v; h.normal = hn; h.t = th; return h; }
                }
            }
        }
        ivec3 brick = v >> 3;
        do {                                                       // inside an empty brick: ALU-only stepping, no memory reads
            int ax = tMax.x <= tMax.y ? (tMax.x <= tMax.z ? 0 : 2) : (tMax.y <= tMax.z ? 1 : 2);
            t = tMax[ax]; tMax[ax] += tDelta[ax]; v[ax] += stp[ax];
            n = ivec3(0); n[ax] = -stp[ax];
            i++;
            if (t > maxT) return h;
        } while (skipEmptyBrick && (v >> 3) == brick && i < SR_MAX_STEPS);
    }
    return h;
}

// 0 = opaque; 1 = first glass boundary only; 2 = tint every glass voxel.
// Fluid absorption is integrated by in-volume distance in both non-opaque modes.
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
        if (inside && v != v0 && v != vEnd) {
            int slot = srSlotOf(v);
            if (slot >= 0) {
                uint k = srKind(v, slot);
                if (k == SR_KIND_OPAQUE) return vec3(0.0);
                if (k == SR_KIND_PARTIAL) {
                    float th = srPartialHit(srBlockId(v), a, d, v, t, min(min(tMax.x, tMax.y), tMax.z), nn);
                    if (th >= 0.0 && th <= len) return vec3(0.0);
                }
                if (k == SR_KIND_TRANSLUCENT) {
                    #if SR_TRANSPARENCY_MODE == 0
                        return vec3(0.0);
                    #else
                        SrPalEntry p = srPalette[srBlockId(v) & 0xFFFu];
                        if (p.colorOpacity.a > 1.5) {
                            float fluidHeight = clamp(p.colorOpacity.a - 2.0, 0.0, 1.0);
                            float fluidDistance = srFluidDistance(a, d, v, t, min(len, nextT), fluidHeight);
                            tint *= exp(-max(p.colorOpacity.rgb, vec3(0.0)) * fluidDistance);
                            translucentSeen = true;
                        } else {
                            #if SR_TRANSPARENCY_MODE == 1
                                if (!translucentSeen) {
                                    tint *= mix(vec3(1.0), p.colorOpacity.rgb, p.colorOpacity.a);
                                    translucentSeen = true;
                                }
                            #else
                                tint *= mix(vec3(1.0), p.colorOpacity.rgb, p.colorOpacity.a);
                            #endif
                        }
                    #endif
                }
            }
        }
        float tieEpsilon = 1e-6 * max(1.0, abs(nextT));
        bvec3 crossed = lessThanEqual(tMax, vec3(nextT + tieEpsilon));
        t = nextT;
        for (int ax = 0; ax < 3; ax++) {
            if (crossed[ax]) { tMax[ax] += tDelta[ax]; v[ax] += stp[ax]; }
        }
    }
    return tint;
}
#endif
