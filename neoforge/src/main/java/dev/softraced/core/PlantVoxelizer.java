package dev.softraced.core;

import java.util.Set;

/** Builds a compact crossed-plane voxel shape for common non-collidable plants. */
final class PlantVoxelizer {
    private static final Set<String> CROSSED_PLANTS = Set.of(
        "short_grass", "tall_grass", "fern", "large_fern", "dead_bush",
        "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
        "red_tulip", "orange_tulip", "white_tulip", "pink_tulip",
        "oxeye_daisy", "cornflower", "lily_of_the_valley", "torchflower",
        "open_eyeblossom", "closed_eyeblossom"
    );
    private static final int[] MASK = createMask();

    private PlantVoxelizer() {}

    static boolean supports(String blockKey) {
        int separator = blockKey.indexOf(':');
        return CROSSED_PLANTS.contains(blockKey.substring(separator + 1));
    }

    static int[] mask() {
        return MASK;
    }

    private static int[] createMask() {
        int[] mask = new int[ShapeTable.MASK_UINTS];
        for (int z = 0; z < ShapeTable.RES; z++) {
            for (int y = 0; y < ShapeTable.RES; y++) {
                for (int x = 0; x < ShapeTable.RES; x++) {
                    if (x != z && x + z != ShapeTable.RES - 1) continue;
                    int bit = (z * ShapeTable.RES + y) * ShapeTable.RES + x;
                    mask[bit >> 5] |= 1 << (bit & 31);
                }
            }
        }
        return mask;
    }
}
