# Softraced Development Roadmap

Softraced is intended to be a standalone replacement for Photonics. The
development work below is ordered to improve correctness before expanding
features or adding larger performance changes.

## 1. Foundation and compatibility

**Status: in progress**

- [x] Add and verify Minecraft 1.21.11 support. The Fabric foundation profile
  compiles to Java 21 bytecode and is verified in CI using the Java 25 Loom
  build runtime.
- [x] Confirm loader integration and Gradle dependency compatibility. Forge,
  NeoForge, Fabric 26.3, Fabric 1.21.11, and Vitrail builds and self-tests run
  in CI.
- [x] Compile the active Softraced compute shaders in CI with `glslangValidator`.
  This catches GLSL syntax and declaration-order errors; graphics-driver and
  in-game validation are still required.
- [x] Use native Softraced light-definition format for new work while keeping
  legacy pack compatibility during migration.

## 2. Rendering correctness

### ReSTIR GI

The current ReSTIR GI implementation is one-bounce. Improve it in stages:

1. Validate and fix reservoir weights and normalization.
2. Improve temporal and spatial reuse.
3. Improve Jacobian handling.
4. Reduce light leaks and temporal ghosting.
5. Test energy conservation.
6. Add better importance sampling and indirect-light sampling.
7. Add material-aware sampling.
8. Improve emissive surface handling.
9. Improve disocclusion recovery.

Multi-bounce indirect illumination should be added only after the
single-bounce implementation is visually and numerically stable.

### Temporal filtering

- Improve motion-weighted history reuse.
- Preserve receiver depth and normal validity.
- Reuse direct-reservoir metadata where it remains valid.
- Remove unnecessary or stale image bindings.
- Retain material/albedo history once a stable data layout is available.
- Add SVGF moments and a-trous filtering only after stable variance data is
  available.

## 3. Full SVGF filtering

- Add moments and variance estimation.
- Add variance-driven spatial filtering.
- Add a-trous denoising passes.
- Tune filter settings for low-, medium-, and high-performance hardware.
- Validate contact shadows and fine geometry.

## 4. Advanced global illumination

- Improve single-bounce sampling and energy stability.
- Introduce multi-bounce indirect illumination.
- Add Russian roulette path termination.
- Improve secondary-bounce sampling.
- Improve handling of colored indirect light.

## 5. Voxelization and materials

Improve the existing voxel representation with:

- More accurate block state handling.
- Per-voxel material properties.
- Colored glass transmission.
- Water transmission and reflection.
- Foliage and cutout handling.
- Emissive blocks and custom light sources.
- Animated block and entity updates.
- Better support for complex block geometry.
- `Custom .vox` models that retain individual voxel material properties rather
  than relying on averaged model colors in rendering paths.

## 6. Direct-light selection

Replace the brightness-and-distance-only light selection assumptions with a
combined importance metric covering:

- Estimated contribution to the current pixel.
- Distance and attenuation.
- Surface orientation.
- Light visibility.
- Temporal stability.
- Light-source size.
- Emitted intensity.

This metric should reduce wasted ray samples and improve direct-light quality.

## 7. Performance and scalability

Softraced should scale across low-, medium-, and high-performance GPUs:

- Better sparse voxel-brick allocation.
- Faster incremental voxel updates.
- Asynchronous scene uploads.
- Adaptive ray budgets.
- Adaptive GI resolution.
- Better acceleration structures.
- GPU workload profiling.
- Memory-budget-aware history buffers.
- Separate low-, medium-, and high-performance quality presets.

## 8. Photonics compatibility cleanup

Photonics-specific integration is not a development priority for the standalone
Softraced pipeline.

Before removing any compatibility code, audit:

- `pack/shaders/photonics/`
- `pack/shaders/ph_lights.json`
- Photonics-specific settings and shader modifiers
- Photonics-specific detection and fallback paths

Do not remove functionality until it has been replaced by an equivalent native
Softraced system or confirmed to be exclusively used for compatibility.

Removal targets:

| Previous direction | Native Softraced direction |
| --- | --- |
| Photonics compatibility mode | Remove from the roadmap |
| Photonics fallback backend | Not needed |
| Photonics API integration | Replace with native APIs |
| Dual-engine lighting | Remove |
| Shared Photonics rendering pipeline | Remove |
| Photonics shader modifiers | Replace with native Softraced rendering |
| Photonics light-definition compatibility | Prefer native Softraced formats |
