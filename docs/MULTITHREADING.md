# Softraced CPU multithreading

## Snapshot-based scan pipeline

The client thread is the only thread that reads live Minecraft world state. For each scheduled 8×8 column it captures a bounded immutable snapshot containing:
- primitive position/state-index data and opaque local state tokens (no BlockState, ClientLevel, block entity, or other Minecraft object is passed to workers);
- deep-copied BlockData descriptions, including collision boxes, face colours, and material values;
- a one-block west/north halo used by multi-block-model spill checks;
- the world-window generation used to reject stale work after dimension changes, window shifts, or resets.

The low-priority coordinator drains these snapshots while holding the shared engine lock. It performs block classification, shape registration, voxel-grid updates, and light collection. Full SSBO snapshots and incremental dirty-buffer payloads are then packed through the bounded CPU pool. Dirty face, shape, brick-index, occupancy, block-ID, and palette payloads are independent tasks; dirty ranges are claimed before dispatch, and uploaded-version counters advance only after the complete task batch succeeds. The render thread continues to own Iris/Oculus/Vitrail lifecycle calls and all graphics API uploads.

This moves the expensive pure engine work after world capture off the client/render thread without ever reading the live world from a worker. Snapshots are bounded (16 queued columns) so a slow device cannot accumulate unbounded memory or stale scan work. When the queue is full, new scan columns are deferred and revisited by the rolling cursor.

## Worker policy

- Coordinator thread: daemon, below-normal priority, paced at 50 ms.
- CPU packing pool: max(1, min(4, availableProcessors - 1)) workers by default, with an explicit cap of 8. Independent full and dirty SSBO payloads use this same bounded pool; no nested worker-pool waits are introduced.
- Packing queue: bounded at 32 tasks. Saturation uses caller-runs backpressure only from the coordinator, never from the render thread.
- Snapshot queue: bounded at 16 columns.
- Snapshot descriptions are copied and deduplicated on the client thread. Worker jobs only receive Softraced-owned immutable values and opaque local tokens.
- A shared engine lock serializes snapshot capture, engine mutation, worker processing, and packing.
- Results from a previous window/world generation are discarded.
- Task result order is deterministic; failed packing tasks fail the batch rather than publishing partial SSBO data.

## Thread ownership invariants

| Operation | Thread |
| --- | --- |
| Minecraft world reads and BlockState-to-BlockData description | Client/game thread |
| Snapshot voxel classification, shape rasterization/registration, voxel-grid mutation, light collection | Softraced coordinator worker under engine lock |
| Full and dirty-range SSBO byte-buffer packing | Softraced CPU worker pool under engine lock; independent payloads execute concurrently |
| Iris/Oculus/Vitrail holder discovery and lifecycle | Render thread |
| SSBO / GPU buffer writes | Render thread |
| GPU compute execution | GPU / shader pipeline |

No worker task may call Minecraft world APIs, resource managers, OpenGL, Vulkan, RenderSystem, Iris, Oculus, or Vitrail APIs.

## Validation and remaining work

Core self-tests validate snapshot token isolation, deep copies of mutable geometry/material arrays, halo dimensions, generation tags, bounded task-pool construction, concurrent worker execution, deterministic result order, packed-buffer layouts, and full-versus-incremental dirty-packing behavior across Fabric, Forge, NeoForge, and Vitrail.

The Fabric test source set provides `./gradlew benchmarkColumnSnapshots`, a synthetic-world microbenchmark that compares compact 8×8 capture with the 9×9 halo layout. All four loader cores also emit rolling 120-tick snapshot-pipeline telemetry: per-tick client-thread capture-work p50/p95/p99, per-tick CPU snapshot-processing p50/p95/p99, average processed snapshots per tick, and the maximum pending-queue depth observed in the window. Capture and processing counters use atomic accumulation because capture and worker processing may run on different threads. The runtime values must be collected in actual scenes before making performance claims. The synthetic benchmark reports capture p50/p95, world-state reads, captured cells, and the exact primitive payload of the per-cell `int[]` and `float[]` arrays. The byte count excludes JVM headers, object references, copied `BlockData`, and allocator effects; synthetic timings are not representative of Minecraft frame time.

All five uploader source sets (Fabric, Fabric 1.21.11, Forge, NeoForge, and Vitrail) also report a rolling 120-upload publication-to-render-upload queue-delay p50/p95/p99 and average. When pending batches are merged, the oldest publication timestamp is retained so the metric includes the wait experienced by the oldest carried update. This is CPU-side handoff latency ending when the render thread begins upload submission; it does not measure GPU execution or fence completion. The full snapshot pipeline's real-scene performance still needs measurement. They additionally report a rolling 120-sample oldest-snapshot-capture-to-render-upload-submission latency p50/p95/p99 and mean. The engine timestamps the first capture in a pending snapshot batch, carries that timestamp through completed worker processing and throttled packing, and preserves the oldest timestamp when packed updates are coalesced. This end-to-end metric includes snapshot processing, worker/packing delay, pending-upload wait, and CPU-side upload submission start; it does not measure GPU execution, GPU completion, or presentation latency. The capture timestamp is consumed only when a packed update is produced, so throttled/no-op preparation does not discard it. Capture time remains on the client thread; classification, shape rasterization, grid mutation, and packing move to workers. Record client-thread capture p50/p95/p99, worker processing p50/p95/p99, queue depth, frame-time p50/p95/p99, and end-to-end scan-to-upload latency on identical in-game scenes.

MobileGL/MobileGlues and Vulkan still require in-game testing. The renderer upload path remains on the render thread to preserve compatibility constraints.