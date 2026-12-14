#version 450

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;
const ivec3 workGroups = ivec3(128, 128, 1);

layout(rg16f) uniform image2D snowStateA;
layout(rg16f) uniform image2D snowStateB;
layout(rgba32f) uniform image2D playerMotionStateA;
layout(rgba32f) uniform image2D playerMotionStateB;
layout(rg16f) uniform image2D waterStateA;
layout(rg16f) uniform image2D waterStateB;

void main() {
    ivec2 coord = ivec2(gl_GlobalInvocationID.xy);
    ivec2 size = imageSize(snowStateA);
    if (any(greaterThanEqual(coord, size))) return;
    imageStore(snowStateA, coord, vec4(0.0));
    imageStore(snowStateB, coord, vec4(0.0));
    if (all(lessThan(coord, ivec2(512)))) {
        imageStore(waterStateA, coord, vec4(0.0));
        imageStore(waterStateB, coord, vec4(0.0));
    }
    if (all(equal(coord, ivec2(0)))) {
        imageStore(playerMotionStateA, ivec2(0), vec4(0.0, 0.0, 0.0, -1.0));
        imageStore(playerMotionStateB, ivec2(0), vec4(0.0, 0.0, 0.0, -1.0));
    }
}
