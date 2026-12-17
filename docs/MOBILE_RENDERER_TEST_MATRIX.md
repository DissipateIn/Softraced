# Mobile renderer and launcher runtime test matrix

## Purpose

This matrix separates launcher startup compatibility from the graphics backend
and shader-pipeline compatibility that actually determine whether Softraced can
run. A launcher is a test variable, not a separate mod integration target.

**No row below is certified by CI alone.** Mark a row PASS only after the exact
runtime has completed every required test and its log, versions, and device
details have been recorded. Until then, leave it PENDING.

## Supported build targets to exercise

| Minecraft / loader target | Shader pipeline to test | Java runtime | Current evidence | Runtime status |
| --- | --- | --- | --- | --- |
| Forge 1.20.1 | Oculus 1.8.0 | Java 17 | Build/self-tests pass in CI | PENDING |
| NeoForge 1.21.1 | Iris 1.8.14-beta.1 | Java 21 | Build/self-tests pass in CI | PENDING |
| Fabric 1.21.11 | Iris 1.10.8 | Java 21 bytecode; Java 25 CI runtime | Build/self-tests pass in CI | PENDING |
| Fabric 26.3 | Iris 1.12.3 | Java 25 | Build/self-tests pass in CI | PENDING |
| Fabric + Vitrail 26.2 | Vitrail 0.13+ | Use the Vitrail-supported runtime | Build/self-tests pass in CI; Vulkan runtime not yet verified | PENDING |

Use the exact compatible dependency build for the selected Minecraft version.
Do not infer that a shader-pipeline version listed for one row is compatible
with another row.

## Launcher coverage

Run the applicable loader target through each launcher that can actually
install and start that Minecraft/loader combination:

| Launcher family | Desktop baseline | Android / translation-layer target | Status |
| --- | --- | --- | --- |
| Official Minecraft Launcher | OpenGL desktop driver | Not applicable | PENDING |
| Prism Launcher / MultiMC | OpenGL desktop driver | Only if a supported Android port/runtime is used | PENDING |
| Modrinth App / ATLauncher | OpenGL desktop driver | Not applicable | PENDING |
| Zalith Launcher | Where supported | MobileGL and MobileGlues as separate test runs | PENDING |
| PojavLauncher or other Android launcher | Where supported | MobileGL and MobileGlues as separate test runs | PENDING |

A launcher row is N/A only when that launcher cannot run the exact Minecraft
version and loader being tested. Record the reason; do not count N/A as PASS.

## Renderer/backend coverage

| Backend | Required evidence | Status |
| --- | --- | --- |
| Desktop OpenGL | GL version, renderer, vendor, GLSL version, driver | PENDING |
| MobileGL | Exact MobileGL build, GLES version, GL strings, device/GPU/driver | PENDING |
| MobileGlues | Exact MobileGlues build, GLES version, GL strings, device/GPU/driver | PENDING |
| Vitrail Vulkan | Vulkan device, driver, API version, validation output | PENDING |

MobileGL and MobileGlues must be tested independently. A successful run on one
does not establish compatibility with the other.

## Required test procedure

For each applicable launcher + loader + shader-pipeline + backend combination:

1. Start from a clean game instance and record launcher version, Minecraft
   version, Java version, loader version, shader-pipeline version, GPU, driver,
   renderer/backend, and device memory where available.
2. Install the matching Softraced JAR and shader-pack ZIP from the same project
   release. Record both filenames and hashes. Do not pair a newer mod JAR with
   an older shader-pack ZIP.
3. Start once without Softraced to establish whether launcher, renderer, or
   shader-pipeline errors already occur in the baseline.
4. Enable the matching shader pack. Confirm every shader program compiles,
   the world renders, and Softraced reports its SSBO buffers as available and
   size-matched.
5. Load a repeatable test world containing opaque blocks, partial blocks,
   foliage, water, emissive blocks, entities, and moving light sources.
6. Test stationary rendering, camera rotation, fast camera movement, chunk
   loading, world transitions, and shader-pack reload.
7. Open and close the inventory, pause menu, chat, and settings screen. Verify
   that Softraced compute work pauses/resumes as expected and that the UI does
   not trigger event-thread exceptions.
8. Observe GPU timing. On GLES-backed MobileGL/MobileGlues, desktop OpenGL
   timestamp profiling must be disabled safely; do not substitute CPU
   submission time and label it GPU time.
9. Run for at least 15 minutes, then inspect the complete fresh `latest.log`
   for shader compile errors, GL errors, exceptions, query failures, memory
   pressure, and repeated warnings.
10. Repeat with Softraced disabled. If the same renderer or GLFW event-thread
    error remains, record it as a baseline launcher/renderer issue rather than
    attributing it to Softraced.

## Pass criteria

A combination passes only when all applicable checks are satisfied:

- Game reaches the world without shader-pack compilation errors.
- Softraced buffers are detected and match the expected layout; no upload
  failure or shader-storage-buffer mismatch is logged.
- ReSTIR direct/GI and SVGF passes execute without GL/Vulkan errors or corrupted
  output.
- No reproducible rendering regression, persistent black/missing output, or
  crash occurs during the test sequence.
- Camera movement and GUI open/close do not introduce repeatable severe
  stuttering or event-thread exceptions.
- Optional GPU profiling either returns valid GPU measurements on a supported
  backend or disables itself without interrupting rendering.
- The 15-minute run completes without a new persistent error or memory failure.

Record performance separately from correctness. A visually correct run is not
a performance pass unless frame-time and GPU-time measurements are captured.

## Result record template

Copy this block for every test run and commit the completed result alongside
the relevant issue or release evidence.

```text
Date/time:
Tester:
Launcher + version:
Minecraft:
Java:
Loader + version:
Iris/Oculus/Vitrail + version:
Softraced JAR + SHA-256:
Shader-pack ZIP + SHA-256:
Renderer/backend + version:
GL_VERSION / GL_RENDERER / GL_VENDOR / GLSL:
GPU + driver:
Device memory:
World/test scene:
Shader compile: PASS / FAIL
SSBO detection and size match: PASS / FAIL
ReSTIR direct/GI: PASS / FAIL / NOT OBSERVED
SVGF: PASS / FAIL / NOT OBSERVED
Camera movement: PASS / FAIL
GUI open/close: PASS / FAIL
GPU timing/fallback: PASS / FAIL
15-minute stability: PASS / FAIL
Baseline without Softraced:
Relevant log excerpt / artifact:
Overall result: PASS / FAIL / INCOMPLETE
Known limitations:
```

## Current project result

All combinations are **PENDING** until the procedure above is executed on
actual devices. Current CI evidence establishes compilation and self-test
coverage, not desktop driver or Android renderer compatibility.
