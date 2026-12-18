// Shared temporal material signature for Softraced direct, GI, and SVGF histories.
// RGB stores linear albedo; alpha stores a 7-bit material class plus a reactive bit.
// Reactive surfaces have no valid object-space motion vector and never reuse temporal history.
#ifndef SR_MATERIAL_INCLUDED
#define SR_MATERIAL_INCLUDED
layout (rgba8) uniform image2D sr_material_image;
uniform sampler2D colortex6;
uniform sampler2D colortex7;

float srMaterialClassCurrent(ivec2 p) {
    float materialCode = floor(texelFetch(colortex7, p, 0).z * 255.0 + 0.5);
    return mod(materialCode, 128.0);
}

bool srMaterialIsReactive(vec4 signature) {
    return floor(signature.a * 255.0 + 0.5) >= 128.0;
}

bool srMaterialClassMatches(float a, float b) {
    return abs(a - b) <= 0.5;
}

vec4 srMaterialCurrent(ivec2 p) {
    vec3 albedo = SRGBtoLinear(texelFetch(colortex6, p, 0).rgb);
    float materialCode = floor(texelFetch(colortex7, p, 0).z * 255.0 + 0.5);
    float materialClass = materialCode / 255.0;
    return vec4(albedo, materialClass);
}

bool srMaterialSignatureMatches(vec4 a, vec4 b) {
    vec3 delta = abs(a.rgb - b.rgb);
    return abs(a.a - b.a) <= (0.5 / 255.0)
        && max(max(delta.r, delta.g), delta.b) <= 0.08;
}

vec4 srMaterialPrevious(ivec2 p, bool even) {
    return even ? imageLoad(sr_material_image, srPB(p)) : imageLoad(sr_material_image, srPA(p));
}

bool srMaterialMatches(ivec2 previousPixel, bool even, ivec2 currentPixel) {
    vec4 previous = srMaterialPrevious(previousPixel, even);
    vec4 current = srMaterialCurrent(currentPixel);
    vec3 delta = abs(previous.rgb - current.rgb);
    return !srMaterialIsReactive(previous) && !srMaterialIsReactive(current)
        && abs(previous.a - current.a) <= (0.5 / 255.0)
        && max(max(delta.r, delta.g), delta.b) <= 0.08;
}

void srMaterialStore(ivec2 p, bool even, bool validSurface) {
    vec4 value = validSurface ? srMaterialCurrent(p) : vec4(0.0);
    if (even) imageStore(sr_material_image, srPA(p), value);
    else imageStore(sr_material_image, srPB(p), value);
}
#endif
