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

## ReSTIR GI estimator correctness pass

The ReSTIR GI implementation was corrected to remove several sources of systematic energy bias:

- Initial GI directions are sampled from a cosine hemisphere around the geometric normal. The reservoir's initial weight now uses the matching proposal PDF, `p(ω)=max(dot(Ng,ω),0)/π`. This avoids folding/mirroring directions across the geometric horizon while still pretending the proposal was an ordinary cosine distribution.
- Reservoir reuse uses the un-clamped area-measure Jacobian `(cosNew / distanceNew²) / (cosOld / distanceOld²)`. Invalid back-facing mappings are rejected, but valid positive ratios are no longer clipped to an arbitrary range.
- Removed the hard `W <= 64` firefly clamp. It truncated high-energy samples and biased the estimate downward.
- Removed heuristic temporal/source motion confidence fades. Reused history is either accepted by surface validation or rejected; valid candidate energy is not silently faded.
- The `M` history cap now preserves the normalized reservoir weight `W`. Scaling `W` upward while also reducing `M` inflated the estimator when that reservoir was reused.
- Visibility is evaluated on the selected sample and multiplied into its contribution. An occluded selected sample is no longer replaced by the fresh sample after selection, which changed the reservoir selection probabilities.
- Reservoirs store outgoing hit radiance only. After selection, every selected path (fresh or reused) receives visibility and translucent-segment throughput exactly once from the destination receiver, including sky-direction paths over the configured GI distance. This avoids both source-path attenuation being reused twice and visibility being skipped for a fresh transparent path.
- Reservoir selection tracks whether the selected candidate is the fresh sample, rather than guessing from equal hit positions.

These changes address identified estimator errors, but they do not make Softraced a general unbiased path tracer. The current integrand remains a one-bounce diffuse GI approximation with a finite `SR_GI_DISTANCE`, the current voxel/material representation, and receiver-compatibility filters. Runtime convergence and visual validation are still required. Avoid reintroducing hard weight clamps or arbitrary reuse confidence multipliers; reduce variance with better proposal sampling, more candidates, and denoising instead.

## Remaining parity work

### Handheld lights
- [x] Preserve main-hand and offhand identity in the existing stable scene slots (slot 0 = main hand, slot 1 = offhand); no SSBO ABI change is required.
- [x] Add independent main-hand/offhand shadow controls. The policy is applied consistently to SIMPLE direct lighting, ReSTIR direct visibility, and the block-light GI bounce; ordinary world lights retain their existing traced-shadow flag.
- [x] Add optional dynamic block-light illumination to the armor enchantment-glint pass, with a separate enable toggle and colored light-strength control.
- [x] Capture each hand's enchantment-glint state and create a separate violet held-light contribution in reserved scene slots 2/3, without recolouring the native held light.
- [x] Reserve four stable handheld slots (main hand, offhand, main-hand glint, offhand glint); the existing SSBO ABI remains unchanged.

### ReSTIR and denoising
- [x] Expose the ReSTIR GI represented-history cap as `SR_RESTIR_GI_MCAP` (default 20, bounded by the 5-bit reservoir metadata range).
- [x] Extend SVGF `SR_SVGF_PASSES` to 1–5 iterations. The three-pass default is preserved; extra stages ping-pong between history and scratch images, while two- and four-iteration schedules use a copy/finalize dispatch to avoid in-place image read/write races. Five-pass mode adds dilation radii 8 and 16; performance and image quality still require runtime benchmarking.
- [x] Store a 6-bit GI reservoir age in the existing `gres1.w` metadata channel; `SR_RESTIR_GI_MAX_AGE` (default 32 frames) rejects stale temporal and reprojected spatial samples while preserving the represented-sample cap. The metadata uses 6-bit octahedral normal coordinates and a finite float bit-pattern tag so the full payload survives `rgba32f` storage.
- [x] Detect camera cuts from translation (16-block threshold) or view-direction discontinuity (cosine below 0.5); direct and GI temporal reuse is disabled for that frame, while current-frame spatial recovery remains available.
- [x] Add an independent direct-light reservoir age limit (`SR_RESTIR_MAX_AGE`, default 32 frames); age is stored losslessly in the fractional part of the existing `M` channel, stale temporal and spatial samples are rejected, and selected temporal history increments age. Camera cuts continue to disable previous-frame reuse.
- [x] Add validator round-trip tests for direct-light `M`/age packing and the GI metadata age/normal/sample bit layout.
- [x] Add CPU reference tests for direct-reservoir age boundaries (31 reusable → 32, 32 expired), selected-sample age propagation, spatial expiry, camera cuts, invalid reprojection, depth/normal/material disocclusion, and spatial/disocclusion radius boundaries; shader validation asserts that the GLSL passes retain the corresponding guards. Live GPU/runtime behavior remains unverified.
- [ ] Benchmark all controls on low-, mid-, and high-end GPUs before changing defaults.

