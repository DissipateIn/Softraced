# Render scaling and spatial upscaling

## Lower-resolution world rendering

Iris exposes a renderer-level rendering-resolution multiplier in its shader configuration. Lowering that multiplier renders the shader world buffers at a reduced width and height while the final image is presented at the display resolution. For example, 0.67x per axis renders about 45% as many pixels as native resolution. The UI remains at the display resolution.

The shader pack already consumes the renderer's `MC_RENDER_QUALITY` value in its final pass. When the value is below 1.0, the final pass reconstructs the full-size image. Set the renderer's Render Quality / rendering resolution multiplier below 1.0 to activate this path; use 1.0 for native rendering.

## Upscaling filters

The final pass exposes these shader-pack settings:

- **Catmull-Rom**: the existing fast reconstruction filter.
- **Edge-aware (anti-ringing)**: Catmull-Rom reconstruction clamped to the local 2x2 source footprint to limit overshoot around high-contrast edges.
- **Upscaling Sharpness**: restrained local detail recovery after reconstruction. It is gated by local contrast to reduce halos.

At native resolution the normal CAS path remains in use. The low-resolution path does not alter the game's UI rendering.

## Scope and compatibility

This is a spatial upscaler: it uses the current frame only. It does not claim temporal super-resolution, motion-vector reconstruction, frame generation, or vendor-specific FSR/DLSS support. The filter is implemented in the shader pack and does not require a native GPU SDK.

Iris documents that the renderer's global resolution multiplier changes the color/depth viewport dimensions, and that a shader pack's `scale.<program>` directive only changes a pass viewport, not the output-buffer resolution. Therefore this implementation relies on the renderer-level multiplier rather than incorrectly treating a composite viewport scale as a full-world render-scale feature.

On renderers that do not expose a working resolution multiplier or do not correctly report `MC_RENDER_QUALITY`, keep the multiplier at 1.0. MobileGL/MobileGlues, Vulkan, and each loader/renderer combination still require in-game validation.

## Multithreading status

The project now has two CPU stages: the client thread captures immutable, Minecraft-object-free column snapshots; the coordinator processes those snapshots (classification, shape registration, voxel-grid mutation, and light collection) under the engine lock; and the bounded CPU pool packs independent SSBO payloads. Live `ClientLevel` reads and all graphics API operations remain on their owning threads. The snapshot pipeline is under review in PR #64 and is not considered merged until its loader CI passes. Do not parallelize live `ClientLevel` reads or mutate the shared voxel grid from multiple workers without deterministic ownership and merge rules.

## References

- Iris uniform documentation: https://github.com/IrisShaders/ShaderDoc/blob/master/uniforms.md
- Iris render-target and viewport directives: https://shaders.properties/current/reference/shadersproperties/rendering/
- AMD FidelityFX Super Resolution 1 overview (spatial reconstruction and sharpening concepts): https://gpuopen.com/fidelityfx-superresolution/


## Reconstruction improvements

The edge-aware path uses a 4×4 Catmull–Rom footprint with texel-center-correct coordinate mapping based on the renderer's `MC_RENDER_QUALITY` scale. It clamps the reconstruction to the four source texels surrounding the mapped position to suppress cubic ringing. Optional contrast-gated sharpening is then applied with a narrow safety clamp to reduce halos. The native-resolution path continues to use CAS.

This is an original compact spatial reconstruction filter, not an AMD FSR implementation and not a claim of FSR certification. AMD's FSR 1 documentation is used as a design reference for the general spatial-upscale-plus-sharpening pipeline. FSR 2-style temporal reconstruction is intentionally not enabled: it needs correctly generated motion vectors, depth, jitter metadata, and robust history rejection, which this shader integration does not yet provide.

Recommended starting values for Iris' global Render Quality multiplier:
- 0.75x: about 56% of native pixel shading; good first quality/performance balance.
- 0.67x: about 45% of native pixel shading; stronger performance bias.
- 0.50x: about 25% of native pixel shading; visibly softer and more prone to foliage/particle shimmer.

These are pixel-count ratios, not promised FPS gains. CPU-bound scenes, geometry, shadow maps, voxel tracing, and fixed-resolution compute passes can limit the overall benefit.
