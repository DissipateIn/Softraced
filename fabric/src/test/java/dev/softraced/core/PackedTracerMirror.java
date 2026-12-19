package dev.softraced.core;

import java.nio.ByteBuffer;

/** Java transcription of sr_trace.glsl running on the PACKED buffers (validates layout + algorithm). Float math like the GPU. */
public final class PackedTracerMirror {
    final ByteBuffer brick, occ, ids, shapes;
    public PackedTracerMirror(VoxelGrid g) { brick = GpuPacker.brickIndex(g); occ = GpuPacker.occupancy(g); ids = GpuPacker.blockIds(g); shapes = GpuPacker.shapes(g.shapes); }

    final int WX = SrLayout.WINDOW_X, WY = SrLayout.WINDOW_Y, WZ = SrLayout.WINDOW_Z;
    boolean inWindow(int x, int y, int z) { return x >= 0 && y >= 0 && z >= 0 && x < WX && y < WY && z < WZ; }
    int slotOf(int x, int y, int z) {
        int bx = x >> 3, by = y >> 3, bz = z >> 3;
        return brick.getInt(((bz * SrLayout.BRICKS_Y + by) * SrLayout.BRICKS_X + bx) * 4) - 1;
    }
    int kind(int x, int y, int z, int slot) {
        int bit = (((z & 7) * 8 + (y & 7)) * 8 + (x & 7));
        int m = 1 << (bit & 31);
        if ((occ.getInt((slot * 48 + (bit >> 5)) * 4) & m) != 0) return 1;
        if ((occ.getInt((slot * 48 + 16 + (bit >> 5)) * 4) & m) != 0) return 2;
        if ((occ.getInt((slot * 48 + 32 + (bit >> 5)) * 4) & m) != 0) return 3;
        return 0;
    }
    int blockId(int x, int y, int z) {
        int slot = slotOf(x, y, z); if (slot < 0) return 0;
        int idx = ((z & 7) * 8 + (y & 7)) * 8 + (x & 7);
        return (ids.getInt((slot * 256 + (idx >> 1)) * 4) >>> ((idx & 1) * 16)) & 0xFFFF;
    }



    private boolean sameFluid(int x, int y, int z, int fluidId) {
        if (!inWindow(x, y, z)) return false;
        int slot = slotOf(x, y, z);
        return slot >= 0 && kind(x, y, z, slot) == 2 && (blockId(x, y, z) & 0xFFF) == fluidId;
    }
    private float fluidHeight(int x, int y, int z) {
        int q = (blockId(x, y, z) >>> 12) & 15;
        return q == 0 ? 1f : q / 15f;
    }
    private long fluidCorner(int x, int y, int z, int fluidId, int cornerX, int cornerZ) {
        float sum = 0f;
        int count = 0;
        for (int dz = cornerZ - 1; dz <= cornerZ; dz++) for (int dx = cornerX - 1; dx <= cornerX; dx++) {
            int nx = x + dx, nz = z + dz;
            if (!sameFluid(nx, y, nz, fluidId)) continue;
            if (sameFluid(nx, y + 1, nz, fluidId)) return 65535L;
            float height = fluidHeight(nx, y, nz);
            if (height >= 0.8f) return 65535L;
            sum += height;
            count++;
        }
        float height = count == 0 ? fluidHeight(x, y, z) : sum / count;
        return Math.max(0L, Math.min(65535L, Math.round(height * 65535f)));
    }
    private long fluidCorners(int x, int y, int z, int fluidId) {
        return fluidCorner(x, y, z, fluidId, 0, 0)
                | (fluidCorner(x, y, z, fluidId, 1, 0) << 16)
                | (fluidCorner(x, y, z, fluidId, 0, 1) << 32)
                | (fluidCorner(x, y, z, fluidId, 1, 1) << 48);
    }

