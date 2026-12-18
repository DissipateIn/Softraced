# Softraced Shader Integration Contract

**Contract ID:** `org.softraced.shader-integration`  
**Contract version:** `1.0.0`  
**ABI magic:** `0x53520001`  
**Machine-readable manifest:** `shaders/softraced_integration.json`

This document defines the boundary between the Softraced client mod and a compatible Iris/Oculus-style shader pack. The manifest is copied into the canonical shader pack and each loader packkit. The contract is versioned independently from the mod's release number.

## Compatibility and versioning

- Contract major version changes when an existing field, binding, stride, buffer meaning, or lifecycle guarantee becomes incompatible.
- Minor versions may add optional capabilities without changing the ABI.
- Patch versions may clarify requirements or fix documentation without changing behavior.
- The current ABI is identified by the shared scene magic `0x53520001`. The CPU constant `SrLayout.SCENE_MAGIC` and shader constant `SR_MAGIC` must remain identical.
- The mod's runtime gate checks that all seven required SSBOs exist and have the exact byte sizes for the selected normal/wide profile. Missing or mismatched buffers disable Softraced uploads and leave the shader pack's ordinary lighting path active.
- The shader-side `srActive()` additionally checks the scene magic and the active flag in `srEye.w`; a mismatched or inactive scene returns no Softraced contribution.
- The JSON manifest is parsed by each loader's runtime contract reader before uploads begin. Unknown contract IDs, unsupported major versions, missing required capabilities, malformed JSON, and incompatible ABI magic fail closed; the independent seven-buffer size check still applies.
- A missing manifest is treated as a legacy pack, not as a v1 declaration. Legacy packs may upload only after all existing SSBO-size checks pass; their optional capabilities are reported as unavailable and each documented fallback is logged when the pipeline is first resolved. Pack changes and uploader invalidations force a fresh manifest assessment.
- For v1 manifests, each optional capability has an explicit `enabled` boolean. Missing or false optional declarations do not disable the required voxel-lighting integration; the runtime reports the manifest's fallback text. The shader pack remains responsible for implementing that fallback in its own program conditions.

A future incompatible ABI must use a new magic and major contract version. Do not silently repurpose an existing field.

## SSBO ABI

All bindings use `std430` and are read-only in shaders.

| Binding | Buffer | Layout |
|---:|---|---|
| 2 | Faces | `MAX_PALETTE × 6` vec4 face colours |
| 3 | Shapes | 256 entries × 132 uints; palette ID plus 16³ occupancy mask |
| 4 | Brick index | signed int per 8³ brick; 0 empty, otherwise slot + 1 |
| 5 | Occupancy | 48 uints per pooled brick: opaque, translucent, partial masks |
| 6 | Block IDs | 256 uints per pooled brick; two packed u16 IDs per uint |
| 7 | Scene | 3 vec4 header/origin/eye values, followed by 512 light records |
| 8 | Palette | 2 vec4 values per palette entry: colour/opacity and emission |

The scene header is `uvec4(magic, lightCount, frame, lightIdentityEpoch)`. It is followed by `ivec4(windowOrigin)`, then `vec4(eyeLocal, activeFlag)`. Each light is three vec4 values: position/radius, colour/intensity, and flags/proposal data.

### Buffer sizes

| Buffer | Normal window | Wide window |
|---|---:|---:|
| Faces (2) | 393,216 B | 393,216 B |
| Shapes (3) | 135,168 B | 135,168 B |
| Brick index (4) | 65,536 B | 262,144 B |
| Occupancy (5) | 1,179,648 B | 3,932,160 B |
| Block IDs (6) | 6,291,456 B | 20,971,520 B |
| Scene (7) | 24,624 B | 24,624 B |
| Palette (8) | 131,072 B | 131,072 B |

Normal profile covers 256×128×256 blocks with 6,144 pooled bricks. Wide profile covers 512×128×512 blocks with 20,480 pooled bricks. The selected mod option and shader-pack option must agree.

### Packed block IDs and fluid geometry

