// Shared mapping between the reduced ReSTIR GI active-receiver grid and full-resolution receivers.
// Reservoirs and history remain in the existing full-resolution images; only representative
// receiver pixels run GI ray/reuse work. The filter reconstructs the sparse GI signal at full res.
#ifndef SR_GI_RENDER_SCALE
#define SR_GI_RENDER_SCALE 100
#endif
#if defined SR_RESTIR_GI && defined SR_GI_ENABLED && SR_GI_RENDER_SCALE < 100
#define SR_GI_EFFECTIVE_SCALE (float(SR_GI_RENDER_SCALE) * 0.01)
#define SR_GI_REDUCED_RESOLUTION 1
#else
#define SR_GI_EFFECTIVE_SCALE 1.0
#define SR_GI_REDUCED_RESOLUTION 0
#endif

ivec2 srGiGridSize(vec2 fullSize) {
    return max(ivec2(1), ivec2(floor(max(fullSize - vec2(1.0), vec2(0.0)) * SR_GI_EFFECTIVE_SCALE)) + ivec2(1));
}

ivec2 srGiGridPixel(ivec2 fullPixel, vec2 fullSize) {
    ivec2 gridSize = srGiGridSize(fullSize);
    return clamp(ivec2(floor((vec2(fullPixel) + 0.5) * SR_GI_EFFECTIVE_SCALE)), ivec2(0), gridSize - 1);
}

ivec2 srGiFullPixel(ivec2 gridPixel, vec2 fullSize) {
    ivec2 gridSize = srGiGridSize(fullSize);
    return clamp(ivec2(floor((vec2(gridPixel) + 0.5) / SR_GI_EFFECTIVE_SCALE)), ivec2(0), ivec2(fullSize) - 1);
}

bool srGiIsRepresentativePixel(ivec2 fullPixel, vec2 fullSize) {
    return all(equal(srGiFullPixel(srGiGridPixel(fullPixel, fullSize), fullSize), fullPixel));
}
