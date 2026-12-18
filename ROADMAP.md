# Softraced Development Roadmap

Softraced is intended to be a standalone replacement for Photonics. The
development work below is ordered to improve correctness before expanding
features or adding larger performance changes.

## 1. Foundation and compatibility

**Status: in progress**

- [x] Keep installation and game-directory discovery launcher-independent; do not hard-code a specific launcher's instance layout.
- [x] Add shared GLES/translation-layer detection to the Fabric 1.21.11 and 26.3 OpenGL timestamp adapters. MobileGL/MobileGlues/ANGLE contexts disable desktop timestamp queries without interrupting shader dispatch.
- [x] Audit all loader integrations for graphics capability assumptions and ensure unsupported optional profiling paths fail open. Fabric 1.21.11/26.3, Forge/Oculus, and NeoForge/Iris disable only optional desktop timing on GLES-backed contexts; Vitrail keeps its independent Vulkan path. Forge query-ring initialization now rolls back partially allocated IDs if allocation fails.
- [ ] Validate the actual shader pipeline on MobileGL and MobileGlues; CI and string-based capability tests do not establish rendering compatibility.
- [x] Define a launcher/runtime test matrix and repeatable pass criteria in `docs/MOBILE_RENDERER_TEST_MATRIX.md`.
- [ ] Execute the matrix on desktop OpenGL, MobileGL, and MobileGlues hardware; record actual logs and runtime outcomes before declaring support.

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

### ReSTIR direct lighting

- [x] Reject spatial and disocclusion reservoir candidates across current-frame material-class and linear-albedo boundaries (0.08 maximum-channel delta).

### ReSTIR GI

The current ReSTIR GI implementation is one-bounce. Improve it in stages:

1. [x] Validate and fix reservoir weights and normalization. GI M-cap storage now rescales W to preserve aggregate reuse weight.
2. Improve temporal and spatial reuse. Spatial and disocclusion GI reuse now reject candidates across receiver material-class and linear-albedo boundaries (0.08 maximum-channel delta).
3. [x] Remove the arbitrary bounds from the area-to-solid-angle Jacobian. The shader and all four loader CPU references now preserve the exact positive ratio `(cosNew / distanceNew²) / (cosOld / distanceOld²)` and reject only degenerate or back-facing mappings. Regression cases explicitly retain raw factors of 16 and 4/49 so a future clamp is caught. Runtime scene-distribution measurement and image validation remain required.
4. [x] Reduce temporal GI ghosting by confidence-weighting temporal and reprojected spatial reservoirs with their source-pixel motion; runtime image validation remains pending.
5. [x] Add deterministic RGB energy checks for candidate-order invariance, linear radiance scaling, and the single-candidate reservoir estimator; tests run in all loader profiles. Runtime image/energy validation remains pending.
6. [x] Add a deterministic CPU reference comparing uniform and PDF-corrected power proposals; the mixed proposal retains a uniform floor and demonstrates lower variance on a synthetic colored-light set.
7. [x] Implement the PDF-corrected power proposal in the GPU light-sampling path. A compact per-scene CDF/PDF is packed into the existing light flags; ReSTIR direct and one-bounce blocklight RIS use the stored PDF. Runtime GPU profiling and visual validation remain pending.
8. [x] Add a deterministic CPU reference for receiver-dependent unshadowed RGB contribution (distance, range attenuation, and surface orientation), PDF normalization, estimator convergence, and comparison against the scene-wide proposal.
9. [x] Implement an experimental receiver-aware GPU proposal for the first ReSTIR direct candidate per pixel. It uses one streaming traversal with weighted-reservoir sampling plus an exact 10% uniform mixture; the selected candidate's exact mixture PDF corrects its RIS weight. Remaining candidates retain the scene-wide CDF proposal, and a compile-time switch plus degenerate fallback preserve the baseline.
10. [x] Extend the CPU reference to verify the streaming mixture's exact selected PDF, empirical sampling frequencies, active-slot gaps, and normalization. GLSL compilation and runtime visual/performance validation are still required.
11. Profile the receiver-aware GPU path against the current scene-wide CDF proposal before enabling it by default. Record GPU time, candidate count, active light count, and resolution; retain a low-cost fallback if the proposal overhead exceeds its variance benefit.
12. Add better importance sampling and indirect-light sampling.
13. Add material-aware sampling.
14. Improve emissive surface handling.
15. Improve disocclusion recovery.

Multi-bounce indirect illumination should be added only after the
single-bounce implementation is visually and numerically stable.

### Temporal filtering

- Improve motion-weighted history reuse.
- Preserve receiver depth and normal validity.
- Reuse direct-reservoir metadata where it remains valid.
- Remove unnecessary or stale image bindings.
- [x] Retain ping-ponged linear-albedo and material-code history; reject temporal reuse when either changes.
- [x] Complete three iterative à-trous filtering passes using temporal moments
  and variance-guided multi-scale weighting.
- [x] Reject current-frame material-class and linear-albedo boundaries in the
  initial spatial filter, its variance estimate, and both later à-trous passes.
