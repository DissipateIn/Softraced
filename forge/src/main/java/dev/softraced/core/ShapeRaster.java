package dev.softraced.core;

import java.util.List;

/** Turns a list of boxes (block-local 0..1 coordinates: x0,y0,z0,x1,y1,z1) into a 16^3 mask. */
public final class ShapeRaster {
    private ShapeRaster() {}

    public static int[] rasterize(List<double[]> boxes) {
        int[] mask = new int[ShapeTable.MASK_UINTS];
        for (int z = 0; z < 16; z++) for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            double cx = (x + 0.5) / 16, cy = (y + 0.5) / 16, cz = (z + 0.5) / 16;
            for (double[] b : boxes)
                if (cx >= b[0] && cx < b[3] && cy >= b[1] && cy < b[4] && cz >= b[2] && cz < b[5]) {
                    int bit = (z * 16 + y) * 16 + x;
                    mask[bit >> 5] |= 1 << (bit & 31);
                    break;
                }
        }
        return mask;
    }

    public static int popcount(int[] mask) { int n = 0; for (int m : mask) n += Integer.bitCount(m); return n; }
    public static boolean isFull(int[] mask) { return popcount(mask) == 4096; }
    public static boolean isEmpty(int[] mask) { return popcount(mask) == 0; }
}
