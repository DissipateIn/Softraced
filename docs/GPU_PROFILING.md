# Softraced GPU profiling protocol

This protocol compares the experimental receiver-aware ReSTIR candidate with
the existing scene-wide PDF-corrected CDF sampler. It is deliberately explicit
about what is measured: CPU voxel-scanning, packing, and buffer-upload
submission are separate from GPU execution. The Iris and Vitrail adapters now
provide backend-native timestamps around supported compute dispatches, but
external GPU captures remain the independent reference for validating those
measurements. Never report CPU submission duration as GPU execution time.

## A/B variants

- **A — scene-wide baseline:** leave the default
  `SR_RESTIR_RECEIVER_CANDIDATE 0`.
- **B — receiver-aware:** define `SR_RESTIR_RECEIVER_CANDIDATE 1` before
  `/softraced/sr_restir.glsl` is included. The experimental path is disabled
  by default because it scans active light slots once per shaded receiver;
  enable it only for controlled captures until the measured cost is acceptable.

Both variants use the same scene-wide PDF-corrected proposal for all remaining
initial candidates. Variant B changes only the first candidate per receiver.
Do not change candidate counts, spatial-neighbor counts, resolution, temporal
settings, denoiser settings, or light-selection limits between captures. The CSV
may also include `svgf_passes`, `restir_spatial_neighbors`, and
`restir_spatial_rounds`; these are comparison metadata.

## Capture procedure

1. Record Minecraft version, loader, Softraced build, shader-pack build,
   graphics API/backend, GPU model, driver version, resolution, render scale,
   active light count, and relevant ReSTIR settings.
2. Use a reproducible scene containing a mix of near/far lights, differently
   colored emitters, back-facing emitters, occluders, and sparse light-slot
   allocation. Keep the player and camera transform fixed for the static test.
3. Warm up shader compilation and caches for at least 300 frames. Capture at
   least 1,200 subsequent frames for each variant.
4. Capture GPU execution with a GPU-aware tool (for example, Nsight Graphics
   GPU Trace on supported NVIDIA systems, or an equivalent vendor tool). Record
   the ReSTIR initial-candidate dispatch separately from spatial reuse,
   visibility/shading, ReSTIR GI, and SVGF dispatches where the capture tool
   exposes those events. Preserve the capture file with the benchmark results.
5. Repeat with a fixed camera-rotation path and with inventory/settings-menu
   open/close transitions. These cases are mandatory regressions because
   camera movement and menus previously coincided with severe frame-time
   spikes.
6. Run the same captures for A and B at identical settings. Report GPU frame
   time and per-pass GPU time as p50/p95/p99, not only averages. Also report
   CPU frame time separately.
7. Repeat the test at low, medium, and high active-light counts and at the
   target resolutions. Do not extrapolate a 64-light result to the 512-slot
   limit.

## SVGF and spatial-neighbor quality comparisons

For a denoiser sweep, capture one variant for each SR_SVGF_PASSES value
1, 2, 3, 4, and 5, with all other settings and the camera path held fixed.
Include the svgf_passes CSV column and run:

```text
python3 scripts/gpu_capture_report.py captures.csv --compare-svgf-passes
```

The report uses three iterations (the unchanged default) as its baseline.
For direct ReSTIR spatial quality, capture exactly two and five neighbors,
include restir_spatial_neighbors, and run:

```text
python3 scripts/gpu_capture_report.py captures.csv --compare-spatial-neighbors
```

Both modes require matched frame-index sets, GPU identity, scene, resolution,
candidate count, and all other metadata. Only the selected setting may differ.
These reports compare supplied measurements; they do not synthesize GPU
timings. Pair timing captures with image/energy comparisons before selecting
a new default.

For direct ReSTIR multi-round scaling, capture exactly one variant for each SR_RESTIR_SPATIAL_ROUNDS value 1, 2, and 3. Keep the candidate count, neighbors per round, radius, scene, camera path, and all other settings fixed. Include the restir_spatial_rounds column and run:

```text
python3 scripts/gpu_capture_report.py captures.csv --compare-spatial-rounds
```

The report uses one round (the mobile-friendly default) as its baseline. Three rounds match Photonics' sequential spatial-reuse schedule. Multi-round mode allocates one extra full-resolution RGBA32F image (31.6 MiB at 1080p), so compare GPU time and memory as well as image quality.

## Correctness and acceptance

