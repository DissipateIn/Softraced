package dev.softraced.core;

/**
 * Flow-aware bilinear top surface reconstructed from the quantized heights of
 * adjacent same-fluid voxels. Corner data is packed into a long to avoid
 * allocating per-ray arrays or objects.
 */
public final class FluidSurface {
    private FluidSurface() {}

    public static long corners(VoxelGrid grid, float[] palette, int x, int y, int z, int fluidId) {
        double h00 = corner(grid, palette, x, y, z, fluidId, 0, 0);
        double h10 = corner(grid, palette, x, y, z, fluidId, 1, 0);
        double h01 = corner(grid, palette, x, y, z, fluidId, 0, 1);
        double h11 = corner(grid, palette, x, y, z, fluidId, 1, 1);
        return quantize(h00) | (quantize(h10) << 16) | (quantize(h01) << 32) | (quantize(h11) << 48);
    }

    private static double corner(VoxelGrid grid, float[] palette, int x, int y, int z,
                                 int fluidId, int cornerX, int cornerZ) {
        double sum = 0.0;
        int count = 0;
        for (int dz = cornerZ - 1; dz <= cornerZ; dz++) {
            for (int dx = cornerX - 1; dx <= cornerX; dx++) {
                int nx = x + dx, nz = z + dz;
                if (!sameFluid(grid, palette, nx, y, nz, fluidId)) continue;
                if (sameFluid(grid, palette, nx, y + 1, nz, fluidId)) return 1.0;
                double height = grid.fluidHeightAt(nx, y, nz);
                if (height >= 0.8) return 1.0;
                sum += height;
                count++;
            }
        }
        return count == 0 ? grid.fluidHeightAt(x, y, z) : sum / count;
    }

    private static boolean sameFluid(VoxelGrid grid, float[] palette, int x, int y, int z, int fluidId) {
        if (!grid.contains(x, y, z) || grid.kindAt(x, y, z) != VoxelGrid.TRANSLUCENT) return false;
        int id = grid.blockId(x, y, z) & 0xFFF;
        return id == fluidId && id * 4 + 3 < palette.length && palette[id * 4 + 3] < 0f;
    }

    private static long quantize(double height) {
        return Math.max(0L, Math.min(65535L, Math.round(height * 65535.0)));
    }

    public static double corner(long packed, int index) {
        return ((packed >>> (index * 16)) & 0xFFFFL) / 65535.0;
    }

    public static double height(long packed, double x, double z) {
        double h00 = corner(packed, 0), h10 = corner(packed, 1);
        double h01 = corner(packed, 2), h11 = corner(packed, 3);
        double u = clamp(x), v = clamp(z);
        return (h00 * (1.0 - u) + h10 * u) * (1.0 - v)
                + (h01 * (1.0 - u) + h11 * u) * v;
    }

    public static double slopeX(long packed, double z) {
        double h00 = corner(packed, 0), h10 = corner(packed, 1);
        double h01 = corner(packed, 2), h11 = corner(packed, 3);
        double v = clamp(z);
        return (h10 - h00) * (1.0 - v) + (h11 - h01) * v;
    }

    public static double slopeZ(long packed, double x) {
        double h00 = corner(packed, 0), h10 = corner(packed, 1);
        double h01 = corner(packed, 2), h11 = corner(packed, 3);
        double u = clamp(x);
        return (h01 - h00) * (1.0 - u) + (h11 - h10) * u;
    }

    /** Returns the normalized cosine between a ray and the local surface normal. */
    public static double incidenceCosine(long packed, double x, double z, double dx, double dy, double dz) {
        double nx = -slopeX(packed, z), ny = 1.0, nz = -slopeZ(packed, x);
        double invLength = 1.0 / Math.sqrt(nx * nx + ny * ny + nz * nz);
        return Math.min(1.0, Math.abs((nx * dx + ny * dy + nz * dz) * invLength));
    }

    /**
     * Intersects a normalized ray with the bilinear surface. Returns NaN when
     * no root lies in [minT,maxT]. The quadratic is solved analytically.
     */
    public static double intersectionT(long packed, int cellX, int cellY, int cellZ,
                                        double ox, double oy, double oz,
                                        double dx, double dy, double dz,
                                        double minT, double maxT) {
        double h00 = corner(packed, 0), h10 = corner(packed, 1);
        double h01 = corner(packed, 2), h11 = corner(packed, 3);
        double ax = h10 - h00, az = h01 - h00;
        double axz = h11 - h10 - h01 + h00;
        double x0 = ox - cellX, z0 = oz - cellZ;
        double a = -axz * dx * dz;
        double b = dy - ax * dx - az * dz - axz * (x0 * dz + z0 * dx);
        double c = oy - cellY - h00 - ax * x0 - az * z0 - axz * x0 * z0;
        double best = Double.NaN;
        if (Math.abs(a) < 1e-12) {
            if (Math.abs(b) < 1e-12) return best;
            double root = -c / b;
            return root >= minT - 1e-7 && root <= maxT + 1e-7 ? root : best;
        }
        double discriminant = b * b - 4.0 * a * c;
        if (discriminant < 0.0) return best;
        double sqrt = Math.sqrt(Math.max(0.0, discriminant));
        double q = -0.5 * (b + Math.copySign(sqrt, b));
        double r0 = q == 0.0 ? -b / (2.0 * a) : q / a;
        double r1 = q == 0.0 ? r0 : c / q;
        if (r0 >= minT - 1e-7 && r0 <= maxT + 1e-7) best = r0;
        if (r1 >= minT - 1e-7 && r1 <= maxT + 1e-7 && (!Double.isFinite(best) || r1 < best)) best = r1;
        return best;
    }

    private static double clamp(double value) { return Math.max(0.0, Math.min(1.0, value)); }
}
