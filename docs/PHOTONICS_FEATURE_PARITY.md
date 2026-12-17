# Photonics feature-parity implementation

This document tracks user-visible feature parity without treating compile-time controls as proof of runtime equivalence.

## Implemented in this branch

### Transparency controls

The shader-pack option `SR_TRANSPARENCY_MODE` provides three modes:

- `0` — Opaque: translucent voxels block traced light.
- `1` — Per Block approximation: apply the first translucent boundary tint along a ray.
- `2` — Per Voxel: accumulate the tint of every translucent voxel crossed (the default and current behavior).

The CPU reference `VoxelTracer.transmittance` exposes the same modes and keeps its original overload mapped to Per Voxel for source compatibility. Cross-loader tests verify opaque blocking, first-boundary tinting, and cumulative tinting.

Important limitation: Softraced currently stores one material entry per Minecraft block voxel. Per Block is therefore a low-cost first-boundary approximation, not a separate traversal of transparent sub-voxels inside a single block model. Full transparent sub-voxel materials require a future voxel/material representation change.

### ReSTIR radius controls

The shader-pack settings now expose:
- Direct reservoir spatial reuse radius.
- Disocclusion recovery radius, shared by direct and GI reuse.
- A scale for the adaptive GI spatial radius.

The settings are connected to the actual compute shader sampling radii and exposed in the shader options menu.

## Remaining parity work

### Handheld lights
- Distinguish main-hand and offhand light identity in the scene data.
- Add independent main-hand/offhand shadow-ray controls.
- Capture enchantment-glint state for supported held light items and expose a glint strength control.
- Keep the existing two reserved handheld light slots and avoid changing the SSBO ABI without a versioned migration.

### ReSTIR and denoising
- Add a configurable temporal accumulation-frame cap with explicit history reset/rejection behavior.
- Make the number of SVGF à-trous passes configurable while preserving the existing three-pass quality default.
- Add tests for radius limits, history aging, and temporal reset after camera cuts/disocclusion.
- Benchmark all controls on low-, mid-, and high-end GPUs before changing defaults.

### 3D model discovery
- [x] Discover MagicaVoxel assets in the active shader pack at `shaders/softraced_models/<namespace>/<block>.vox` for both folder and ZIP packs.
- [x] Reload discovered models when the active shader pack changes or `/softraced reload` runs.
- [x] Apply explicit `config/softraced.json` block-model mappings after shader-pack models so user mappings override pack-provided models.
- [ ] Add native Minecraft resource-pack discovery (separate from the active shader-pack asset convention).
- [ ] Add dedicated tests for ZIP/folder discovery, malformed files, namespace collisions, and bounded model memory.

### Light and voxel capacity
- [x] Expose the global uploaded-light limit through the in-game settings UI and JSON configuration (32–510, two slots reserved for handheld lights).
- [ ] Report per-chunk and global light truncation, palette exhaustion, shape-table exhaustion, and voxel-window capacity in diagnostics.
- [ ] Add dense-scene stress tests and deterministic light-selection tests at capacity.

### Shader-pack integration
- Publish a versioned shader integration contract for SSBO layout, buffer lifecycle, compute dispatch, temporal history, and feature capability flags.
- Add compatibility checks and clear fallback behavior for shader packs that do not implement optional features.

## Validation policy

CI shader compilation and loader self-tests are necessary but not sufficient. In-game validation is still required for transparency appearance, handheld glint, resource-pack model reloads, dense light scenes, and renderer-specific shader integration. MobileGL/MobileGlues and Vulkan require their own runtime test matrix.
