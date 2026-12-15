package dev.softraced.core;

import java.util.List;

/**
 * Everything Softraced needs to know about one block state - the only thing the Minecraft-specific glue has to fill in.
 * @param key        "namespace:block"
 * @param stateKey   "namespace:block[prop=value,...]" (properties sorted) or null
 * @param emission   vanilla light emission 0..15
 * @param opaqueCube full opaque cube (stone, dirt, ...)
 * @param fluid      contains a fluid (water/lava)
 * @param mapColor   0xRRGGBB map colour or -1 if unknown
 * @param material   optional {roughness, metallic} from the resource pack (LabPBR _s texture); null = engine guesses
 * @param boxes      outline boxes (block-local 0..1: x0,y0,z0,x1,y1,z1) for non-cube blocks that have collision (stairs, slabs, fences...); null otherwise
 */
public record BlockData(String key, String stateKey, int emission, boolean air, boolean opaqueCube, boolean fluid, int mapColor, List<double[]> boxes, int[] faceColors, float[] material) {
    /** @param faceColors optional 0xRRGGBB for faces +X,-X,+Y,-Y,+Z,-Z (null = engine uses its built-in table / the map colour) */
    public BlockData(String key, String stateKey, int emission, boolean air, boolean opaqueCube, boolean fluid, int mapColor, List<double[]> boxes) {
        this(key, stateKey, emission, air, opaqueCube, fluid, mapColor, boxes, null, null);
    }
    public BlockData(String key, String stateKey, int emission, boolean air, boolean opaqueCube, boolean fluid, int mapColor, List<double[]> boxes, int[] faceColors) {
        this(key, stateKey, emission, air, opaqueCube, fluid, mapColor, boxes, faceColors, null);
    }
    /** Same block with texture-derived data attached. */
    public BlockData withTextures(int[] faces, float[] material) {
        return new BlockData(key, stateKey, emission, air, opaqueCube, fluid, mapColor, boxes, faces, material);
    }
    public static BlockData airBlock() { return new BlockData("minecraft:air", null, 0, true, false, false, -1, null, null, null); }
}
