# Softraced CPU multithreading

## Scope of the first implementation

Softraced uses a two-stage CPU preparation pipeline:

1. The client/game thread scans the live Minecraft world and updates the mutable engine state. This stays on the owning Minecraft thread; no `ClientLevel`, block entity, resource manager, texture, or other live game object is passed to worker tasks.
2. A low-priority coordinator worker takes the engine lock and prepares upload data. Independent SSBO byte-buffer packing operations (faces, shapes, brick index, occupancy, block IDs, and palette) are dispatched to a bounded CPU task pool.
3. The render thread polls and uploads completed buffers. Iris/Oculus/Vitrail bridge calls and all GL/Vulkan-facing operations remain on the render thread.

This is deliberately narrower than parallelizing world scanning or shader execution. The first milestone moves expensive independent CPU serialization off the render thread while preserving Minecraft and graphics API thread ownership. Parallel world scanning requires a separate immutable world-snapshot design and is not enabled by this change. The legacy `multiThread` JSON field remains forced off because it represented unsafe live-world scanning; it is not the switch for this safe CPU packing pool.

## Worker policy

- The coordinator is a daemon thread at below-normal priority and runs at a 50 ms cadence.
- CPU packing uses a fixed-size pool sized to `max(1, min(4, availableProcessors - 1))`.
- The pool has a bounded queue (32 tasks). If saturated, work executes on the background coordinator as backpressure; it never falls back to the render thread.
- Tasks return results in submission order, and a failed task fails the packing operation rather than publishing a partial buffer set.
- Packed results carry a pipeline/world generation. Results from before a holder change, world change, or explicit invalidation are discarded.
- The worker uses the engine lock already shared with client-thread engine updates. The lock is held until all packing subtasks complete, so their input arrays remain stable during serialization; the tasks do not require a separate immutable world snapshot.

## Thread ownership invariants

| Operation | Thread |
| --- | --- |
| Minecraft world reads and voxel-grid mutation | Client/game thread |
| Engine-data serialization under the engine lock | Softraced coordinator + CPU pool |
| Iris/Oculus/Vitrail holder discovery and lifecycle | Render thread |
| SSBO / GPU buffer writes | Render thread |
| GPU compute execution | GPU / shader pipeline |

No worker task may call Minecraft world APIs, OpenGL, Vulkan, RenderSystem, Iris, Oculus, or Vitrail APIs.

## Validation and remaining work

The self-test harness checks bounded pool construction, task execution, and deterministic result ordering on Fabric, Forge, NeoForge, and Vitrail. Loader CI must pass before merging.

This does not yet prove a frame-time improvement. Measure CPU packing p50/p95/p99, render-thread frame time, queue depth, and upload submission time on identical scenes before and after the change. The next stage can move selected pure CPU stages onto immutable snapshots only after their data ownership and invalidation semantics are covered by tests. MobileGL and MobileGlues still require in-game testing; the graphics upload path remains on the render thread to preserve their constraints.