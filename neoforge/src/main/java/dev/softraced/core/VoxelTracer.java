package dev.softraced.core;

/**
 * CPU reference for the voxel traversal in sr_trace.glsl (Amanatides & Woo DDA over blocks; blocks of kind PARTIAL are traversed
 * again on their 16^3 sub-grid - the "3D blocks" feature). The GPU version additionally skips empty bricks, which must not
 * change results. Used by tests and CPU-side queries; the GLSL must stay behaviour-identical (PackedTracerMirror checks that).
 */
public final class VoxelTracer {
    public static final class Hit {
        public boolean hit;
        public int x, y, z;          // world voxel (block) coordinates
        public int nx, ny, nz;       // face normal of the entered face (points back toward the origin)
        public double t;             // distance along the ray (direction should be unit length)
    }

    private VoxelTracer() {}

    /**
     * First solid sub-voxel of shape {@code shape} inside block (vx,vy,vz) for the ray part [tEnter, tExit].
     * @param n in: normal of the face the ray entered the block through; out: normal of the face of the hit sub-voxel.
     * @return hit distance, or -1.
     */
    public static double partialHit(ShapeTable st, int shape, double ox, double oy, double oz, double dx, double dy, double dz,
                                    int vx, int vy, int vz, double tEnter, double tExit, int[] n) {
        double px = clamp((ox + dx * tEnter - vx) * 16, 0, 15.999999), py = clamp((oy + dy * tEnter - vy) * 16, 0, 15.999999), pz = clamp((oz + dz * tEnter - vz) * 16, 0, 15.999999);
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py), cz = (int) Math.floor(pz);
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double inf = Double.POSITIVE_INFINITY;
        double tdx = dx == 0 ? inf : Math.abs(1.0 / dx) / 16, tdy = dy == 0 ? inf : Math.abs(1.0 / dy) / 16, tdz = dz == 0 ? inf : Math.abs(1.0 / dz) / 16;
        double tx = dx == 0 ? inf : tEnter + (dx > 0 ? cx + 1 - px : px - cx) * tdx;
        double ty = dy == 0 ? inf : tEnter + (dy > 0 ? cy + 1 - py : py - cy) * tdy;
        double tz = dz == 0 ? inf : tEnter + (dz > 0 ? cz + 1 - pz : pz - cz) * tdz;
        double t = tEnter;
        for (int i = 0; i < 64; i++) {
            if (st.bit(shape, cx, cy, cz)) return t;
            double nextT = Math.min(tx, Math.min(ty, tz));
            double tieEpsilon = Math.ulp((float) Math.abs(nextT));
            boolean crossX = tx <= nextT + tieEpsilon;
            boolean crossY = ty <= nextT + tieEpsilon;
            boolean crossZ = tz <= nextT + tieEpsilon;
            t = nextT;
            n[0] = n[1] = n[2] = 0;
            if (crossX) { cx += sx; tx = (vx + (dx > 0 ? cx + 1 : cx) / 16.0 - ox) / dx; n[0] = -sx; }
            if (crossY) { cy += sy; ty = (vy + (dy > 0 ? cy + 1 : cy) / 16.0 - oy) / dy; n[1] = -sy; }
            if (crossZ) { cz += sz; tz = (vz + (dz > 0 ? cz + 1 : cz) / 16.0 - oz) / dz; n[2] = -sz; }
            if (t > tExit || cx < 0 || cy < 0 || cz < 0 || cx >= 16 || cy >= 16 || cz >= 16) return -1;
        }
        return -1;
    }

    private static double clamp(double v, double lo, double hi) { return v < lo ? lo : Math.min(v, hi); }

    public static Hit trace(VoxelGrid g, double ox, double oy, double oz,
                            double dx, double dy, double dz, double maxT) {
        Hit h = new Hit();
        int x = (int) Math.floor(ox), y = (int) Math.floor(oy), z = (int) Math.floor(oz);
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double inf = Double.POSITIVE_INFINITY;
        double tdx = dx == 0 ? inf : Math.abs(1.0 / dx);
        double tdy = dy == 0 ? inf : Math.abs(1.0 / dy);
        double tdz = dz == 0 ? inf : Math.abs(1.0 / dz);
        double tx = dx == 0 ? inf : ((dx > 0 ? x + 1 - ox : ox - x)) * tdx;
        double ty = dy == 0 ? inf : ((dy > 0 ? y + 1 - oy : oy - y)) * tdy;
        double tz = dz == 0 ? inf : ((dz > 0 ? z + 1 - oz : oz - z)) * tdz;
        double t = 0;
        int[] n = {0, 0, 0};

        while (t <= maxT) {
            if (!g.contains(x, y, z)) {
                if (t > 0) return h;                                   // left the window
            } else {
                int k = g.kindAt(x, y, z);
                if (k == VoxelGrid.OPAQUE) {
                    h.hit = true; h.x = x; h.y = y; h.z = z; h.nx = n[0]; h.ny = n[1]; h.nz = n[2]; h.t = t;   // t == 0: started inside
                    return h;
                } else if (k == VoxelGrid.PARTIAL) {
                    int[] hn = {n[0], n[1], n[2]};
                    double th = partialHit(g.shapes, g.blockId(x, y, z), ox, oy, oz, dx, dy, dz, x, y, z, t, Math.min(Math.min(tx, ty), tz), hn);
                    if (th >= 0 && th <= maxT) {
                        h.hit = true; h.x = x; h.y = y; h.z = z; h.nx = hn[0]; h.ny = hn[1]; h.nz = hn[2]; h.t = th;
                        return h;
                    }
                }
            }
            double nextT = Math.min(tx, Math.min(ty, tz));
            double tieEpsilon = Math.ulp((float) Math.abs(nextT));
            boolean crossX = tx <= nextT + tieEpsilon;
            boolean crossY = ty <= nextT + tieEpsilon;
            boolean crossZ = tz <= nextT + tieEpsilon;
            t = nextT;
            n[0] = n[1] = n[2] = 0;
            if (crossX) { x += sx; tx = ((dx > 0 ? x + 1 - ox : ox - x)) * tdx; n[0] = -sx; }
            if (crossY) { y += sy; ty = ((dy > 0 ? y + 1 - oy : oy - y)) * tdy; n[1] = -sy; }
            if (crossZ) { z += sz; tz = ((dz > 0 ? z + 1 - oz : oz - z)) * tdz; n[2] = -sz; }
        }
        return h;
    }

    /** True if nothing solid lies between a and b (a hit inside the target's own block does not block). */
    public static boolean visible(VoxelGrid g, double ax, double ay, double az,
                                  double bx, double by, double bz) {
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return true;
        Hit h = trace(g, ax, ay, az, dx / len, dy / len, dz / len, len);
        if (!h.hit) return true;
        int tx = (int) Math.floor(bx), ty = (int) Math.floor(by), tz = (int) Math.floor(bz);
        return h.x == tx && h.y == ty && h.z == tz;
    }

    /**
     * Light transmittance between a and b: product of tints of translucent blocks crossed, 0 if an opaque block (or a
     * partial block's solid part) is crossed. palette = 4 floats (r,g,b,opacity) per block id. The blocks containing a and b are
     * ignored. out[0..2] receives rgb.
     */
    public static final int TRANSPARENCY_OPAQUE = 0;
    public static final int TRANSPARENCY_PER_BLOCK = 1;
    public static final int TRANSPARENCY_PER_VOXEL = 2;

    /** Backwards-compatible default: tint every translucent block crossed. */
    public static void transmittance(VoxelGrid g, float[] palette, double ax, double ay, double az,
                                     double bx, double by, double bz, float[] out) {
        transmittance(g, palette, ax, ay, az, bx, by, bz, TRANSPARENCY_PER_VOXEL, out);
    }

    /**
     * Mode 0 treats translucent blocks as opaque; mode 1 applies only the first translucent-block tint
     * along the ray; mode 2 applies every tint. The per-block mode is a low-cost first-boundary
     * approximation because the current grid stores one material entry per Minecraft block.
     */
    public static void transmittance(VoxelGrid g, float[] palette, double ax, double ay, double az,
                                     double bx, double by, double bz, int mode, float[] out) {
        if (mode < TRANSPARENCY_OPAQUE || mode > TRANSPARENCY_PER_VOXEL)
            throw new IllegalArgumentException("Unknown transparency mode: " + mode);
        out[0] = out[1] = out[2] = 1f;
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return;
        dx /= len; dy /= len; dz /= len;
        int sx0 = (int) Math.floor(ax), sy0 = (int) Math.floor(ay), sz0 = (int) Math.floor(az);
        int tx = (int) Math.floor(bx), ty = (int) Math.floor(by), tz = (int) Math.floor(bz);
        int x = sx0, y = sy0, z = sz0;
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double inf = Double.POSITIVE_INFINITY;
        double tdx = dx == 0 ? inf : Math.abs(1.0 / dx), tdy = dy == 0 ? inf : Math.abs(1.0 / dy), tdz = dz == 0 ? inf : Math.abs(1.0 / dz);
        double tmx = dx == 0 ? inf : ((dx > 0 ? x + 1 - ax : ax - x)) * tdx;
        double tmy = dy == 0 ? inf : ((dy > 0 ? y + 1 - ay : ay - y)) * tdy;
        double tmz = dz == 0 ? inf : ((dz > 0 ? z + 1 - az : az - z)) * tdz;
        double t = 0;
        int[] n = {0, 0, 0};
        boolean translucentSeen = false;
        while (t <= len) {
            boolean ends = (x == sx0 && y == sy0 && z == sz0) || (x == tx && y == ty && z == tz);
            if (!ends) {
                int k = g.kindAt(x, y, z);
                if (k == VoxelGrid.OPAQUE) { out[0] = out[1] = out[2] = 0f; return; }
                if (k == VoxelGrid.PARTIAL) {
                    double th = partialHit(g.shapes, g.blockId(x, y, z), ax, ay, az, dx, dy, dz, x, y, z, t, Math.min(Math.min(tmx, tmy), tmz), n);
                    if (th >= 0 && th <= len) { out[0] = out[1] = out[2] = 0f; return; }
                }
                if (k == VoxelGrid.TRANSLUCENT) {
                    if (mode == TRANSPARENCY_OPAQUE) { out[0] = out[1] = out[2] = 0f; return; }
                    if (mode != TRANSPARENCY_PER_BLOCK || !translucentSeen) {
                        int id = g.blockId(x, y, z) & 0xFFF;
                        float a = palette[id * 4 + 3];
                        for (int c = 0; c < 3; c++) out[c] *= (1f - a) + palette[id * 4 + c] * a;
                        translucentSeen = true;
                    }
                }
            }
            double nextT = Math.min(tmx, Math.min(tmy, tmz));
            double tieEpsilon = Math.ulp((float) Math.abs(nextT));
            boolean crossX = tmx <= nextT + tieEpsilon;
            boolean crossY = tmy <= nextT + tieEpsilon;
            boolean crossZ = tmz <= nextT + tieEpsilon;
            t = nextT;
            if (crossX) { x += sx; tmx = ((dx > 0 ? x + 1 - ax : ax - x)) * tdx; }
            if (crossY) { y += sy; tmy = ((dy > 0 ? y + 1 - ay : ay - y)) * tdy; }
            if (crossZ) { z += sz; tmz = ((dz > 0 ? z + 1 - az : az - z)) * tdz; }
        }
    }
}