- [x] Cache each pass's center-pixel material signature once per invocation to
  avoid refetching it for every spatial neighbor; candidate checks and thresholds
  remain unchanged.

## 3. Full SVGF filtering

- [x] Retain temporal luminance moments for direct and GI histories.
- [x] Use variance-guided multi-scale spatial weighting.
- [x] Add material/albedo history with per-frame ping-pong, material-code checks, and albedo-change rejection.
- [x] Add three iterative à-trous denoising passes at dilation 1, 2, and 4.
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
- [x] Colored glass transmission: use each block state's Minecraft map colour as a linear-RGB attenuation tint, so modded/custom glass variants retain their hue; retain the vanilla dye table only when a map colour is unavailable. CPU transmittance regression tests cover modded map-coloured glass and the dye fallback across all loaders.
- [x] Advance every axis tied at the same voxel boundary in colored-glass transmittance, including the 16³ partial-block traversal. CPU, packed-buffer mirror, and all shader-pack copies share the same tie tolerance; block-level edge/corner and sub-voxel grazing regression cases run in all loader profiles.
- Water transmission and reflection.
  - [x] Add map-colour-derived Beer-Lambert absorption coefficients for water-like fluids and integrate them over the actual in-water ray segment, including partial source/destination voxels. Keep the existing palette/SSBO ABI unchanged; CPU, packed-buffer mirror, and all shader-pack copies use the same negative-alpha water marker.
  - [x] Apply exact unpolarized dielectric Fresnel transmission at water entry/exit boundaries (water IOR 1.333), including direction-dependent air-to-water/water-to-air terms and total internal reflection; test normal and oblique incidence plus packed-mirror parity.
  - [x] Keep continuous water absorption independent of the Per Block glass-tint budget, so a later glass boundary still receives its first-boundary tint; cover water-then-glass ordering in all loader tests.
  - [x] Add a bounded one-bounce water-reflection estimator: traverse to the first air/water voxel interface, derive a multi-axis DDA surface normal, evaluate exact dielectric Fresnel reflectance (including total internal reflection), trace the reflected opaque ray (or sky), and apply incident/reflected path transmittance.
  - [x] Keep reflected radiance separate from reusable ReSTIR reservoirs because the reflected direction is receiver-dependent; evaluate a separate cosine-sampled estimator after reservoir selection. Apply water/glass path throughput to the non-ReSTIR GI path as well.
  - [x] Add Snell-law transmission for non-ReSTIR GI paths, with exact Fresnel energy splitting, up to four bounded water interfaces, reflected branches, and Beer-Lambert attenuation along each bent segment.
  - [x] Use four-float-ULP DDA tie handling and recompute water-interface boundary times from the original ray origin to avoid long-distance tie merging and accumulated stepping drift.
  - [ ] Add equivalent refracted-path estimation to ReSTIR GI without storing receiver-dependent refracted endpoints in reusable reservoirs.
  - [x] Replace full-cube water occupancy with per-voxel fluid heights. Capture native Minecraft FluidState heights through a cached reflection bridge, with state-key fallback; store 1/15-quantized heights in the existing block-ID upper nibble; detect top-surface crossings inside voxels; and integrate absorption only through the actual fluid segment. CPU, packed-buffer, and GLSL paths share the same encoding and surface rules.
  - [ ] Improve fluid meshes beyond horizontal height surfaces: sloped/custom fluid shapes and animated waves remain unsupported.
  - [ ] Add rough-water/multiple-bounce reflection and temporal stability validation.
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
- [x] Add deterministic CPU reference coverage for receiver contribution, distance/range attenuation, surface orientation, PDF normalization, and PDF-corrected estimator convergence. This does not yet change runtime sampling.
- Estimated contribution to the current pixel in the GPU proposal.
- Distance and attenuation in the GPU proposal.
- Surface orientation in the GPU proposal.
- Light visibility.
- Temporal stability.
- Light-source size.
- Emitted intensity.

### Receiver-aware GPU proposal implementation

The CPU reference is the correctness oracle; the runtime implementation must
remain PDF-corrected and must not add a per-frame CPU readback or expand the
existing scene SSBO layout without a demonstrated need.

Implementation requirements:

- Build the proposal from a cheap per-receiver proxy for unshadowed RGB
  contribution using the same range, attenuation, emitter-radius, and
  positive-`N·L` terms as the shader target.
- Keep a nonzero uniform mixture so every active light remains sampleable,
  including lights whose proxy target is zero or numerically invalid.
- Return the exact selected-light PDF and use it in the candidate weight.
  Never use the proxy score itself as the PDF or as an uncorrected multiplier.
- Preserve stable light-slot identity, temporal reservoir reuse, handheld
  scaling, and existing visibility/transmittance handling.
- Bound work for the 512-slot maximum. Evaluate a tile/cluster proposal or
  another shared-work design before adopting a full per-pixel scan; avoid
  multiplying a 512-light scan by every candidate at every full-resolution pixel.
- Keep the current scene-wide PDF-corrected proposal available as a runtime
  fallback and A/B baseline until GPU measurements and image comparisons pass.

