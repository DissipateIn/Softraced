# Water transport

This document describes the water-like fluid transport path currently implemented in Softraced.

## Geometry and capture

- Loader adapters query native fluid-state height when available. The generic `WorldView` fallback derives height from `height`, `amount`, or `level` state properties and stacked same-fluid cells.
- Fluid heights are captured into immutable column snapshots on the world thread; worker-side tracing does not query live Minecraft world state.
- The per-voxel surface height is quantized to 4 bits (1/15-block increments) in the upper nibble of the existing 16-bit voxel ID. The low 12 bits remain the palette ID, so the palette/SSBO ABI is unchanged.
- Each fluid voxel reconstructs four bilinear top-surface corners from the quantized heights of adjacent same-fluid voxels. A same-fluid voxel above forces the shared corner to full height; high-level cells also preserve a full corner. This produces continuous approximate flow slopes without adding a buffer or changing the SSBO ABI.
- Waterlogged solids are not reclassified as full fluid voxels. Their collision geometry remains in the voxel shape path. The fluid volume inside a waterlogged solid is not yet represented as a second independent medium.

## Optical transport

- The palette alpha channel uses a negative sentinel for fluid voxels. The RGB channels store wavelength-dependent Beer-Lambert absorption coefficients derived from the fluid's linear map colour.
- Transmission integrates the actual distance traveled below the local fluid surface: `T = exp(-sigma * distance)`. A ray above a partial-height fluid surface receives no fluid absorption.
- Air/fluid interfaces use unpolarized dielectric Fresnel reflectance with a fixed water-like index of refraction of 1.333. Entry and exit losses are applied independently.
- Snell refraction is used for the transmitted GI branch. Total internal reflection is handled explicitly.
- The non-ReSTIR GI path is bounded to four fluid interfaces. Reflected branches are single-bounce; this is not a caustics or multi-bounce fluid solver.
- ReSTIR GI stores initialized source-side outgoing radiance and keeps receiver visibility/transmittance out of reusable reservoir payloads. Its reusable path remains straight-line; water-specific reflected/refracted endpoints require a receiver-independent estimator and correct Jacobian/weighting, so they remain future work.

## Current limitations

- Fluid source heights remain quantized to 1/15 block; bilinear corner averaging therefore approximates native fluid geometry rather than reproducing arbitrary custom meshes exactly. Animated waves, per-vertex flow vectors, and sub-voxel fluid meshes are not represented.
- Non-lava modded fluid states use the same water-like IOR unless their block state is explicitly waterlogged. Per-fluid IOR and absorption overrides are not yet configurable.
- Waterlogged blocks preserve solid collision geometry, but their embedded fluid is not separately traced.
- Runtime validation in Minecraft, including MobileGL and MobileGlues, remains separate from CI and has not been certified by this code change.

## Regression coverage

The offline loader-profile tests cover state-derived and native fluid heights, snapshot preservation, per-voxel height packing, wavelength-dependent absorption, partial-height paths, normal and oblique Fresnel losses, total internal reflection, Snell refraction, sloped-corner reconstruction, bilinear ray/surface intersections, exact-surface entry/exit, packed-buffer parity, transparency modes, and waterlogged slab geometry.
