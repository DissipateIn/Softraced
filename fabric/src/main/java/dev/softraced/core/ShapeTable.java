package dev.softraced.core;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * "3D blocks": sub-block collision shapes as 16x16x16 bit masks (stairs, slabs, fences, torches, MagicaVoxel models...).
 * Shape id 0 = none. Each shape is STRIDE uints: [0] = palette id used for GI shading, [1..3] reserved, [4..131] = 4096 mask bits
 * (bit index = (z*16+y)*16+x). Maps 1:1 onto SSBO 3.
 */
public final class ShapeTable {
    public static final int MAX_SHAPES = 256, STRIDE = 132, MASK_UINTS = 128, RES = 16;

    private final int[] data = new int[MAX_SHAPES * STRIDE];
    private final Map<String, Integer> dedupe = new HashMap<>();
    private int count = 1;
    private long version;
    private long droppedRegistrations;

    public int count() { return count; }
    public long version() { return version; }
    public long droppedRegistrations() { return droppedRegistrations; }
    public int[] raw() { return data; }

    /** @return shape id (1..255), or 0 if the table is full. Identical (palette, mask) pairs share one id. */
    public int register(int paletteId, int[] mask) {
        if (mask.length != MASK_UINTS) throw new IllegalArgumentException("mask must have " + MASK_UINTS + " ints");
        String key = paletteId + "/" + Arrays.hashCode(mask) + "/" + Arrays.toString(mask);
        Integer have = dedupe.get(key);
        if (have != null) return have;
        if (count >= MAX_SHAPES) { droppedRegistrations++; return 0; }
        int id = count++;
        data[id * STRIDE] = paletteId;
        System.arraycopy(mask, 0, data, id * STRIDE + 4, MASK_UINTS);
        dedupe.put(key, id);
        version++;
        return id;
    }

    public boolean bit(int shape, int cx, int cy, int cz) {
        if (cx < 0 || cy < 0 || cz < 0 || cx >= RES || cy >= RES || cz >= RES) return false;
        int bit = (cz * RES + cy) * RES + cx;
        return (data[shape * STRIDE + 4 + (bit >> 5)] >>> (bit & 31) & 1) != 0;
    }

    public int paletteId(int shape) { return data[shape * STRIDE]; }

    public void clear() { Arrays.fill(data, 0); dedupe.clear(); count = 1; version++; }
}