    boolean shapeBit(int shape, int cx, int cy, int cz) {
        if (cx < 0 || cy < 0 || cz < 0 || cx >= 16 || cy >= 16 || cz >= 16) return false;
        int bit = (cz * 16 + cy) * 16 + cx;
        return ((shapes.getInt((shape * SrLayout.SHAPE_STRIDE + 4 + (bit >> 5)) * 4) >>> (bit & 31)) & 1) != 0;
    }
    /** transcription of srPartialHit; n in/out */
    float partialHit(int shape, float[] o, float[] d, int[] v, float tEnter, float tExit, int[] n) {
        float[] p = new float[3]; int[] c = new int[3]; int[] stp = new int[3]; float[] td = new float[3], tm = new float[3];
        for (int a = 0; a < 3; a++) {
            p[a] = Math.min(Math.max((o[a] + d[a] * tEnter - v[a]) * 16f, 0f), 15.999999f);
            c[a] = (int) Math.floor(p[a]); stp[a] = d[a] > 0 ? 1 : -1;
            td[a] = d[a] == 0f ? Float.POSITIVE_INFINITY : Math.abs(1f / d[a]) / 16f;
            tm[a] = d[a] == 0f ? Float.POSITIVE_INFINITY
                    : tEnter + (d[a] > 0 ? c[a] + 1f - p[a] : p[a] - c[a]) * td[a];
        }
        float t = tEnter;
        for (int i = 0; i < 64; i++) {
            if (shapeBit(shape, c[0], c[1], c[2])) return t;
            float nextT = Math.min(tm[0], Math.min(tm[1], tm[2]));
            float tieEpsilon = Math.ulp(Math.abs(nextT));
            boolean[] crossed = {tm[0] <= nextT + tieEpsilon, tm[1] <= nextT + tieEpsilon, tm[2] <= nextT + tieEpsilon};
            t = nextT;
            n[0] = n[1] = n[2] = 0;
            for (int ax = 0; ax < 3; ax++) if (crossed[ax]) { c[ax] += stp[ax]; tm[ax] = (v[ax] + (d[ax] > 0 ? c[ax] + 1f : c[ax]) / 16f - o[ax]) / d[ax]; n[ax] = -stp[ax]; }
            if (t > tExit || c[0] < 0 || c[1] < 0 || c[2] < 0 || c[0] >= 16 || c[1] >= 16 || c[2] >= 16) return -1f;
        }
        return -1f;
    }

    /** returns {hit(0/1), x,y,z, nx,ny,nz} and t in out[0]. */
    public int[] trace(float ox, float oy, float oz, float dx, float dy, float dz, float maxT, float[] outT) {
        float[] d = {dx, dy, dz};
        float[] o = {ox, oy, oz};
        int[] v = {(int) Math.floor(ox), (int) Math.floor(oy), (int) Math.floor(oz)};
        int[] stp = {d[0] > 0 ? 1 : -1, d[1] > 0 ? 1 : -1, d[2] > 0 ? 1 : -1};
        float[] tDelta = new float[3], tMax = new float[3];
        for (int a = 0; a < 3; a++) {
            tDelta[a] = d[a] == 0f ? Float.POSITIVE_INFINITY : Math.abs(1f / d[a]);
            tMax[a] = d[a] == 0f ? Float.POSITIVE_INFINITY
                    : (d[a] > 0 ? v[a] + 1f - o[a] : o[a] - v[a]) * tDelta[a];
        }
        int[] n = {0, 0, 0}; float t = 0; boolean wasInside = false;
        outT[0] = maxT;
        for (int i = 0; i < 768 && t <= maxT; i++) {
            boolean inside = inWindow(v[0], v[1], v[2]);
            if (!inside && wasInside) return null;
            wasInside |= inside;
            boolean skip = true;
            if (inside) {
                int slot = slotOf(v[0], v[1], v[2]);
                if (slot >= 0) { skip = false; int k = kind(v[0], v[1], v[2], slot);
                    if (k == 1) { outT[0] = t; return new int[]{v[0], v[1], v[2], n[0], n[1], n[2]}; }
                    if (k == 3) {
                        int[] hn = {n[0], n[1], n[2]};
                        float th = partialHit(blockId(v[0], v[1], v[2]), o, d, v, t, Math.min(Math.min(tMax[0], tMax[1]), tMax[2]), hn);
                        if (th >= 0 && th <= maxT) { outT[0] = th; return new int[]{v[0], v[1], v[2], hn[0], hn[1], hn[2]}; }
                    }
                }
            }
            int[] brk = {v[0] >> 3, v[1] >> 3, v[2] >> 3};
            do {
                float nextT = Math.min(tMax[0], Math.min(tMax[1], tMax[2]));
                float tieEpsilon = Math.ulp(Math.abs(nextT));
                boolean[] crossed = {tMax[0] <= nextT + tieEpsilon, tMax[1] <= nextT + tieEpsilon, tMax[2] <= nextT + tieEpsilon};
                t = nextT;
                n[0] = n[1] = n[2] = 0;
                for (int ax = 0; ax < 3; ax++) if (crossed[ax]) { v[ax] += stp[ax]; tMax[ax] = (d[ax] > 0 ? v[ax] + 1f - o[ax] : o[ax] - v[ax]) * tDelta[ax]; n[ax] = -stp[ax]; }
                i++;
                if (t > maxT) return null;
            } while (skip && (v[0] >> 3) == brk[0] && (v[1] >> 3) == brk[1] && (v[2] >> 3) == brk[2] && i < 768);
        }
        return null;
    }

