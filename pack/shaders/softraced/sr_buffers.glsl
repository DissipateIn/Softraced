// Softraced - SSBO contract (must match dev.softraced.core.SrLayout; CoreSelfTest verifies the numbers).
#ifndef SR_BUFFERS_INCLUDED
#define SR_BUFFERS_INCLUDED

#ifdef SR_WIDE_WINDOW                         // 32 chunks: pack option SR_WIDE_WINDOW + mod option "wideWindow"
	#define SR_WINDOW  ivec3(512, 128, 512)      // blocks
	#define SR_BRICKS  ivec3(64, 16, 64)
	#define SR_MAX_SLOTS 20480
#else
	#define SR_WINDOW  ivec3(256, 128, 256)      // blocks
	#define SR_BRICKS  ivec3(32, 16, 32)
	#define SR_MAX_SLOTS 6144
#endif
#define SR_MAX_LIGHTS 512
#define SR_MAX_SHAPES 256
#define SR_SHAPE_STRIDE 132
#define SR_MAGIC 0x53520001u
#define SR_CONTRACT_VERSION 1
#define SR_CAP_VOXEL_LIGHTING 1
#define SR_CAP_TRANSLUCENT_TRANSMITTANCE 1
#define SR_CAP_RESTIR_DIRECT 1
#define SR_CAP_RESTIR_GI 1
#define SR_CAP_SVGF 1
#define SR_CAP_HANDHELD_SHADOW_CONTROLS 1
#define SR_CAP_ENCHANTMENT_GLINT_LIGHTING 1

layout(std430, binding = 2) readonly buffer SrFaces      { vec4 srFaces[];      };   // per block id and face (+X,-X,+Y,-Y,+Z,-Z): rgb colour
layout(std430, binding = 3) readonly buffer SrShapes     { uint srShapes[];     };   // 132 uints / shape: [0]=palette id, [4..131]=16^3 bit mask (bit=(z*16+y)*16+x)
layout(std430, binding = 4) readonly buffer SrBrickIndex { int  srBrickIndex[]; };   // 0 = empty, else slot+1
layout(std430, binding = 5) readonly buffer SrOccupancy  { uint srOccupancy[];  };   // 48 uints / slot: opaque[16], translucent[16], partial[16]
layout(std430, binding = 6) readonly buffer SrBlockIds   { uint srBlockIds[];   };   // 256 uints / slot, two u16 per uint (PARTIAL voxels store a shape id)

struct SrLight { vec4 posRadius; vec4 colorIntensity; vec4 flags; };                  // flags.x handheld, flags.y traced, flags.z proposal CDF, flags.w proposal PDF
layout(std430, binding = 7) readonly buffer SrScene {
    uvec4 srHeader;                                                                    // magic, lightCount, frame, light identity epoch
    ivec4 srOrigin;                                                                    // world position of the window corner
    vec4  srEye;                                                                       // player eye, grid-local; w = Softraced compute enabled
    SrLight srLights[];
};

struct SrPalEntry { vec4 colorOpacity; vec4 emission; };
layout(std430, binding = 8) readonly buffer SrPalette { SrPalEntry srPalette[]; };

bool srActive() { return srHeader.x == SR_MAGIC && srEye.w > 0.5; }   // also false while a GUI screen is open

#endif