Each Block IDs entry remains a 16-bit value. The low 12 bits contain the palette ID for ordinary opaque/translucent voxels, or the shape ID for partial voxels. For water-marked translucent voxels, the upper four bits contain a quantized local fluid height: values 1–15 decode to `height = q / 15`; zero retains the legacy full-cube interpretation. Non-fluid IDs keep the upper nibble clear.

Water is identified by the existing negative palette-opacity sentinel. Its palette RGB stores Beer–Lambert absorption coefficients. All palette lookups mask the low 12 bits, and the CPU reference, packed-buffer mirror, and GLSL readers decode the same upper-nibble height. This uses previously unused ID bits: it does not change bindings, strides, buffer sizes, or the scene ABI magic. Older shader packs that ignore the upper nibble retain their full-cube fluid fallback.

## Buffer lifecycle and threading

1. The render thread resolves the active pipeline's SSBO holder.
2. The uploader validates all seven buffer sizes. An absent or incompatible holder fails closed; it does not attempt partial uploads.
3. CPU packing reads the voxel grid, palette, shapes, and scene state. It may be prepared away from the render thread only while the engine lock is held.
4. Prepared buffer sets are tagged with an uploader epoch. Pipeline changes and invalidations advance the epoch; stale pending sets are discarded.
5. The worker may publish packed byte buffers, but only the render thread writes them to GPU buffers.
6. The scene header carries the ABI magic and current light identity epoch. The eye active flag is false while Softraced is paused or a GUI is open.

OpenGL/Vulkan-specific buffer access stays behind the loader's renderer bridge. The CPU/GPU data layout must not depend on the graphics backend.

## Compute entrypoints and temporal history

The world deferred compute wrappers are scheduled in suffix order `deferred4_a` through `deferred4_g`:

| Stage | Shared shader | Wrapper | Condition |
|---|---|---|---|
| Voxel trace / direct lighting | `Softraced_trace.comp` | `deferred4_a.csh` | `SOFTRACED_ENABLED` |
| Direct temporal reservoir | `Softraced_restir_a.comp` | `deferred4_b.csh` | `SR_RESTIR` |
| Direct spatial reuse and shading | `Softraced_restir_b.comp` | `deferred4_c.csh` | `SR_RESTIR` |
| Indirect reservoir | `Softraced_restir_gi.comp` | `deferred4_d.csh` | `SR_RESTIR_GI && SR_GI_ENABLED` |
| Filter reconstruction | `Softraced_filter.comp` | `deferred4_e.csh` | `SOFTRACED_ENABLED` |
| À-trous denoising | `Softraced_atrous.comp` | `deferred4_f.csh`, `deferred4_g.csh` | `SR_SVGF_PASSES` |

The pack owns the actual dispatch schedule and image bindings. Keep the shared program and wrapper names synchronized. The wrappers exist in Overworld, Nether, and End profiles. The ReSTIR GI shader retains a full-screen `workGroupsRender` dispatch for renderer portability. It exits non-representative invocations before receiver reconstruction, temporal/spatial reservoir work, or GI visibility evaluation. This reduces active GI work but does not reduce the number of dispatched workgroups; a future indirect-dispatch path would be needed for that additional saving.

### Adaptive ReSTIR GI resolution

`SR_GI_RENDER_SCALE` selects the active ReSTIR GI receiver density (`100` full resolution, `75`, or `50`). Full resolution is the default. The trace pass still evaluates direct lighting at every screen pixel, but runs the expensive GI sample only at representative pixels on the selected GI grid. The indirect-reservoir pass maps the active invocation subset to a stable full-resolution receiver pixel. The full dispatch is retained, and non-representative invocations return immediately. Temporal reprojection, spatial reuse, disocclusion repair, material checks, and depth/normal validation operate on those full-resolution receivers; reprojected history coordinates are snapped to the representative grid before reservoir access. Reservoir and history images retain their existing full-resolution allocations and side-by-side parity layout, avoiding an ABI or binding-count change. The filter pass reconstructs sparse GI at full resolution using bilinear weights gated by receiver depth, normal, and material agreement, with a nearest-compatible-neighbour fallback at edges. The SVGF passes continue to operate at full resolution. Lower scales are opt-in and require GPU timing plus visual validation for disocclusion, moving geometry, camera cuts, and thin geometry before becoming a default.

