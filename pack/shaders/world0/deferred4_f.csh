#version 450 compatibility

#define IS_OVERWORLD
#define SR_ATROUS_RADIUS 2
#if SR_SVGF_PASSES == 2
#define SR_ATROUS_FINAL_SECOND
#endif
#include "/program/Softraced_atrous.comp"
