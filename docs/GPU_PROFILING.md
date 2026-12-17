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
  `/softraced/sr_restir.glsl` is included. The experimental path is disabled by
  default because it scans active light slots once per shaded receiver; enable
  it only for controlled captures until the measured cost is acceptable.

Both variants use the same scene-wide PDF-corrected proposal for all remaining
initial candidates. Variant B changes only the first candidate per receiver.
Do not change candidate counts, resolution, temporal settings, denoiser
settings, or light-selection limits between captures.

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
asynchronously using a bounded 96-entry ring. It never waits for query results.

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
`TimestampQueryPool` API in a separate 96-dispatch ring without waiting. Both Vulkan adapters convert device timestamp ticks to
nanoseconds using the device's reported timestamp period.

The Iris 26.3 OpenGL interval includes the compute call's queued GL work and
barriers; the Vulkan interval brackets the native dispatch command. These
should not be interpreted as isolated shader-kernel time when commands overlap
or the backend schedules concurrent compute. The Vitrail hook also brackets
the native dispatch instruction itself. None of these paths reports CPU
wall-clock submission time as GPU execution.

The Oculus 1.8.0 / Forge 1.20.1 profile now has a separate OpenGL adapter.
It captures the program id and logical shader name from Oculus'
`ProgramBuilder.buildCompute`, then wraps the actual
`net.irisshaders.iris.gl.program.ComputeProgram.dispatch` method. A bounded
96-pair OpenGL timestamp-query ring is polled asynchronously on subsequent
render-thread dispatches. The adapter classifies `Softraced_trace`,
`Softraced_restir_a`, `Softraced_restir_b`, `Softraced_restir_gi`,
`Softraced_filter`, and `Softraced_atrous`; unrelated shader-pack compute
programs do not consume query slots. The mixin configuration is optional, and
profiling disables itself if timer queries or the expected reflective program
metadata are unavailable. It never waits for query results and never reports
CPU submission time as GPU execution.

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
must remain separate from GPU pass timings. The dispatch adapters can provide automatic GPU pass percentiles when their
runtime hooks and query pools are available; external GPU captures remain the
independent validation reference.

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
They do not measure world scanning, shader dispatch duration, GPU execution,
or frame presentation latency. For those, use the GPU capture procedure above.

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
