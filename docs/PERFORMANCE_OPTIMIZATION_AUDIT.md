# Softraced Performance Optimization Audit

This audit prioritizes optimizations that preserve the complete rendering feature set. No effect is removed, no quality control is silently reduced, and the existing SSBO sizes and bindings remain unchanged.

## Implemented

### 1. Category-level incremental SSBO packing

The uploader now tracks independent source versions for:
- Voxel occupancy and block-ID payloads.
- Sparse brick-index mapping.
- Partial-block shape data.
- Palette/material data.
- Per-face colour data.

A normal voxel edit repacks occupancy and block IDs; allocating or freeing a brick additionally repacks the brick index. Shape, palette, and face buffers are rebuilt only when their own source changes. A full parallel pack remains available when every category is dirty or the pipeline epoch is invalidated.

Biome tint mutations now pass through version-aware palette methods, so tint changes cannot be missed by the incremental uploader.

### 2. Conditional column snapshot halo

Columns use an 8×8 snapshot when multi-block model spill checks are inactive. The 9×9 neighbour halo is captured only when multi-block models require it. This reduces horizontal snapshot cells and associated world-state lookups from 81 to 64 per vertical layer (about 21%) in the common no-multi-block-model case.

### 3. Shape deduplication

ShapeTable previously constructed a large `Arrays.toString(mask)` key for every registration attempt. It now uses a compact key containing palette ID, precomputed hash, and array-content equality. Existing shape IDs and mask layout are unchanged.

### 4. Sparse-window shift allocations

VoxelGrid window shifts no longer allocate both a shifted index array and a separate used-slot array. The existing index is cleared and repopulated from one retained snapshot while a single retention bitmap tracks slots. Brick ownership and slot-reuse semantics are unchanged.

### 5. Fluid-height reflection lookup

Native fluid-height methods are resolved once per runtime class combination and cached. Snapshot capture uses the cached BlockData description and passes the original state handle to the loader override, avoiding repeated method scans and duplicate state classification.

## High-value remaining opportunities

| Priority | Opportunity | Expected benefit | Correctness constraints |
|---|---|---|---|
| High | Dirty-brick/range SSBO uploads | Reduce transfer bytes beyond category-level repacking, especially for the large block-ID buffer | Requires backend-specific range writes, lifetime fencing, and parity across Iris/Oculus/Vitrail |
| High | Empty-brick skipping in transmittance and water-interface traversal | Avoid per-voxel DDA work through sparse empty regions | Must preserve exact edge/corner crossings, water entry/exit, Fresnel, and Beer–Lambert path lengths |
| High | Chunk/section revision caching | Avoid recapturing unchanged columns | Must invalidate on block updates, resource/model reloads, dimension changes, and lighting/material changes |
| Medium | Reusable direct ByteBuffers and pooled snapshot storage | Reduce allocation/GC pressure during frequent updates | Must not recycle buffers still referenced by pending uploads or worker tasks |
| Medium | Adaptive worker scheduling | Reduce contention with the game/render threads on mobile CPUs | Use measured CPU/GPU timings; do not drop features or lower estimator quality |
| Medium | Tile/cluster light proposals | Amortize receiver-aware light selection across pixels | Preserve exact proposal PDFs, uniform support, and reservoir normalization |
| Medium | GPU-side profiling of water traversal and SVGF | Identify real bottlenecks before changing shader quality or pass scheduling | Compare on desktop and GLES/MobileGL; include thermal steady-state measurements |

## Validation status

- The implementation includes deterministic tests for dirty-version propagation, shape deduplication parity, compact snapshots, fluid-height capture, partial-fluid absorption, and packed-buffer parity.
- CI compilation and CPU tests do not establish runtime performance.
- Zalith Launcher 2 / MobileGL on the MediaTek Dimensity 8400 remains an explicit device-validation target. No MobileGL or MobileGlues runtime certification is claimed.
