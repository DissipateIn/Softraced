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
- [x] Encode a reactive-history bit for wind-deformed foliage, simulated water displacement, block entities, entities, and transient particles; reject temporal direct, GI, and SVGF reuse for these surfaces when previous object-space geometry is unavailable.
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
- [x] Advance every axis tied at the same voxel boundary in opaque tracing, colored-glass transmittance, and 16³ partial-block traversal. Use a one-float-ULP tie bound and recompute block-boundary times from the original ray origin to avoid accumulated stepping error. CPU, packed-buffer mirror, and all shader-pack copies stay synchronized; edge/corner and distinct long-distance near-tie regressions run in all loader profiles.
- [x] Water transport: state-aware per-voxel fluid heights, bilinear flow-surface reconstruction from neighboring same-fluid cells, analytic ray/top-surface intersections, surface-normal Fresnel incidence, Beer-Lambert absorption, Snell refraction, total internal reflection, and a bounded four-interface GI path. Waterlogged solids retain their collision geometry. CPU, packed-buffer reference, and all shader copies use the same neighborhood rule without changing the SSBO ABI. ReSTIR GI keeps receiver visibility/transmittance out of reusable payloads; water-specific refracted/reflected ReSTIR endpoints remain a separate future estimator.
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
- [x] Add separate main/offhand enchantment-glint light contributions for held light-emitting block items; preserve native light color, use independent stable slots, and snapshot glint flags on the client thread.
- Bound work for the 512-slot maximum. Evaluate a tile/cluster proposal or
  another shared-work design before adopting a full per-pixel scan; avoid
  multiplying a 512-light scan by every candidate at every full-resolution pixel.
- Keep the current scene-wide PDF-corrected proposal available as a runtime
  fallback and A/B baseline until GPU measurements and image comparisons pass.

## 7. Performance and scalability

Softraced should scale across low-, medium-, and high-performance GPUs:

- Better sparse voxel-brick allocation.
- Faster incremental voxel updates.
- [x] Track independent dirty versions for face colours, shape masks, brick indices, occupancy, block IDs, and material palettes across all loaders; pack and submit only SSBOs whose source data changed.
- [x] Track dirty brick-index cells and whole voxel slots; coalesce them into bounded byte ranges for OpenGL, RenderPearl, and Vulkan uploads, with a 50% full-buffer fallback when the dirty span is broad. Face colours, shapes, and material palettes still use whole-buffer updates.
- [x] Add a deterministic full-buffer versus dirty-range voxel SSBO benchmark for 0–100% changed-slot workloads, mixing brick removals and retained-brick edits. It verifies byte-for-byte destination equivalence and reports packing/copy p50, total p95, bytes transferred, operation counts, and host-copy throughput; CI archives the CSV. This is a CPU/direct-buffer simulation, not a GPU-driver benchmark.
- [x] Asynchronous scene uploads: CPU snapshot preparation is queued off-thread; graphics API writes remain on the render thread.
- [x] Parallelize dirty SSBO packing across the bounded CPU worker pool for all five uploader source sets. Independent face, shape, brick-index, occupancy, block-ID, and palette payloads are prepared concurrently; dirty-range ownership is claimed before dispatch and uploaded versions are committed only after the complete task batch succeeds. Render-thread GPU writes remain unchanged. Runtime performance benefit still needs device captures.
- [x] Capture compact 8×8 immutable column snapshots when no multi-block model spill checks are registered; retain the 9×9 west/north halo when required. Preserve per-voxel fluid-height capture and worker-safe snapshot semantics in all four loader profiles.
- [x] Add a repeatable synthetic-world capture benchmark comparing compact and halo snapshots, including client-thread capture p50/p95, world-state reads, and exact per-cell primitive-array payload; this is a controlled microbenchmark, not a real-scene frame-time measurement.
- [x] Add rolling 120-tick snapshot-pipeline telemetry to all four loader cores: per-tick client-thread capture-work p50/p95/p99, per-tick CPU snapshot-processing p50/p95/p99, processed snapshots per tick, and pending-queue high-water mark. Counters are allocation-light and thread-safe; these are instrumentation outputs, not measured performance claims.
- [x] Add rolling 120-upload worker-publication-to-render-upload queue-delay telemetry to all five uploader source sets (including Fabric 1.21.11); merged pending batches retain the oldest publication timestamp. This measures CPU-side handoff delay, not GPU execution.
- [x] Add end-to-end oldest-snapshot-capture-to-render-upload-submission latency telemetry across all five uploader source sets. Preserve the oldest unconsumed processed-batch timestamp through throttled packing and pending-upload coalescing; report rolling p50/p95/p99 and mean.
- [ ] Collect representative in-game captures of snapshot capture, worker processing, queue depth, upload queue delay, capture-to-upload latency, frame time, and GPU pass time on desktop and target mobile renderers.
- Adaptive ray budgets.
  - [x] Add an opt-out A/B switch for adaptive direct ReSTIR candidate counts. The shader uses the full configured budget whenever reprojection, depth, normal, material/albedo, camera-cut, reservoir weight, or age validation fails. Only valid reusable history can reduce fresh candidates; the minimum is one and the configured maximum is preserved.
  - [x] Add matching CPU reference coverage for no-history/full-budget behavior, mature-history reduction, age-based recovery, candidate bounds, and invalid configuration across Fabric, Forge, NeoForge, and Vitrail.
  - [ ] Measure GPU pass time and image/variance quality against the fixed-candidate baseline before treating adaptive mode as a performance win or tuning its thresholds.
