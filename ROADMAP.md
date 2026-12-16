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
- [x] Replace legacy light-definition compatibility with the native Softraced
  format for both bundled pack lights and user overrides.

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
- Add receiver albedo/material history with explicit validity and reset rules.
- Replace the current single-dispatch, three-scale spatial blend with true
  iterative à-trous passes. Each iteration must consume the previous iteration's
  output, use a dilated 5x5 kernel, and retain depth/normal/material edge weights.

## 3. Full SVGF filtering

- [x] Retain temporal luminance moments for direct and GI histories.
- [x] Use variance-guided multi-scale spatial weighting.
- [ ] Add material/albedo history.
- [ ] Implement true iterative à-trous denoising. The current filter evaluates
  three spatial radii in one dispatch against the original raw inputs; it is
  not an iterative à-trous pipeline.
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
  - [x] Match state-specific light definitions to canonical keys on Fabric 1.21.11.
- [x] Crossed-plane voxelization for common non-collidable plants.
- [x] State-aware tall and double-plant halves.
- Per-voxel material properties.
- Colored glass transmission.
- Water transmission and reflection.
- Foliage and cutout handling.
- [x] State-aware vine face masks and lower/upper tall-seagrass masks.
- Emissive blocks and custom light sources.
- Animated block and entity updates.
- Better support for complex block geometry.
- `Custom .vox` models that retain individual voxel material properties rather
  than relying on averaged model colors in rendering paths.

## 6. Direct-light selection

Replace the brightness-and-distance-only light selection assumptions with a
combined importance metric covering:

- [x] Approximate unshadowed irradiance using emitted intensity, color, emitter
  size, distance attenuation, and a soft influence-range weighting.
- [x] Deterministic tie-breaking to keep equal-score selections stable.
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

## 8. Standalone integration cleanup (completed)

The shader-pack and mod integration now use native Softraced lighting only.
Photonics shader modifiers, configuration, detection, fallback paths, and
legacy light-definition parsing have been removed. The bundled definitions
were migrated to `pack/shaders/softraced_lights.json`; custom definitions use
the same native JSON format.