    static float[] waterRefractDirection(float dx, float dy, float dz,
                                         float nx, float ny, float nz, boolean enteringWater) {
        float dl = (float)Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nl = (float)Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (!(dl > 1e-12f) || !(nl > 1e-12f)) return null;
        dx /= dl; dy /= dl; dz /= dl;
        nx /= nl; ny /= nl; nz /= nl;
        float cosI = Math.max(0f, Math.min(1f, -(dx * nx + dy * ny + dz * nz)));
        float eta = enteringWater ? (1f / 1.333f) : 1.333f;
        float k = 1f - eta * eta * (1f - cosI * cosI);
        if (k < 0f) return null;
        float scale = eta * cosI - (float)Math.sqrt(Math.max(0f, k));
        float rx = eta * dx + scale * nx;
        float ry = eta * dy + scale * ny;
        float rz = eta * dz + scale * nz;
        float rl = (float)Math.sqrt(rx * rx + ry * ry + rz * rz);
        return rl > 1e-12f ? new float[]{rx / rl, ry / rl, rz / rl} : null;
    }

    static float waterInterfaceReflectance(float cosTheta, boolean enteringWater) {
        float cosI = Math.max(0f, Math.min(1f, cosTheta));
        float n1 = enteringWater ? 1f : 1.333f;
        float n2 = enteringWater ? 1.333f : 1f;
        float eta = n1 / n2;
        float sinT2 = eta * eta * Math.max(0f, 1f - cosI * cosI);
        if (sinT2 >= 1f) return 1f;
        float cosT = (float)Math.sqrt(Math.max(0f, 1f - sinT2));
        float rs = (n1 * cosI - n2 * cosT) / (n1 * cosI + n2 * cosT);
        float rp = (n2 * cosI - n1 * cosT) / (n2 * cosI + n1 * cosT);
        return 0.5f * (rs * rs + rp * rp);
    }

    private static float waterInterfaceTransmission(float cosTheta, boolean enteringWater) {
        return 1f - waterInterfaceReflectance(cosTheta, enteringWater);
    }