- Confirm that B's first-candidate PDF is the exact mixture
  `0.10 / activeCount + 0.90 * proxy_i / proxySum`.
- Confirm that unused slots have zero probability and every active light has
  nonzero probability.
- Compare accumulated RGB energy and temporal stability against A; investigate
  structured bias, light leaks, and fireflies before accepting performance
  results.
- Accept B as the default only if the visual result is acceptable and its
  variance reduction is not outweighed by increased p95/p99 GPU frame time.
- Keep A available as the fallback and diagnostic baseline.

## GPU pass timing collector foundation

The first implementation milestone adds `GpuPassProfiler` to each loader module.
It accepts completed GPU-query durations in nanoseconds, maintains independent
120-sample windows for voxel tracing, ReSTIR direct, ReSTIR spatial reuse,
ReSTIR GI, SVGF à-trous, and other passes, and reports p50/p95/p99, mean,
minimum, and maximum in microseconds. Its input API is deliberately named
`recordGpuTimeNanos`: callers must supply GPU execution durations, not CPU
submission time, frame time, or wall-clock time around a dispatch call.

The collector performs no graphics API calls and never waits for the GPU.
A renderer adapter must poll query availability and submit a sample only after
the result is ready. The reference test verifies invalid-sample rejection,
independent per-pass windows, and reset after a complete reporting window.

**Iris adapter status:** the Fabric Minecraft 1.21.11 profile has an
Iris 1.10.8 OpenGL timer-query adapter. It wraps Iris' actual compute dispatch,
captures logical program names, and polls timestamp-query availability
asynchronously using a bounded 96-entry ring.

The NeoForge 1.21.1 / Iris 1.8.14-beta.1 profile has a separate OpenGL
timestamp adapter. Optional client mixins capture Iris' logical compute-program
name at link time and bracket `ComputeProgram.dispatch(float,float)` with
OpenGL timestamp queries. A bounded 96-pair ring polls availability on later
dispatches; only completed GPU durations are submitted to the shared collector.
The interval includes Iris' dispatch method and its pre-dispatch memory barrier,
so it is a dispatch-call GPU interval rather than an isolated kernel duration.
The mixins are optional and profiling disables itself if query setup or polling
fails. Runtime mixin activation and GPU result validation remain required.

The Fabric 26.3 / Iris 1.12.3 profile has separate backend adapters.
For OpenGL, a bounded OpenGL timestamp-query ring brackets Iris' compute call
and asynchronously polls query availability. It only activates when
`GpuDeviceInfo.backendName()` reports OpenGL. For Vulkan, a mixin wraps the
actual `VK10.vkCmdDispatch` and `vkCmdDispatchIndirect` calls inside Iris'
`VulkanComputePipeline`, writing timestamps into the exact
`VkCommandBuffer` that contains the dispatch. It uses a RenderPearl
`VulkanQueryPool`, reads results through the public query-pool API, and
converts device ticks to nanoseconds using the reported timestamp period.
Each query pair is reset in the same command buffer before reuse. Both paths
use bounded 96-dispatch rings and drop samples when full. Pass
classification uses Iris' logical compute-program name, not driver labels.

The Vitrail 26.2 adapter hooks Vitrail's private compute-pass dispatch method
at the actual `vkCmdDispatch` instruction. It writes native Vulkan timestamps
into the same `VkCommandBuffer` immediately before and after the dispatch,
using the RenderPearl `VulkanQueryPool` created by the active device. The query
pool handle is accessed through a narrowly scoped Mixin invoker; each query
pair is reset before reuse, and results are polled through the public
`TimestampQueryPool` API in a separate 96-dispatch ring without waiting. Both
Vulkan adapters convert device timestamp ticks to nanoseconds using the
device's reported timestamp period.

The Iris 26.3 OpenGL interval includes the compute call's queued GL work and
barriers; the Vulkan interval brackets the native dispatch command. These
should not be interpreted as isolated shader-kernel time when commands
overlap or the backend schedules concurrent compute. The Vitrail hook also
brackets the native dispatch instruction itself. None of these paths reports
CPU wall-clock submission time as GPU execution.

These are initial integrations—not yet end-to-end validated features. CI
compilation does not prove the mixins fire or that timestamps correspond to
the expected GPU work on a running client. In-game validation remains
required. A renderer without a safe dispatch hook must report profiling
unavailable rather than silently falling back to CPU timings.

