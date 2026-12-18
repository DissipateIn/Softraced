# Photonics feature-parity audit and implementation plan

**Baseline:** Photonics 0.3.4 unofficial NeoForge 1.21.1 JAR; Softraced main at `465ed79a60f09dabc8661ef4147da2ef6df961f4`.
**Scope:** parity means equivalent user-visible capability and correctness, not line-for-line copying. Preserve Softraced's stronger algorithms where they exceed the reference.

## Confirmed capability matrix

| Feature | Photonics reference | Softraced baseline | Assessment / next action |
|---|---|---|---|
| Direct-light sampling | ReSTIR DI candidate generation, temporal reuse, spatial reuse, selected-sample visibility | ReSTIR DI with scene proposal PDF, optional receiver-aware proposal, temporal surface/identity validation, spatial reuse, disocclusion repair | Core parity present. Compare exact reuse pass count, weights, and visibility edge cases; add deterministic reference tests before changing estimator. |
| Temporal history | Reprojection and surface validation | Reprojection with depth, normal, material, light-identity epoch, age, camera motion checks | Softraced has richer validation. Audit disocclusion and rapid-light-change behavior; retain fast/slow direct histories. |
| Spatial reuse | Multiple neighbor reuse passes | Randomized spatial reservoir reuse plus adaptive radius and disocclusion repair | Verify effective reuse coverage; add dispatch rounds only if benchmarks justify mobile cost. |
| Indirect lighting | Ray-sampled indirect irradiance with temporal accumulation / irradiance cache | Dedicated ReSTIR GI reservoir, temporal + spatial reuse, exact area-measure Jacobian, selected-path visibility and transparent throughput | Softraced is architecturally stronger. Focus on estimator validation, cache/history invalidation, firefly robustness and scene-change stability. |
| Denoising | Variance-guided edge-aware à-trous denoising | SVGF-style temporal moments, spatial variance guide, material/depth/normal/luminance-aware filtering, configurable à-trous passes | Capability present. Compare variance propagation and edge weights; test motion, disocclusion, thin geometry and animated emissives. |
| Handheld lights | Separate hand-light contributions / optional ray handling | Stable independent main/off-hand slots, independent shadow controls, handheld scale, distinct contribution handling | Parity present; preserve independent hands. Test both hands simultaneously and avoid reproducing shared-ray fallback ambiguity. |
| Water / transparency | Transparent and refractive effects in its shader pipeline | Voxelized translucent materials, fluid-surface geometry, Fresnel interfaces, refraction, absorption, bounded interface traversal and transmittance | Softraced has a dedicated voxel transport model. Validate simultaneous boundaries, nested interfaces, total internal reflection and colored-glass throughput. |
| Material / surface response | Surface and block-light integration | Material signatures, partial-shape voxelization, normal handling, albedo/roughness metadata and reactive history rejection | Expand material-class tests for cutout, emissive, animated and modded blocks. |
| Renderer integration | Iris/Sodium-oriented integration in a NeoForge 1.21.1 artifact | Loader-specific shader packkits and capability-gated compute/SSBO integration | Maintain graceful fallback on missing compute/SSBO/custom-image support; test Fabric 1.21.11 and MobileGL/MobileGlues. |

## Ordered engineering work

1. **Correctness baseline:** preserve the ReSTIR reserved-identifier fix; run all shader compiler variants and repair real failures. Track the Vitrail Maven HTTP 429 separately from source failures.
2. **ReSTIR DI parity audit:** compare candidate PDFs, represented sample count M, normalization W, temporal age, spatial reuse rounds, visibility timing, and light identity invalidation against Photonics. Add CPU reference tests for each invariant before changing GLSL.
3. **GI estimator audit:** test temporal/spatial reuse Jacobians, source hit-normal validity, camera cuts, transparent path throughput, and history age. Add deterministic scenes for grazing-angle and disocclusion cases.
4. **SVGF parity:** validate first/second moments, variance estimates, history clipping, fast direct history, and à-trous iteration schedules. Add image-difference tests for edges and moving lights.
5. **Handheld-light correctness:** test main-only, offhand-only, both hands with different colors/intensities, shadow toggles, enchantment-colored emission, and hand animation.
6. **Material and transport parity:** build a test matrix for cutout, partial geometry, colored glass, water surfaces, water volumes, simultaneous voxel-boundary crossings, and mixed transparent/opaque paths.
7. **Performance parity:** benchmark GPU time, ray counts, SSBO bandwidth, history memory, and quality at 0.5x/0.75x/1.0x GI resolution. Keep feature-preserving adaptive quality controls; do not silently remove effects.
8. **Target validation:** run Fabric 1.21.11 shader compile and integration tests, then device captures from Zalith Launcher / MobileGL (Dimensity 8400, 12 GB). CI compilation is not a substitute for runtime validation.

## Guardrails

- Review the embedded `LICENSE_Photonics` and attribution terms before reusing code; preserve required notices and comply with its terms.
- The JAR is a NeoForge 1.21.1 port, not a Fabric 1.21.11 runtime dependency.
- Do not regress Softraced's dedicated ReSTIR GI reservoir, SVGF, adaptive GI resolution, translucent voxel transport, or independent hand-light contributions for superficial source parity.
- No performance or visual improvement is verified without reproducible benchmarks or image/runtime evidence.