- [ ] Validate sequential ReSTIR Direct spatial reuse: `SR_RESTIR_SPATIAL_ROUNDS` exposes 1–3 ordered rounds (mobile default 1); each round consumes the preceding round's reservoir through a separate intermediate `rgba32f` image, caps the current and incoming represented counts proportionally to preserve `W`, preserves selected reservoir age, and performs wide disocclusion repair only once. The Photonics-level quality configuration is 32 candidates, 3 rounds, 5 neighbors per round, a 10-pixel radius, 32-frame history, and 5 SVGF iterations; it remains opt-in pending shader CI and device profiling. Multi-round mode allocates one extra full-resolution `rgba32f` image (31.6 MiB at 1080p).

### 3D model discovery
- [x] Discover MagicaVoxel assets in the active shader pack at `shaders/softraced_models/<namespace>/<block>.vox` for both folder and ZIP packs.
- [x] Reload discovered models when the active shader pack changes or `/softraced reload` runs.
- [x] Discover native Minecraft resource-pack models at `assets/<namespace>/softraced_models/<block path>.vox`; the resource manager applies enabled-pack priority.
- [x] Resolve model precedence as native resource pack < active shader pack < explicit `config/softraced.json` mappings.
- [x] Detect native model content changes on a two-second polling interval and rebuild the model set / voxel window; `/softraced reload` also rebuilds it.
- [x] Apply explicit `config/softraced.json` block-model mappings after pack-provided models so user mappings override them.
- [x] Add cross-loader tests for folder and wrapped-ZIP discovery, malformed VOX headers, namespace collisions, oversized files, and the 256-model cap. Shader-pack loading is bounded to 2 MiB per model and 16 MiB total, scans at most 4,096 candidate files, and ignores symbolic-link files.

### Light and voxel capacity
- [x] Expose the global uploaded-light limit through the in-game settings UI and JSON configuration (32–508 world lights, four slots reserved for handheld and enchantment-glint contributions).
- [x] Expose a structured `SrEngine.capacityDiagnostics()` snapshot for light candidates/selection, per-chunk and global drops, invalid/range-culled lights, reserved light-slot usage, palette occupancy/overflow, shape-table occupancy/overflow, and voxel-brick occupancy/drop count.
- [x] Emit the same capacity snapshot alongside the existing 120-tick world-scan performance summary; diagnostics are cumulative where overflow counters are concerned and do not change selection or allocation policy.
- [x] Add deterministic selection accounting tests for per-chunk/global caps and bounded-capacity exhaustion tests for the light selector, palette, shape table, and voxel-brick pool.
- [ ] Add runtime/GPU dense-scene stress runs and validate diagnostics under real GPU/runtime load; CPU regression tests now exercise a 600-light selection set and a 512-brick window against a 32-brick pool.

### Shader-pack integration
- [x] Publish the versioned `org.softraced.shader-integration` 1.0.0 manifest and contract documentation for SSBO layout, buffer lifecycle, compute entrypoints, temporal history, and optional capability flags.
- [x] Add CI checks comparing the manifest with Java `SrLayout`, canonical/loader GLSL declarations, bufferObject sizes, and compute wrapper entrypoints; existing runtime size/magic checks fail closed for incompatible required ABI.
- [x] Parse the versioned manifest at runtime across Fabric 26.3/1.21.11, Forge, NeoForge, and Vitrail. Reject malformed/unknown-major/incompatible required ABI declarations; preserve the independent seven-SSBO size gate; accept absent manifests as legacy only behind the old ABI checks; report missing/disabled optional features with their documented fallback.

## Validation policy

CI shader compilation and loader self-tests are necessary but not sufficient. In-game validation is still required for transparency appearance, handheld glint, resource-pack model reloads, dense light scenes, and renderer-specific shader integration. MobileGL/MobileGlues and Vulkan require their own runtime test matrix.
