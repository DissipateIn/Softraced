#version 450 compatibility

#define IS_OVERWORLD
#define SR_ATROUS_READ_SCRATCH
#if SR_SVGF_PASSES == 2
#define SR_ATROUS_COPY_ONLY
#else
#define SR_ATROUS_RADIUS 4
#endif
#include "/program/Softraced_atrous.comp"
