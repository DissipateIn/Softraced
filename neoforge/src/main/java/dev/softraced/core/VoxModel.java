package dev.softraced.core;

import java.util.ArrayList;
import java.util.List;

/** A MagicaVoxel model: sizes, voxels (x,y,z,paletteIndex 1..255) and a 256-entry RGBA palette (0xAABBGGRR as stored in .vox). */
public final class VoxModel {
    public int sizeX, sizeY, sizeZ;
    public final List<int[]> voxels = new ArrayList<>();         // {x, y, z, colorIndex}
    public int[] palette = defaultPalette();

    static int[] defaultPalette() { int[] p = new int[256]; for (int i = 0; i < 256; i++) p[i] = 0xFF000000 | (i * 0x010101); return p; }

    /**
     * Converts to a 16^3 shape mask for a block. MagicaVoxel is Z-up: vox (x, y, z) -> block (x, z, 15 - y), i.e. vox Z becomes
     * Minecraft Y. Models larger than 16 on any axis are rejected (like 3D-block models of Photonics: 16x16x16 max).
     * @param avgColor out: average linear-ish sRGB colour (0..1) for GI shading
     */
    public int[] toMask(float[] avgColor) {
        if (sizeX > 16 || sizeY > 16 || sizeZ > 16) throw new IllegalArgumentException("model is " + sizeX + "x" + sizeY + "x" + sizeZ + ", max is 16x16x16");
        int[] mask = new int[ShapeTable.MASK_UINTS];
        double r = 0, g = 0, b = 0; int n = 0;
        for (int[] v : voxels) {
            int bx = v[0], by = v[2], bz = 15 - v[1];
            if (bx < 0 || by < 0 || bz < 0 || bx > 15 || by > 15 || bz > 15) continue;
            int bit = (bz * 16 + by) * 16 + bx;
            mask[bit >> 5] |= 1 << (bit & 31);
            int c = palette[Math.max(0, Math.min(255, v[3] - 1))];     // palette index i is stored at slot i-1
            r += (c & 255) / 255.0; g += ((c >> 8) & 255) / 255.0; b += ((c >> 16) & 255) / 255.0; n++;
        }
        if (avgColor != null && n > 0) { avgColor[0] = (float) (r / n); avgColor[1] = (float) (g / n); avgColor[2] = (float) (b / n); }
        return mask;
    }

    /** Largest supported model: 2x2x2 blocks (32 voxels per axis). */
    public static final int MAX_SIZE = 32;

    /** Number of blocks the model spans along X / Y(height) / Z, as {cx, cy, cz} (1..2). Models extend towards +X, +Y and +Z from the placed block. */
    public int[] cellCounts() {
        if (sizeX > MAX_SIZE || sizeY > MAX_SIZE || sizeZ > MAX_SIZE) throw new IllegalArgumentException("model is " + sizeX + "x" + sizeY + "x" + sizeZ + ", max is 32x32x32");
        return new int[]{Math.max(1, (sizeX + 15) / 16), Math.max(1, (sizeZ + 15) / 16), Math.max(1, (sizeY + 15) / 16)};
    }

    /**
     * Multi-block version of {@link #toMask}: one 16^3 mask per block cell, index (iz * cy + iy) * cx + ix with cell (0,0,0) = the placed block.
     * Same orientation as toMask (vox Z up -> block Y, vox Y -> block Z reversed within the model's depth).
     */
    public int[][] toCells(float[] avgColor) {
        int[] c = cellCounts();
        int cx = c[0], cy = c[1], cz = c[2];
        int[][] cells = new int[cx * cy * cz][ShapeTable.MASK_UINTS];
        double r = 0, g = 0, b = 0; int n = 0;
        for (int[] v : voxels) {
            int bx = v[0], by = v[2], bz = cz * 16 - 1 - v[1];
            if (bx < 0 || by < 0 || bz < 0 || bx >= cx * 16 || by >= cy * 16 || bz >= cz * 16) continue;
            int cell = ((bz >> 4) * cy + (by >> 4)) * cx + (bx >> 4);
            int bit = (((bz & 15) * 16) + (by & 15)) * 16 + (bx & 15);
            cells[cell][bit >> 5] |= 1 << (bit & 31);
            int col = palette[Math.max(0, Math.min(255, v[3] - 1))];
            r += (col & 255) / 255.0; g += ((col >> 8) & 255) / 255.0; b += ((col >> 16) & 255) / 255.0; n++;
        }
        if (avgColor != null && n > 0) { avgColor[0] = (float) (r / n); avgColor[1] = (float) (g / n); avgColor[2] = (float) (b / n); }
        return cells;
    }
}
