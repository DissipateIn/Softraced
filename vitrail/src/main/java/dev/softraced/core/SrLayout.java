package dev.softraced.core;

/**
 * Single source of truth for the CPU<->GPU contract. These numbers MUST match the #defines in
 * packkit/shaders/softraced/sr_buffers.glsl (CoreSelfTest checks this) and the
 * "bufferObject.N = bytes" lines in the pack's shaders.properties.
 */
public final class SrLayout {
    private SrLayout() {}

    // Iris SSBO indices (Iris allows 0..12 for packs; Softraced uses 4..8).
    public static final int BUF_FACES       = 2;                                 // per-face block colours
    public static final int BUF_SHAPES      = 3;                                 // Oculus allows 0..8 only
    public static final int BUF_BRICK_INDEX = 4;
    public static final int BUF_OCCUPANCY   = 5;
    public static final int BUF_BLOCK_IDS   = 6;
    public static final int BUF_SCENE       = 7;
    public static final int BUF_PALETTE     = 8;

    // Window profile: NORMAL 256x128x256 (16 chunks) or WIDE 512x128x512 (32 chunks). Must be chosen before any VoxelGrid is created,
    // and must match the pack option SR_WIDE_WINDOW (GLSL: SR_WIDE) and the pack's bufferObject sizes.
    public static int WINDOW_X = 256, WINDOW_Y = 128, WINDOW_Z = 256;            // blocks
    public static int BRICKS_X = 32, BRICKS_Y = 16, BRICKS_Z = 32;
    public static int BRICK_CELLS = 16384;
    public static int MAX_SLOTS = 6144;                                           // pooled bricks
    private static boolean wide;
    public static boolean wide() { return wide; }
    public static void setWide(boolean w) {
        wide = w;
        WINDOW_X = WINDOW_Z = w ? 512 : 256; WINDOW_Y = 128;
        BRICKS_X = WINDOW_X / 8; BRICKS_Y = WINDOW_Y / 8; BRICKS_Z = WINDOW_Z / 8;
        BRICK_CELLS = BRICKS_X * BRICKS_Y * BRICKS_Z;
        MAX_SLOTS = w ? 20480 : 6144;
        SIZE_BRICK_INDEX = BRICK_CELLS * 4; SIZE_OCCUPANCY = MAX_SLOTS * OCC_UINTS_PER_SLOT * 4; SIZE_BLOCK_IDS = MAX_SLOTS * ID_UINTS_PER_SLOT * 4;
    }
    public static final int OCC_UINTS_PER_SLOT = 48;                              // 16 opaque + 16 translucent + 16 partial
    public static final int ID_UINTS_PER_SLOT = 256;                              // 512 x u16 packed in pairs

    public static final int MAX_LIGHTS = 512;
    public static final int SCENE_HEADER_VEC4 = 3;                                // magic/count/frame/light identity epoch, origin, eye
    public static final int LIGHT_VEC4 = 3;                                       // posRadius, colorIntensity, flags
    public static final int MAX_PALETTE = 4096;
    public static final int PALETTE_VEC4 = 2;                                     // color+alpha, emission

    public static final int SCENE_MAGIC = 0x5352_0001;                            // "SR" v1

    // byte sizes of each SSBO (the pack declares exactly these)
    public static int SIZE_BRICK_INDEX = BRICK_CELLS * 4;                         // normal: 65536   wide: 262144
    public static int SIZE_OCCUPANCY   = MAX_SLOTS * OCC_UINTS_PER_SLOT * 4;      // normal: 1179648 wide: 3932160
    public static int SIZE_BLOCK_IDS   = MAX_SLOTS * ID_UINTS_PER_SLOT * 4;       // normal: 6291456 wide: 20971520
    public static final int SIZE_SCENE       = (SCENE_HEADER_VEC4 + MAX_LIGHTS * LIGHT_VEC4) * 16; // 24624
    public static final int SIZE_SHAPES      = ShapeTable.MAX_SHAPES * ShapeTable.STRIDE * 4;   // 135168
    public static final int SHAPE_STRIDE      = ShapeTable.STRIDE;
    public static final int FACE_COUNT = 6;
    public static final int SIZE_FACES       = MAX_PALETTE * FACE_COUNT * 16;                  // 393216 (vec4 per block id and face)
    public static final int SIZE_PALETTE     = MAX_PALETTE * PALETTE_VEC4 * 16;   // 131072
}
