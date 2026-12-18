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
            td[a] = Math.abs(1f / d[a]) / 16f;
            tm[a] = tEnter + (d[a] > 0 ? c[a] + 1f - p[a] : p[a] - c[a]) * td[a];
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
        float[] d = {Math.abs(dx) < 1e-7f ? 1e-7f : dx, Math.abs(dy) < 1e-7f ? 1e-7f : dy, Math.abs(dz) < 1e-7f ? 1e-7f : dz};
        float[] o = {ox, oy, oz};
        int[] v = {(int) Math.floor(ox), (int) Math.floor(oy), (int) Math.floor(oz)};
        int[] stp = {d[0] > 0 ? 1 : -1, d[1] > 0 ? 1 : -1, d[2] > 0 ? 1 : -1};
        float[] tDelta = new float[3], tMax = new float[3];
        for (int a = 0; a < 3; a++) { tDelta[a] = Math.abs(1f / d[a]); tMax[a] = (d[a] > 0 ? v[a] + 1f - o[a] : o[a] - v[a]) * tDelta[a]; }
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

    /** Float transcription of srTransmittance over the packed SSBO buffers. */
    public void transmittance(ByteBuffer palette, float ax, float ay, float az, float bx, float by, float bz, float[] out) {
        out[0] = out[1] = out[2] = 1f;
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f) return;
        float[] d = {dx / len, dy / len, dz / len};
        for (int a = 0; a < 3; a++) if (Math.abs(d[a]) < 1e-7f) d[a] = 1e-7f;
        int[] v = {(int) Math.floor(ax), (int) Math.floor(ay), (int) Math.floor(az)};
        int[] v0 = v.clone();
        int[] vEnd = {(int) Math.floor(bx), (int) Math.floor(by), (int) Math.floor(bz)};
        int[] stp = {d[0] > 0 ? 1 : -1, d[1] > 0 ? 1 : -1, d[2] > 0 ? 1 : -1};
        float[] o = {ax, ay, az}, tDelta = new float[3], tMax = new float[3];
        for (int a = 0; a < 3; a++) {
            tDelta[a] = Math.abs(1f / d[a]);
            tMax[a] = (d[a] > 0 ? v[a] + 1f - o[a] : o[a] - v[a]) * tDelta[a];
        }
        float t = 0f;
        int[] n = {0, 0, 0};
        boolean wasInside = false;
        for (int i = 0; i < 768 && t <= len; i++) {
            boolean inside = inWindow(v[0], v[1], v[2]);
            if (!inside && wasInside) break;
            wasInside |= inside;
            float nextT = Math.min(tMax[0], Math.min(tMax[1], tMax[2]));
            float tieEpsilon = Math.ulp(Math.abs(nextT));
            boolean[] crossed = {tMax[0] <= nextT + tieEpsilon, tMax[1] <= nextT + tieEpsilon, tMax[2] <= nextT + tieEpsilon};
            if (inside && !(v[0] == v0[0] && v[1] == v0[1] && v[2] == v0[2])
                    && !(v[0] == vEnd[0] && v[1] == vEnd[1] && v[2] == vEnd[2])) {
                int slot = slotOf(v[0], v[1], v[2]);
                if (slot < 0) {
                    int brickX = v[0] >> 3, brickY = v[1] >> 3, brickZ = v[2] >> 3;
                    do {
                        t = nextT;
                        n[0] = n[1] = n[2] = 0;
                        for (int axis = 0; axis < 3; axis++) if (crossed[axis]) {
                            v[axis] += stp[axis]; tMax[axis] = (d[axis] > 0 ? v[axis] + 1f - o[axis] : o[axis] - v[axis]) * tDelta[axis]; n[axis] = -stp[axis];
                        }
                        i++;
                        if (t > len) return;
                        nextT = Math.min(tMax[0], Math.min(tMax[1], tMax[2]));
                        tieEpsilon = Math.ulp(Math.abs(nextT));
                        crossed[0] = tMax[0] <= nextT + tieEpsilon;
                        crossed[1] = tMax[1] <= nextT + tieEpsilon;
                        crossed[2] = tMax[2] <= nextT + tieEpsilon;
                    } while ((v[0] >> 3) == brickX && (v[1] >> 3) == brickY && (v[2] >> 3) == brickZ && i < 768);
                    continue;
                }
                int k = kind(v[0], v[1], v[2], slot);
                if (k == 1) { out[0] = out[1] = out[2] = 0f; return; }
                if (k == 3) {
                    int[] hn = n.clone();
                    float th = partialHit(blockId(v[0], v[1], v[2]), o, d, v, t, nextT, hn);
                    if (th >= 0f && th <= len) { out[0] = out[1] = out[2] = 0f; return; }
                }
                if (k == 2) {
                    int id = blockId(v[0], v[1], v[2]) & 0xFFF;
                    int base = id * 32;
                    for (int c = 0; c < 3; c++) {
                        float color = palette.getFloat(base + c * 4);
                        float opacity = palette.getFloat(base + 12);
                        out[c] *= (1f - opacity) + color * opacity;
                    }
                }
            }
            t = nextT;
            n[0] = n[1] = n[2] = 0;
            for (int axis = 0; axis < 3; axis++) if (crossed[axis]) {
                v[axis] += stp[axis]; tMax[axis] = (d[axis] > 0 ? v[axis] + 1f - o[axis] : o[axis] - v[axis]) * tDelta[axis]; n[axis] = -stp[axis];
            }
        }
    }
}