## CPU-side profiling

Use Java Flight Recorder separately for world scanning, voxel updates, CPU
packing, and upload submission. A suitable launch option is:

```text
-XX:StartFlightRecording=filename=softraced.jfr,dumponexit=true,settings=profile
```

Inspect the recording with JDK Mission Control or `jfr` tooling. CPU timings
must remain separate from GPU pass timings. The dispatch adapters can provide
automatic GPU pass percentiles when their runtime hooks and query pools are
available; external GPU captures remain the independent validation reference.

## In-game CPU upload metrics

The mod logs two independent rolling windows (120 samples per window) when a
Softraced-enabled pack is active:

- **CPU buffer packing**: time spent constructing the CPU-side SSBO byte
  buffers. This is the `GpuPacker` work performed by `GpuUploader.prepare`.
- **GPU buffer upload submission**: CPU time spent issuing SSBO writes through
  the active Iris/Vitrail bridge. This is command submission/API overhead, not
  completion time on the GPU.

Each line reports p50/p95/p99 and mean duration in microseconds, plus average
bytes and buffer count per sample. Packing and upload samples are independent:
the worker can prepare data separately from the render thread submitting it.
Use these logs alongside Java Flight Recorder to diagnose CPU-side stalls.
They do not measure shader dispatch duration, GPU execution,
or frame presentation latency. The uploaders separately report publication-to-upload queue delay and oldest-snapshot-capture-to-render-upload-submission latency in rolling 120-upload windows; these are CPU-side wall-clock intervals and must not be treated as GPU timings. For GPU execution, use the capture procedure above.

## In-game world-scan metrics

The engine emits a rolling summary every 120 active engine ticks:

- **Scan-loop p50/p95/p99 and mean**: total CPU time spent in the incremental
  scan loop, including cursor traversal and clearing columns outside the trace
  area.
- **Column-work p50/p95/p99 and mean**: summed time spent inside scanned
  8-by-8 columns, including block-state lookup, cache misses, voxel writes,
  multi-block spill checks, and light discovery.
- **Average scanned columns**: columns actually processed within the scan
  budget.
- **Average visited columns**: cursor positions examined, including positions
  outside the configured trace radius.
- **Average blocks**: voxel cells traversed in scanned columns.
- **Average classification cache misses**: block states requiring
  `WorldView.describe` and first-time classification instead of an identity
  cache hit.

The scan-loop and column-work timings overlap by design: column-work is a
subset of scan-loop time. Compare their difference to identify cursor/area
management overhead. Classification cache misses are a count, not a separate
duration; correlate them with column-work percentiles and Java Flight Recorder
to identify expensive first-seen block descriptions.

These are CPU timings, not GPU execution or frame-presentation measurements.
The metrics are emitted in rolling 120-tick windows and do not alter scan
budgets or scheduling.

## ReSTIR GI selected-sample visibility

The initial cosine GI sample is traced from the current receiver in the trace
pass, so that sample already has receiver visibility. The GI reuse pass now
skips a second voxel traversal when that fresh sample remains selected. It
still traces visibility for a temporally or spatially reused sample, and if
that reused sample is fully occluded it falls back to the already-traced fresh
sample without tracing it again. This removes redundant traversal work without
weakening visibility validation for reused reservoirs. GLSL compilation and
in-game GPU profiling are still required; no frame-time improvement is claimed
until measured on target hardware.

## GUI rendering pause

Minecraft keeps rendering the 3D world behind inventory and other in-game
screens. Skipping world scans and buffer uploads alone leaves the last active
scene SSBO in place and does not stop the shader's compute passes. The client
now clears an enabled flag in the existing scene-eye vec4 while a GUI screen
is open; `srActive()` checks that flag so Softraced trace, ReSTIR, GI, and
denoising passes take their inactive fast paths. The flag is restored when
gameplay resumes. This does not pause Derivative's unrelated shader passes.
Confirm the behavior with an in-game GUI open/close capture.

## Oculus / Forge 1.20.1 adapter

The Forge adapter targets Oculus 1.8.0 (Iris fork) through optional Mixin hooks. It captures logical compute-program names at program link, then brackets the actual `ComputeProgram.dispatch(float,float)` method with OpenGL timestamp queries. A bounded 96-pair query ring is polled on later dispatches; samples are submitted only when both timestamp results are available. If query creation or polling fails, the adapter disables itself and does not substitute CPU submission timings. Oculus remains a runtime dependency and is compile-only for this adapter. CI can validate source and linkage, but an in-game Forge/Oculus session is still required to prove the hooks fire and timestamps are valid.