## 7. Performance and scalability

Softraced should scale across low-, medium-, and high-performance GPUs:

- Better sparse voxel-brick allocation.
- [x] Track dirty versions independently for voxel payloads, brick indices, shapes, palette data, and face colours; repack only affected SSBO categories, retaining parallel full packing for full refreshes.
- [x] Capture an 8×8 column snapshot when multi-block model spill checks are inactive, omitting the 9×9 neighbour halo and reducing captured cells/world-state lookups by about 21%; retain the halo when multi-block models need it.
- [x] Replace stringified 16³ shape-mask dedupe keys with compact content-addressed array keys.
- [x] Reduce temporary allocations during sparse voxel-window shifts by eliminating the extra shifted-index and used-slot arrays.
- Faster incremental voxel updates.
- [ ] Add dirty-range/dirty-brick GPU sub-buffer uploads where each renderer backend can preserve synchronization and buffer lifetime guarantees.
- Asynchronous scene uploads.
- Adaptive ray budgets.
- Adaptive GI resolution.
- Better acceleration structures.
- [x] Skip redundant receiver-visibility traversal when the selected ReSTIR GI sample is the fresh cosine sample already traced from the current receiver; reused samples remain visibility-validated, and occlusion fallback reuses the already-traced sample. GPU timing and in-game validation remain pending.
- [x] Disable Softraced compute passes while Minecraft renders an in-game GUI over the world, using a flag in the existing scene SSBO eye vector; resume on screen close without reallocating buffers. In-game validation remains pending.
- [x] Add the backend-neutral GPU pass timing collector and 120-sample
  per-pass percentile windows (p50/p95/p99, mean, min, max), with reference
  tests in every loader module. This is the aggregation foundation only; it
  does not emit GPU timings until a renderer query adapter is connected.
- [x] Add an Iris OpenGL GPU timer-query adapter for the Fabric 1.21.11
  profile. It wraps actual Iris compute dispatches, captures logical program
  names at Iris link time (independent of optional GL debug labels), and maps
  Softraced programs to voxel trace, ReSTIR direct/spatial/GI, and SVGF
  à-trous. It uses asynchronous timestamp-query polling and drops samples
  rather than waiting when the bounded query ring is full. CI validates
  compilation; the adapter still requires in-game GPU validation.
- [x] Implement separate Iris 1.12.3 / Minecraft 26.3 GPU pass-timing
  paths: OpenGL timestamp queries around Iris compute calls, plus native
  Vulkan timestamp writes inside Iris' actual direct/indirect dispatch
  command buffer. Both classify passes by logical program name, use bounded
  asynchronous query rings, and convert Vulkan ticks with the device period.
  CI and in-game runtime validation are still required.
- [x] Implement a Vitrail 26.2 native-Vulkan timestamp-query adapter. It
  brackets the actual `vkCmdDispatch` instruction in Vitrail's compute pass,
  classifies the shader by its logical path, and asynchronously polls a bounded
  RenderPearl query pool. Device timestamp ticks are converted using the GPU's
  reported timestamp period. CI and in-game hook/query validation remain pending.
- [x] Add an Oculus 1.8.0 / Forge 1.20.1 OpenGL timestamp-query adapter foundation. It captures logical compute program names, brackets the actual compute dispatch method, and polls a bounded query ring asynchronously. CI and in-game hook/query validation remain pending.
- [x] Add a NeoForge 1.21.1 / Iris 1.8.14-beta.1 OpenGL timestamp-query adapter. Optional mixins capture Iris program names and bracket actual `ComputeProgram.dispatch(float,float)` calls; a bounded 96-pair ring polls results asynchronously and submits only completed GPU durations. CI compilation does not establish runtime mixin activation or valid GPU samples.
- [ ] Validate NeoForge/Iris and Oculus/Forge independently in-game. A backend without a safe dispatch hook must report profiling unavailable rather than substitute CPU submission durations.
- [x] Document a repeatable external GPU-capture protocol with warm-up, fixed
  camera/scene conditions, frame-time percentiles (p50/p95/p99), pass timing,
  active-light count, resolution, and hardware/driver metadata.
- [ ] Compare scene-wide and receiver-aware proposals at identical scenes,
  resolutions, and sample budgets. Report both GPU cost and estimator variance;
  a lower variance alone is not a performance win if total frame time regresses.
- [ ] Include camera movement and menu transitions in regression captures to
  detect the previously reported frame-time spikes; distinguish GPU pass time
  from CPU voxel scanning and upload time.
- [ ] Record GPU vendor/model, driver, API/backend, shader-pack version, loader,
  and Minecraft version with every benchmark.
- Memory-budget-aware history buffers.
- Separate low-, medium-, and high-performance quality presets.

## 8. Standalone integration cleanup (completed)

The shader-pack and mod integration now use native Softraced lighting only.
Photonics shader modifiers, configuration, detection, fallback paths, and
legacy light-definition parsing have been removed. The bundled definitions
were migrated to `pack/shaders/softraced_lights.json`; custom definitions use
the same native JSON format.