    /** Float transcription of srTransmittance over the packed SSBO buffers. */
    public void transmittance(ByteBuffer palette, float ax, float ay, float az, float bx, float by, float bz, float[] out) {
        out[0] = out[1] = out[2] = 1f;
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f) return;
        float[] d = {dx / len, dy / len, dz / len};
        int[] v = {(int) Math.floor(ax), (int) Math.floor(ay), (int) Math.floor(az)};
        int[] v0 = v.clone();
        int[] vEnd = {(int) Math.floor(bx), (int) Math.floor(by), (int) Math.floor(bz)};
        int[] stp = {d[0] > 0 ? 1 : -1, d[1] > 0 ? 1 : -1, d[2] > 0 ? 1 : -1};
        float[] o = {ax, ay, az}, tDelta = new float[3], tMax = new float[3];
        for (int a = 0; a < 3; a++) {
            tDelta[a] = d[a] == 0f ? Float.POSITIVE_INFINITY : Math.abs(1f / d[a]);
            tMax[a] = d[a] == 0f ? Float.POSITIVE_INFINITY
                    : (d[a] > 0 ? v[a] + 1f - o[a] : o[a] - v[a]) * tDelta[a];
        }
        float t = 0f;
        int[] n = {0, 0, 0};
        boolean wasInside = false;
        boolean waterStateKnown = false, insideWater = false;
        float entryCosTheta = 1f;
        for (int i = 0; i < 768 && t < len; i++) {
            boolean inside = inWindow(v[0], v[1], v[2]);
            if (!inside && wasInside) break;
            wasInside |= inside;
            float nextT = Math.min(tMax[0], Math.min(tMax[1], tMax[2]));
            boolean ends = (v[0] == v0[0] && v[1] == v0[1] && v[2] == v0[2])
                    || (v[0] == vEnd[0] && v[1] == vEnd[1] && v[2] == vEnd[2]);
            boolean waterVoxel = false;
            float waterHeight = 0f;
            int paletteId = 0;
            float opacity = 0f;
            if (inside) {
                int slot = slotOf(v[0], v[1], v[2]);
                if (slot >= 0) {
                    int k = kind(v[0], v[1], v[2], slot);
                    if (k == 1 && !ends) { out[0] = out[1] = out[2] = 0f; return; }
                    if (k == 3 && !ends) {
                        int[] hn = n.clone();
                        float th = partialHit(blockId(v[0], v[1], v[2]), o, d, v,
                                t, nextT, hn);
                        if (th >= 0f && th <= len) { out[0] = out[1] = out[2] = 0f; return; }
                    }
                    if (k == 2) {
                        int rawId = blockId(v[0], v[1], v[2]);
                        paletteId = rawId & 0xFFF;
                        int base = paletteId * 32;
                        opacity = palette.getFloat(base + 12);
                        waterVoxel = opacity < 0f;
                        if (waterVoxel) {
                            int q = (rawId >>> 12) & 15;
                            waterHeight = q == 0 ? 1f : q / 15f;
                        } else if (!ends) {
                            for (int channel = 0; channel < 3; channel++) {
                                float color = palette.getFloat(base + channel * 4);
                                out[channel] *= (1f - opacity) + color * opacity;
                            }
                        }
                    }
                }
            }
            float segmentEnd = Math.min(len, nextT);
            long fluidCorners = waterVoxel ? fluidCorners(v[0], v[1], v[2], paletteId) : 0L;
            float startX = o[0] + d[0] * t - v[0], startZ = o[2] + d[2] * t - v[2];
            float endX = o[0] + d[0] * segmentEnd - v[0], endZ = o[2] + d[2] * segmentEnd - v[2];
            double exactSurfaceT = waterVoxel
                    ? FluidSurface.intersectionT(fluidCorners, v[0], v[1], v[2],
                            o[0], o[1], o[2], d[0], d[1], d[2], t, segmentEnd)
                    : Double.NaN;
            float surfaceT = Double.isFinite(exactSurfaceT) ? (float) exactSurfaceT : Float.NaN;
            boolean waterStart = waterVoxel && o[1] + d[1] * (t + 1e-5f) < v[1]
                    + (float)FluidSurface.height(fluidCorners, startX + d[0] * 1e-5f, startZ + d[2] * 1e-5f);
            boolean waterEnd = waterVoxel && o[1] + d[1] * (segmentEnd - 1e-5f) < v[1]
                    + (float)FluidSurface.height(fluidCorners, endX - d[0] * 1e-5f, endZ - d[2] * 1e-5f);
            boolean firstWaterState = !waterStateKnown;
            if (firstWaterState) {
                float initialSurfaceY = v[1] + (float)FluidSurface.height(fluidCorners, startX, startZ);
                float initialY = o[1] + d[1] * t;
                insideWater = waterVoxel && (initialY < initialSurfaceY - 1e-5f
                        || (Math.abs(initialY - initialSurfaceY) <= 1e-5f && d[1] > 0f));
                waterStateKnown = true;
            }
            if (waterStart != insideWater) {
                float interfaceCosTheta = firstWaterState && waterVoxel && Float.isFinite(surfaceT)
                        ? (float)FluidSurface.incidenceCosine(fluidCorners,
                                o[0] + d[0] * surfaceT - v[0], o[2] + d[2] * surfaceT - v[2],
                                d[0], d[1], d[2]) : entryCosTheta;
                float interfaceTransmission = waterInterfaceTransmission(interfaceCosTheta, !insideWater);
                out[0] *= interfaceTransmission; out[1] *= interfaceTransmission; out[2] *= interfaceTransmission;
                insideWater = waterStart;
            }
            if (waterStart || waterEnd) {
                float segmentStart = t, absorptionEnd = segmentEnd;
                if (!waterStart && waterEnd && Float.isFinite(surfaceT)) segmentStart = Math.max(segmentStart, surfaceT);
                if (waterStart && !waterEnd && Float.isFinite(surfaceT)) absorptionEnd = Math.min(absorptionEnd, surfaceT);
                float segmentLength = Math.max(0f, absorptionEnd - segmentStart);
                if (segmentLength > 0f) for (int channel = 0; channel < 3; channel++) {
                    float sigma = palette.getFloat(paletteId * 32 + channel * 4);
                    if (Float.isFinite(sigma) && sigma > 0f)
                        out[channel] *= (float) Math.exp(-sigma * segmentLength);
                }
            }
            if (waterStart != waterEnd) {
                float interfaceCosTheta = Float.isFinite(surfaceT)
                        ? (float)FluidSurface.incidenceCosine(fluidCorners,
                                o[0] + d[0] * surfaceT - v[0], o[2] + d[2] * surfaceT - v[2],
                                d[0], d[1], d[2]) : entryCosTheta;
                float interfaceTransmission = waterInterfaceTransmission(interfaceCosTheta, !waterStart);
                out[0] *= interfaceTransmission; out[1] *= interfaceTransmission; out[2] *= interfaceTransmission;
                insideWater = waterEnd;
            }
            float tieEpsilon = Math.ulp(Math.abs(nextT));
            boolean crossX = tMax[0] <= nextT + tieEpsilon;
            boolean crossY = tMax[1] <= nextT + tieEpsilon;
            boolean crossZ = tMax[2] <= nextT + tieEpsilon;
            int crossingCount = (crossX ? 1 : 0) + (crossY ? 1 : 0) + (crossZ ? 1 : 0);
            if (crossingCount > 0) {
                float cosineNumerator = (crossX ? Math.abs(d[0]) : 0f)
                        + (crossY ? Math.abs(d[1]) : 0f) + (crossZ ? Math.abs(d[2]) : 0f);
                entryCosTheta = Math.min(1f, cosineNumerator / (float)Math.sqrt(crossingCount));
            }
            for (int axis = 0; axis < 3; axis++) {
                if ((axis == 0 && crossX) || (axis == 1 && crossY) || (axis == 2 && crossZ)) {
                    v[axis] += stp[axis]; tMax[axis] = (d[axis] > 0 ? v[axis] + 1f - o[axis] : o[axis] - v[axis]) * tDelta[axis];
                }
            }
            t = nextT;
        }
    }
}