## Android / OpenGL ES limitation

The Forge/Oculus timestamp adapter requires desktop OpenGL 3.3 or
`ARB_timer_query`. It now checks the active context's version string and
capabilities before allocating queries. OpenGL ES contexts (including Android
translation layers that advertise a desktop compatibility version) disable
GPU timestamp profiling with a diagnostic warning; rendering continues
without query calls or CPU-time substitution. Android GPU profiling requires a
separate adapter based on a supported `EXT_disjoint_timer_query` implementation
and must account for disjoint timer events before its samples can be trusted.

When diagnosing shader-pack behavior, record the exact shader-pack ZIP version
as well as the mod JAR version. The mod and shader pack must be from matching
Softraced releases; a stale pack can expose missing settings and unrelated
shader preprocessing errors.

## Paired screenshot image-quality comparison

Use `scripts/image_quality_report.py` to compare aligned baseline and
candidate PNG captures. It uses only the Python standard library, decodes
non-interlaced 8-bit PNG images, linearizes sRGB before RGB error metrics, and
reports per-frame linear RGB RMSE/PSNR/MAE, per-channel RMSE, alpha MAE, and
mean 8x8-window luminance SSIM. RGBA images are composited over black by
default; an explicit linear-RGB background can be supplied.

Compare either one pair of files or two directories containing matching PNG
filenames:

```sh
python3 scripts/image_quality_report.py captures/scene-A captures/scene-B \
  --json-out captures/image-quality.json
```

For a single screenshot pair:

```sh
python3 scripts/image_quality_report.py baseline.png candidate.png
```

Only compare the same scene, frame index, resolution, camera transform, and
render settings. Directory mode rejects missing or extra filenames, and file
mode rejects mismatched dimensions. The report does not align images, estimate
camera motion, measure temporal stability, prove unbiased radiance, or measure
GPU performance. SSIM is a non-overlapping 8x8 luminance-window statistic,
not a perceptual certification. Review difference images and representative
motion sequences alongside numeric results; do not accept a faster variant
when it introduces structured bias, light leaks, flicker, or unacceptable
detail loss.

## Paired frame validation

The GPU capture analyzer requires every A/B variant to contain exactly the same `frame_index` set. Missing or extra frames are rejected. JSON output includes paired candidate-minus-baseline timing deltas and percentage deltas for each metric, with nearest-rank p50/p95/p99 summaries. Percentage deltas are omitted where the baseline sample is zero. A negative GPU timing delta indicates lower measured time for that paired sample, not proof of a visual or overall performance win.

The screenshot report's aggregate section summarizes the distribution across paired frames, not just a single mean: linear-RGB RMSE and 8x8 luminance SSIM each include nearest-rank p50/p95/p99, mean, minimum, maximum, and sample count. For RMSE, higher values indicate larger image differences; for SSIM, lower values indicate weaker structural similarity. These frame-wise percentiles do not replace per-frame inspection or temporal analysis.

## Static-camera temporal stability analysis

Use `scripts/temporal_stability_report.py` with two directories containing
matching, ordered PNG sequences:

```sh
python3 scripts/temporal_stability_report.py captures/static-A captures/static-B \
  --camera-mode static --json-out captures/temporal-stability.json
```

The tool computes consecutive-frame linear-light RGB RMSE separately for
baseline and candidate, then reports candidate-minus-baseline transition
distributions. It rejects fewer than two frames, mismatched ordered filenames,
and resolution changes. The explicit `--camera-mode static` acknowledgement
is required because camera-motion compensation is not implemented.

This is only a static-scene diagnostic. The camera transform, player position,
world state, weather, particles, entities, animated blocks, and other scene
content must remain fixed. Any changing content contributes to the measured
signal and can be mistaken for rendering instability. Do not use this metric
for camera-motion sequences or describe it as motion-compensated flicker
detection. Moving-camera analysis remains a separate future task requiring
motion compensation or trusted camera metadata.

## Camera-motion-aware temporal gating

For sequences that include camera movement, provide one JSON manifest per
variant. Each manifest uses schema version 1 and lists PNGs in capture order:

