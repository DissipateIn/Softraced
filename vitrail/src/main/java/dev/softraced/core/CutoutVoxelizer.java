package dev.softraced.core;

import java.util.Set;

/** Thin procedural masks for common non-collidable foliage and cutout blocks. */
final class CutoutVoxelizer {
    private static final Set<String> CUTOUTS = Set.of(
        "vine", "twisting_vines", "weeping_vines",
        "sugar_cane", "bamboo_sapling", "bamboo",
        "seagrass", "tall_seagrass"
    );

    private CutoutVoxelizer() {}

    static boolean supports(String blockKey) {
        int separator = blockKey.indexOf(':');
        return CUTOUTS.contains(blockKey.substring(separator + 1));
    }

    static int[] mask(String blockKey, String stateKey) {
        String path = blockKey.substring(blockKey.indexOf(':') + 1);
        int[] mask = new int[ShapeTable.MASK_UINTS];
        int yStart = 0, yEnd = 16;
        if (path.equals("tall_seagrass")) {
            if (stateKey != null && stateKey.contains("half=upper")) yStart = 8;
            else yStart = 0;
            yEnd = yStart == 8 ? 16 : 8;
        }

        for (int z = 0; z < 16; z++) {
            for (int y = yStart; y < yEnd; y++) {
                for (int x = 0; x < 16; x++) {
                    boolean occupied = false;
                    if (path.equals("vine")) {
                        occupied = vineAt(stateKey, x, y, z);
                    } else if (path.equals("twisting_vines") || path.equals("weeping_vines")
                            || path.equals("sugar_cane") || path.equals("bamboo_sapling")
                            || path.equals("bamboo") || path.equals("seagrass")
                            || path.equals("tall_seagrass")) {
                        occupied = x >= 6 && x <= 9 && z >= 6 && z <= 9;
                    }
                    if (occupied) {
                        int bit = (z * 16 + y) * 16 + x;
                        mask[bit >> 5] |= 1 << (bit & 31);
                    }
                }
            }
        }
        return mask;
    }

    private static boolean vineAt(String stateKey, int x, int y, int z) {
        boolean hasFace = false;
        if (stateKey != null) {
            hasFace |= stateKey.contains("north=true") && z == 0;
            hasFace |= stateKey.contains("south=true") && z == 15;
            hasFace |= stateKey.contains("west=true") && x == 0;
            hasFace |= stateKey.contains("east=true") && x == 15;
            hasFace |= stateKey.contains("up=true") && y == 15;
        }
        return hasFace || stateKey == null;
    }
}
