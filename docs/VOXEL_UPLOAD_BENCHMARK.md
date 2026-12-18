# Voxel SSBO upload benchmark

## Run metadata

- Workflow run: [#50203702157](https://github.com/DissipateIn/Softraced/actions/runs/50203702157)
- Tested commit: `9fa3db17e3e51b617a688f24f5348b90e17155f4`
- Date: 2026-12-18
- Command: `cd fabric && ./gradlew benchmarkVoxelUploads`
- Initial workload set: 0%, 1%, 5%, 10%, 25%, 50%, 75%, and 100% changed voxel slots, using contiguous changes only. This is the baseline for the expanded multi-range benchmark.
- Compared buffers: brick index, occupancy, and block IDs.
- Every scenario verified byte-for-byte equality between the full-upload and partial-upload destination buffers.

## Results

Each full update transferred 7,536,640 bytes in three operations.

| Changed slots | Full bytes | Partial bytes | Bytes saved | Full total p50 | Partial total p50 | Full total p95 | Partial total p95 |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 0% | 7,536,640 | 0 | 100.000% | 4.209 ms | 0.010 ms | 4.475 ms | 0.036 ms |
| 1% | 7,536,640 | 75,516 | 98.998% | 4.163 ms | 0.089 ms | 4.268 ms | 0.118 ms |
| 5% | 7,536,640 | 375,144 | 95.022% | 4.136 ms | 0.210 ms | 4.248 ms | 0.264 ms |
| 10% | 7,536,640 | 749,072 | 90.061% | 4.155 ms | 0.391 ms | 4.381 ms | 0.578 ms |
| 25% | 7,536,640 | 1,870,848 | 75.177% | 4.114 ms | 1.019 ms | 4.231 ms | 1.125 ms |
| 50% | 7,536,640 | 7,477,248 | 0.788% | 4.121 ms | 4.060 ms | 4.185 ms | 4.122 ms |
| 75% | 7,536,640 | 7,480,320 | 0.747% | 4.119 ms | 4.076 ms | 4.189 ms | 4.217 ms |
| 100% | 7,536,640 | 7,483,392 | 0.707% | 4.087 ms | 4.074 ms | 4.282 ms | 4.102 ms |

Times are milliseconds; the source CSV retains microsecond precision.

## Interpretation

- Sparse workloads (1–25%) substantially reduce packed/copied bytes and host-side elapsed time.
- At 50–100% changed slots, the current one-min/max-span-per-buffer policy transfers almost the full payload. The partial path is not meaningfully faster at these densities.
- The current 50% fallback is evaluated independently for each SSBO. It does not guarantee that the aggregate transfer across all three SSBOs is below 50% of a full update.
- The initial single-span results motivated the multi-range implementation now on the follow-up branch. The expanded benchmark adds a deterministic fragmented pattern alongside the contiguous baseline and measures operation counts as well as bytes. Its results are pending CI; no threshold-performance claim is made yet.

## Measurement limits

The harness measures Java packing and copies into direct-memory destination buffers. Its "submit" time is a host-side copy simulation, not OpenGL `glBufferSubData`, Vulkan transfer submission, driver latency, or GPU execution time. The CI runner's hardware is not recorded as a representative target device. Real-device profiling is still required before claiming GPU or frame-time improvements.

The complete CSV is published as the `voxel-ssbo-upload-benchmark` artifact on the linked workflow run.


## Expanded multi-range benchmark (pending)

The follow-up branch adds both contiguous and deterministic fragmented workloads at every changed-slot percentage. It measures the production interval coalescing policy, bounded at 32 updates per SSBO with a 50%-of-buffer dirty-byte fallback. Every workload still checks byte-for-byte destination equality. Updated CI results will be added here after the benchmark job completes.