```json
{
  "schema_version": 1,
  "capture_id": "same-scene-and-camera-path-identifier",
  "frames": [
    {
      "file": "frame_0001.png",
      "camera_position": [0.0, 64.0, 0.0],
      "camera_rotation_xyzw": [0.0, 0.0, 0.0, 1.0],
      "scene_state_id": "scene-state-0001"
    },
    {
      "file": "frame_0002.png",
      "camera_position": [0.0, 64.0, 0.0],
      "camera_rotation_xyzw": [0.0, 0.0, 0.0, 1.0],
      "scene_state_id": "scene-state-0001"
    }
  ]
}
```

Run `scripts/camera_motion_temporal_report.py` with paired manifests and
matching image directories. It validates that baseline and candidate used the
same capture identifier, ordered frame names, camera pose, and scene-state
identifiers. It then scores only transitions whose camera translation and
rotation remain within the configured stationary thresholds. Camera-moving or
scene-changing transitions are explicitly excluded and counted.

This is motion-aware gating, **not motion compensation**. It does not estimate
optical flow, reproject pixels, or recover the expected image under camera
motion. The capture producer must update `scene_state_id` whenever visible
non-camera content changes; a stale identifier can invalidate the interpretation.
The thresholds are in world units and degrees and must match the coordinate
scale and capture precision. The report returns null summaries when no
stationary transitions are available.

## Offline block-motion-compensated temporal diagnostic

Use `scripts/motion_compensated_temporal_report.py` to estimate coarse image
motion between consecutive PNG frames and compare residual temporal change
after block translation:

```sh
python3 scripts/motion_compensated_temporal_report.py captures/motion-A captures/motion-B \
  --block-size 8 --search-radius 8 --min-coverage 0.25 \
  --json-out captures/motion-temporal.json
```

The tool performs deterministic block matching in linear-light luminance,
then applies forward/backward displacement consistency and independent
maximum mean luminance-SAD gates in both matching directions. Accepted block
translations are used to compute linear-RGB RMSE/MAE over matched pixels. It
reports per-transition motion vectors, rejected-block reasons, and
valid-pixel coverage. Per-variant RMSE distributions include only transitions
whose coverage meets `--min-coverage`; low-coverage transitions remain visible
in detailed output and the coverage distribution but are counted as
inconclusive and excluded from aggregate RMSE. Candidate-minus-baseline deltas
use the same threshold and are included only when both variants meet it. The
report separates measured, scored, low-coverage, and inconclusive transition
counts.

The synthetic regression suite covers static scenes, integer translation,
uncompensated image changes, forward/backward-inconsistent correspondences,
high-error reverse matches, a localized animated region, non-divisible image
dimensions, motion beyond the configured search radius, an in-plane camera
rotation with spatially varying local motion, and two depth layers with
different parallax shifts. The rotation and parallax cases are stress fixtures
for local block-vector behavior, not validation of camera calibration or
depth-aware reprojection. They do not demonstrate accurate handling of
transparency, deforming geometry, or real renderer captures.

This is deliberately a coarse offline diagnostic, not renderer motion-vector
validation. It uses integer-pixel block translations; it does not perform
subpixel optical flow, depth-aware reprojection, camera calibration, or robust
object/geometry segmentation. Repetitive textures, large motion beyond the
search radius, disocclusions, transparency, particles, and deforming/animated
geometry can cause incorrect matches or low coverage. Inspect motion vectors
and coverage, compare with camera metadata, and treat low-coverage transitions
as inconclusive. Do not use this metric alone to certify temporal stability or
unbiased lighting. The script is CPU-intensive at large resolutions and is
intended for offline captures, not an in-game/mobile workload.


## Explicit GPU capture identity fields

The GPU capture CSV schema records the graphics API, renderer/backend, GPU
vendor, and GPU model as separate required fields. Do not combine the vendor
and model into a single free-form `gpu` value or use `backend` to ambiguously
represent both the API and renderer implementation.

Required identity columns are:

- `minecraft`: exact Minecraft version.
- `loader`: loader name and version.
- `shader_pack_build`: exact shader-pack release/build identifier.
- `graphics_api`: graphics API, such as `OpenGL` or `Vulkan`.
- `renderer_backend`: concrete renderer/backend, such as `Iris/OpenGL`,
  `MobileGL`, `MobileGlues`, or `Vitrail/Vulkan`.