Direct ReSTIR spatial reuse may run one, two, or three sequential dispatches (`SR_RESTIR_SPATIAL_ROUNDS`). Round 1 reads the current-frame temporal reservoir half and writes `sr_spatial_res_image`; round 2 reads that scratch image and writes the current-frame half of `sr_res_image`; round 3 reads that current-frame half and writes the scratch image. Only the final configured round shades the selected light into `sr_raw_dir_image`. The extra full-resolution `rgba32f` scratch image is allocated only when `SR_RESTIR_SPATIAL_ROUNDS` is greater than one, avoiding its memory cost in the mobile default. At 1920×1080 it occupies 31.6 MiB (33.2 MB) before driver overhead. It does not alter the SSBO ABI or temporal-history halves. Wide disocclusion recovery is applied only in round 1 to avoid multiplying its candidate budget.

Temporal images use side-by-side parity halves to avoid requiring extra image bindings on older renderers. Direct reservoirs use `rgba32f`; the canonical pack stores its packed receiver normal in `y`, while the minimal loader packkit reserves `y` for host-owned surface metadata. Both encode integer represented-sample count plus `age/64` in `z`, and keep `W` in `w`. The canonical settings bound represented samples to 156: each spatial round caps the current reservoir and each incoming neighbor to 12 represented samples; round one can merge at most 6 spatial plus 6 disocclusion neighbors, so `(1 + 6 + 6) × 12 = 156`. The temporal stage is bounded by 32 fresh candidates plus 12 history samples (44). The 156 maximum keeps `M` below 256 so float32 retains every `1/64` age increment. GI reservoir metadata uses the existing `gres1.w` channel. Camera cuts invalidate previous-frame reuse. Direct and GI reservoir age limits are independent controls. A shader-pack update that changes image format, parity mapping, or metadata encoding requires a contract compatibility review.

## Capabilities and fallback behavior

The manifest declares the following optional capabilities. Absence of an optional capability must degrade quality or disable that effect; it must not corrupt the SSBO ABI or prevent the rest of the shader pack from rendering.

| Capability | Macro | Fallback |
|---|---|---|
| Translucent transmittance | `SR_CAP_TRANSLUCENT_TRANSMITTANCE` | Opaque shadow visibility |
| ReSTIR direct | `SR_CAP_RESTIR_DIRECT` | SIMPLE direct-light sampling |
| ReSTIR GI | `SR_CAP_RESTIR_GI` | Direct lighting without ReSTIR indirect bounce |
| SVGF | `SR_CAP_SVGF` | Unfiltered lighting output |
| Handheld shadow controls | `SR_CAP_HANDHELD_SHADOW_CONTROLS` | Handheld lights remain unshadowed |
| Enchantment-glint lighting | `SR_CAP_ENCHANTMENT_GLINT_LIGHTING` | Vanilla enchantment glint |

The base voxel-lighting ABI and scene-magic check are required. Optional shader features are advertised separately so a compatible pack can omit them and retain a safe fallback. The capability macros in `sr_buffers.glsl` and the manifest must agree.

## Validation requirements

CI must verify:
- Manifest contract ID/version, ABI magic, SSBO bindings, capacities, and profile sizes.
- Equality of canonical and loader-packkit manifests and capability declarations.
- Equality of Java `SrLayout` constants and GLSL buffer declarations.
- Compilation of all active compute shaders and armor-glint stages.
- Existing loader self-tests and CPU reference tests.

CI compilation does not prove runtime correctness. Each renderer backend still needs in-game validation for buffer allocation, dispatch order, history parity, and fallback behavior. MobileGL/MobileGlues and Vulkan need explicit runtime coverage.
