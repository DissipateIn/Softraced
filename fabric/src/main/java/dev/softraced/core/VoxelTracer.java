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
    /** Snell refraction; interface normal points back into the incident medium. Null means total internal reflection. */
    static float[] waterRefractDirection(double dx, double dy, double dz,
                                         double nx, double ny, double nz, boolean enteringWater) {
        double dl = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (!(dl > 1e-12) || !(nl > 1e-12)) return null;
        dx /= dl; dy /= dl; dz /= dl;
        nx /= nl; ny /= nl; nz /= nl;
        double cosI = Math.max(0.0, Math.min(1.0, -(dx * nx + dy * ny + dz * nz)));
        double eta = enteringWater ? 1.0 / 1.333 : 1.333;
        double k = 1.0 - eta * eta * (1.0 - cosI * cosI);
        if (k < 0.0) return null;
        double scale = eta * cosI - Math.sqrt(Math.max(0.0, k));
        double rx = eta * dx + scale * nx;
        double ry = eta * dy + scale * ny;
        double rz = eta * dz + scale * nz;
        double rl = Math.sqrt(rx * rx + ry * ry + rz * rz);
        return rl > 1e-12 ? new float[]{(float)(rx / rl), (float)(ry / rl), (float)(rz / rl)} : null;
    }

    static float waterInterfaceReflectance(double cosTheta, boolean enteringWater) {
        double cosI = Math.max(0.0, Math.min(1.0, cosTheta));
        double n1 = enteringWater ? 1.0 : 1.333;
        double n2 = enteringWater ? 1.333 : 1.0;
        double eta = n1 / n2;
        double sinT2 = eta * eta * Math.max(0.0, 1.0 - cosI * cosI);
        if (sinT2 >= 1.0) return 1f; // total internal reflection (water -> air)
        double cosT = Math.sqrt(Math.max(0.0, 1.0 - sinT2));
        double rs = (n1 * cosI - n2 * cosT) / (n1 * cosI + n2 * cosT);
        double rp = (n2 * cosI - n1 * cosT) / (n2 * cosI + n1 * cosT);
        return (float) (0.5 * (rs * rs + rp * rp));
    }

    private static float waterInterfaceTransmission(double cosTheta, boolean enteringWater) {
        return 1f - waterInterfaceReflectance(cosTheta, enteringWater);
    }

    public static final int TRANSPARENCY_OPAQUE = 0;
    public static final int TRANSPARENCY_PER_BLOCK = 1;
    public static final int TRANSPARENCY_PER_VOXEL = 2;

    /** Backwards-compatible default: tint every translucent block crossed. */
    public static void transmittance(VoxelGrid g, float[] palette, double ax, double ay, double az,
                                     double bx, double by, double bz, float[] out) {
        transmittance(g, palette, ax, ay, az, bx, by, bz, TRANSPARENCY_PER_VOXEL, out);
    }

    /**
     * Mode 0 treats translucent blocks as opaque; mode 1 applies only the first glass-like tint
     * along the ray; mode 2 applies every glass-like tint. Water is integrated separately as a
     * continuous Beer-Lambert medium in every non-opaque mode, using the actual in-voxel path length.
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
        final double eps = 1e-5; // Match packed mirror and GLSL surface classification tolerance.
        int sourceId = g.blockId(sx0, sy0, sz0) & 0xFFF;
        boolean sourceWater = g.kindAt(sx0, sy0, sz0) == VoxelGrid.TRANSLUCENT
                && palette[sourceId * 4 + 3] < 0f;
        long sourceFluidCorners = sourceWater ? FluidSurface.corners(g, sx0, sy0, sz0, sourceId) : 0L;
        double sourceSurfaceY = sy0 + FluidSurface.height(sourceFluidCorners,
                ax - sx0, az - sz0);
        double sourceSurfaceAheadY = sy0 + FluidSurface.height(sourceFluidCorners,
                ax - sx0 + dx * eps, az - sz0 + dz * eps);
        double sourceRaySurfaceDelta = dy * eps - (sourceSurfaceAheadY - sourceSurfaceY);
        boolean startsOnFluidSurface = sourceWater && Math.abs(ay - sourceSurfaceY) <= eps;
        boolean insideWater = sourceWater && (ay < sourceSurfaceY - eps
                || (startsOnFluidSurface && sourceRaySurfaceDelta > 0.0));
        double entryCosTheta = 1.0;
        while (t < len) {
            double nextT = Math.min(tmx, Math.min(tmy, tmz));
            boolean ends = (x == sx0 && y == sy0 && z == sz0) || (x == tx && y == ty && z == tz);
            int k = g.kindAt(x, y, z);
            int id = g.blockId(x, y, z) & 0xFFF;
            boolean waterVoxel = k == VoxelGrid.TRANSLUCENT && palette[id * 4 + 3] < 0f;
            double segmentEnd = Math.min(len, nextT);
            long fluidCorners = waterVoxel ? FluidSurface.corners(g, x, y, z, id) : 0L;
            double startX = ax + dx * t - x, startZ = az + dz * t - z;
            double endX = ax + dx * segmentEnd - x, endZ = az + dz * segmentEnd - z;
            double surfaceT = waterVoxel
                    ? FluidSurface.intersectionT(fluidCorners, x, y, z, ax, ay, az, dx, dy, dz, t, segmentEnd)
                    : Double.NaN;
            boolean waterStart = waterVoxel && ay + dy * (t + eps) < y
                    + FluidSurface.height(fluidCorners, startX + dx * eps, startZ + dz * eps);
            boolean waterEnd = waterVoxel && ay + dy * (segmentEnd - eps) < y
                    + FluidSurface.height(fluidCorners, endX - dx * eps, endZ - dz * eps);
            if (waterStart != insideWater) {
                double interfaceCosTheta = x == sx0 && y == sy0 && z == sz0
                        && waterVoxel && Double.isFinite(surfaceT)
                        ? FluidSurface.incidenceCosine(fluidCorners,
                                ax + dx * surfaceT - x, az + dz * surfaceT - z, dx, dy, dz)
                        : entryCosTheta;
                float interfaceTransmission = waterInterfaceTransmission(interfaceCosTheta, !insideWater);
                out[0] *= interfaceTransmission;
                out[1] *= interfaceTransmission;
                out[2] *= interfaceTransmission;
                insideWater = waterStart;
            }
            if (waterStart || waterEnd) {
                if (mode == TRANSPARENCY_OPAQUE) { out[0] = out[1] = out[2] = 0f; return; }
                double segmentStart = t;
                double absorptionEnd = segmentEnd;
                if (!waterStart && waterEnd && Double.isFinite(surfaceT)) segmentStart = Math.max(segmentStart, surfaceT);
                if (waterStart && !waterEnd && Double.isFinite(surfaceT)) absorptionEnd = Math.min(absorptionEnd, surfaceT);
                double segmentLength = Math.max(0.0, absorptionEnd - segmentStart);
                if (segmentLength > 0.0) for (int c = 0; c < 3; c++) {
                    float sigma = palette[id * 4 + c];
                    if (Float.isFinite(sigma) && sigma > 0f)
                        out[c] *= (float) Math.exp(-sigma * segmentLength);
                }
            }
            if (waterStart != waterEnd) {
                double interfaceCosTheta = Double.isFinite(surfaceT)
                        ? FluidSurface.incidenceCosine(fluidCorners, ax + dx * surfaceT - x,
                                az + dz * surfaceT - z, dx, dy, dz)
                        : entryCosTheta;
                float interfaceTransmission = waterInterfaceTransmission(interfaceCosTheta, !waterStart);
                out[0] *= interfaceTransmission;
                out[1] *= interfaceTransmission;
                out[2] *= interfaceTransmission;
                insideWater = waterEnd;
            } else if (!waterVoxel && !ends) {
                if (k == VoxelGrid.OPAQUE) { out[0] = out[1] = out[2] = 0f; return; }
                if (k == VoxelGrid.PARTIAL) {
                    double th = partialHit(g.shapes, g.blockId(x, y, z), ax, ay, az, dx, dy, dz, x, y, z, t, nextT, n);
                    if (th >= 0 && th <= len) { out[0] = out[1] = out[2] = 0f; return; }
                }
                if (k == VoxelGrid.TRANSLUCENT) {
                    if (mode == TRANSPARENCY_OPAQUE) { out[0] = out[1] = out[2] = 0f; return; }
                    if (mode != TRANSPARENCY_PER_BLOCK || !translucentSeen) {
                        float a = palette[id * 4 + 3];
                        for (int channel = 0; channel < 3; channel++)
                            out[channel] *= (1f - a) + palette[id * 4 + channel] * a;
                        translucentSeen = true;
                    }
                }
            }
            double tieEpsilon = Math.ulp((float) Math.abs(nextT));
            boolean crossX = tmx <= nextT + tieEpsilon;
            boolean crossY = tmy <= nextT + tieEpsilon;
            boolean crossZ = tmz <= nextT + tieEpsilon;
            int crossingCount = (crossX ? 1 : 0) + (crossY ? 1 : 0) + (crossZ ? 1 : 0);
            if (crossingCount > 0) {
                double cosineNumerator = (crossX ? Math.abs(dx) : 0.0)
                        + (crossY ? Math.abs(dy) : 0.0) + (crossZ ? Math.abs(dz) : 0.0);
                entryCosTheta = Math.min(1.0, cosineNumerator / Math.sqrt(crossingCount));
            }
            t = nextT;
            if (crossX) { x += sx; tmx = ((dx > 0 ? x + 1 - ax : ax - x)) * tdx; }
            if (crossY) { y += sy; tmy = ((dy > 0 ? y + 1 - ay : ay - y)) * tdy; }
            if (crossZ) { z += sz; tmz = ((dz > 0 ? z + 1 - az : az - z)) * tdz; }
        }
    }
}