- `gpu_vendor`: vendor reported by the runtime, such as ARM, NVIDIA, AMD,
  or Intel.
- `gpu_model`: exact renderer/device model string, not a guessed marketing
  name.
- `driver`: exact driver version/string reported by the runtime.

The CSV analyzer requires these fields and compares them between A/B variants
by default. Use `--allow-mismatch` only when the benchmark intentionally varies
one of these dimensions; the report will then retain the differing values.
Older CSVs with the ambiguous `gpu` and `backend` columns must be migrated
rather than silently interpreted.

Example identity portion of the CSV header:

```csv
variant,frame_index,gpu_frame_us,cpu_frame_us,scene_id,camera_mode,minecraft,loader,softraced_build,shader_pack_build,graphics_api,renderer_backend,gpu_vendor,gpu_model,driver,resolution,gi_render_scale,active_light_count,direct_candidate_count,capture_tool
```


## Adaptive ReSTIR GI resolution comparison

Use this comparison before changing the default `SR_GI_RENDER_SCALE`. Capture three variants from the same scene and camera path:

- `full`: `SR_GI_RENDER_SCALE 100`
- `three_quarter`: `SR_GI_RENDER_SCALE 75`
- `half`: `SR_GI_RENDER_SCALE 50`

Keep the Minecraft build, loader, Softraced and shader-pack builds, graphics API, renderer backend, GPU/driver, output resolution, light count, direct candidate budget, temporal settings, and camera path identical. Use the same frame indices for all three variants. Warm up for at least 300 frames, then capture at least 1,200 matched frames per scale. Record `restir_gi_us` separately from full-frame GPU time when the capture backend exposes it; never substitute CPU submission time for GPU execution time.

Run the dedicated validation mode:

```bash
python scripts/gpu_capture_report.py gi-resolution-capture.csv --compare-gi-scales --min-frames 1200 --json-out gi-resolution-report.json
```

The mode requires exactly one 100%, 75%, and 50% variant, selects 100% as the baseline regardless of variant names, permits only `gi_render_scale` to differ, and enforces identical frame-index sets and all other metadata. It reports paired full-frame and ReSTIR GI timing deltas. Pair these captures with identical screenshot sequences and image-quality/temporal-stability reports; a faster GI pass is not acceptable if it introduces disocclusion leaks, thin-geometry loss, unstable moving surfaces, or unacceptable reconstruction error. Keep 100% as the default until both performance and image-quality evidence pass on each target renderer.


## Exporting in-game runtime telemetry

The mod writes rolling summaries to Minecraft's `latest.log`. After a
representative session, preserve the complete log and run the offline exporter:

```sh
python3 scripts/runtime_log_telemetry.py path/to/latest.log \
  --json-out captures/runtime-telemetry.json \
  --csv-out captures/runtime-telemetry.csv
```

The exporter recognizes:
- GPU pass query windows (voxel trace, ReSTIR direct/spatial/GI, SVGF à-trous,
  and other), which are completed GPU timestamp-query durations in microseconds.
- Snapshot capture-work and worker-processing CPU time per 120-tick window,
  including average processed snapshots and queue high-water context.
- Snapshot capture-to-render-upload CPU latency and worker publication-to-upload
  queue delay.
- CPU buffer-packing and CPU upload-submission windows, including average bytes
  and buffer counts.

JSON preserves each reported window's source line, sample count, metric name,
and original unit. CSV is a flat one-row-per-window view. The exporter does not
reconstruct individual frame samples from percentiles, convert CPU submission
time into GPU time, infer missing metrics, or claim that an absent log line is
a zero. A missing GPU pass window may mean the relevant adapter did not produce
120 completed samples, profiling was unavailable on that backend, or the log
was captured before the window completed.

For mobile OpenGL ES / translation-layer sessions, treat GPU-pass data as
available only when the adapter actually reports completed GPU queries. Desktop
OpenGL timestamp queries are intentionally disabled on unsupported GLES
contexts; CPU capture, processing, packing, and submission metrics remain
separate and must not be relabeled as GPU time.

For repeatable A/B analysis, keep the original `latest.log`, the JSON/CSV
exports, the completed GPU capture CSV, screenshots, exact mod and shader-pack
builds, and device/renderer metadata together. The existing
`scripts/gpu_capture_report.py` still requires real per-frame capture-tool
measurements; this log exporter is a complementary window-summary extractor,
not a replacement for per-frame GPU capture.