- [x] Add opt-in 0.5x and 0.75x ReSTIR GI active-receiver scales while retaining full-resolution receiver/depth/normal/material validation, representative-pixel temporal and spatial reservoir mapping, and edge-aware full-resolution reconstruction. Full-screen compute dispatch is retained with early exits for inactive GI invocations; only active GI receiver work is reduced. Full resolution remains the default; four-loader CPU reference tests cover odd/even and 1-pixel dimensions. GPU timing and in-game image validation remain pending.
- [ ] Compare full-, 0.75x-, and 0.5x-resolution GI at identical scenes, sample budgets, camera paths, and renderer settings; record GPU pass/frame percentiles and image/variance differences before changing defaults.
- [x] Add a strict capture-analysis mode that requires matched 100%, 75%, and 50% variants, pins 100% as the baseline, rejects all metadata differences except GI scale, and reports paired ReSTIR GI and full-frame timing.
- [ ] Collect real target-device captures and paired image-quality/temporal-stability results; keep full resolution as the default until both performance and visual acceptance criteria pass.
- Better acceleration structures.
- [x] Skip unallocated 8×8×8 bricks during transmittance rays with tie-preserving DDA jumps; keep partial-block entry normals consistent and verify packed-reference parity across sparse corridors and diagonal boundaries.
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
- [x] Add machine-readable GPU-capture and paired screenshot comparison tools with CI regression tests; collect actual target-device captures before interpreting the metrics.
- [x] Add a standard-library latest.log telemetry exporter with JSON/CSV output for completed GPU-pass query windows and CPU scan, snapshot, queue, packing, and upload summaries; preserve sample-window counts and units without inventing per-frame data.
- [x] Add an explicitly static-camera temporal image-change analyzer with paired sequence validation and CI tests; moving-camera flicker analysis remains unsupported.
- [x] Add camera-pose/scene-state metadata gating so camera-moving transitions are excluded from raw temporal-difference scoring rather than mislabeled as flicker.
- [ ] Validate the offline block-motion-compensated temporal diagnostic against representative camera pans, parallax, disocclusions, animated content, and real renderer captures before using it as an acceptance metric. Synthetic regressions now also stress in-plane camera rotation with spatially varying block vectors and two-depth parallax with distinct near/far shifts; these do not constitute depth-aware reprojection or real capture validation.
- [x] Require separate GPU vendor/model, graphics API, renderer/backend, driver, shader-pack build, loader, and Minecraft identity fields in every GPU capture CSV; A/B comparisons validate these fields by default.
- [ ] Record actual target-device benchmark captures with this metadata.
- Memory-budget-aware history buffers.
- Separate low-, medium-, and high-performance quality presets.

## 8. Standalone integration cleanup (completed)

The shader-pack and mod integration now use native Softraced lighting only.
Photonics shader modifiers, configuration, detection, fallback paths, and
legacy light-definition parsing have been removed. The bundled definitions
were migrated to `pack/shaders/softraced_lights.json`; custom definitions use
the same native JSON format.
